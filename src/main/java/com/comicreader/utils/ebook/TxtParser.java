package com.comicreader.utils.ebook;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CoderResult;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * TXT 解析：编码自动识别 + 章节切分。
 * 解析结果（TxtContent）持有完整解码文本与章节索引（标题 + 字符偏移），供阅读器按需渲染。
 */
public class TxtParser {

    public static class Chapter {
        public String title;
        public int start; // fullText 中的起始字符索引（含章节标题）
        public int end;   // 结束字符索引（不含下一章）

        public Chapter(String title, int start, int end) {
            this.title = title;
            this.start = start;
            this.end = end;
        }
    }

    public static class TxtContent {
        public String fullText;
        public List<Chapter> chapters = new ArrayList<>();
        public String encoding;

        public int totalChars() {
            return fullText == null ? 0 : fullText.length();
        }
    }

    // 章节标题识别：第X章/回/卷/节/部/篇/集，或 Chapter N。
    // ★行首允许一个「正文」型前缀：站点导出的 TXT 常写成
    //   「正文 第一章 初入江湖」「正文第一章…」「【正文】第一章…」「正文卷一 第七章 卷章」，
    //   旧正则要求行首紧跟「第X章」，这类行整本都识别不出来（现象＝目录里整本缺章）。
    //   前缀构成为「(作品)正文 + 卷/部/集 + 可选序号 + 可选书名号 + 分隔符」，整体可缺省。
    //   ★刻意用词表而不是「任意几个字符」：正文里出现「他在看第一章…」这种句子时，
    //     行首不是标签而是散文，用通配前缀会把它误判成章节。
    // ★v3：章号前面允许**装饰符号**：「===第一章===」「==========第一章===========」
    //   「***第一章***」「——第一章」「～～第一章」「☆第一章☆」「【第一章】」「=== 第一章 ===」。
    //   用 Unicode 类别 \p{P}（标点）/ \p{S}（符号）而不是「任意几个字符」：
    //   汉字/字母属于 \p{L}、数字属于 \p{N}，都不落在 \p{P}\p{S} 里，
    //   所以「他在看第一章很棒」这种以汉字打头的散文行仍然不会被误判 —— 前缀只可能是符号。
    // ★空白一律只用「空格 / 制表 / 全角空格」这一组（都不含换行），**不再用反斜杠 s**：
    //   它含换行，会让「第十二章」这种独占一行的章名把换行连同**下一行**一起吃进标题
    //   （下一行若正好是「Chapter 13」这类章名，那一章就从目录里整章消失）。
    private static final Pattern CHAPTER = Pattern.compile(
            "(?m)^[ \\t\\u3000]*" +
                    // ① 行首装饰符号串：「===第一章===」「***第一章」「——第一章」「【第一章】」
                    "(?:[\\p{P}\\p{S}]+[ \\t\\u3000]*)?" +
                    // ② 「(作品)正文 + 卷/部/集 + 可选序号 + 可选书名号 + 分隔符」前缀
                    "(?:【?(?:作品)?正文[卷部集]?[0-9一二三四五六七八九十]{0,3}】?[ \\t\\u3000:：·.、\\-—]*)?" +
                    // ③ 前缀与章号之间再夹一段装饰符号：「正文 === 第一章」「【正文】★第一章」
                    "(?:[\\p{P}\\p{S}]+[ \\t\\u3000]*)?" +
                    "(第[ \\t\\u3000]*[0-9零一二三四五六七八九十百千〇]{1,12}[ \\t\\u3000]*[章回卷节部篇集][ \\t\\u3000]*[^\\n]{0,40}" +
                    "|Chapter[ \\t\\u3000]+\\d+[ \\t\\u3000]*[^\\n]{0,40}" +
                    "|第[ \\t\\u3000]*\\d+[ \\t\\u3000]*[章回卷节部篇][ \\t\\u3000]*[^\\n]{0,40})");

    /**
     * 目录标题尾部的装饰符号（{@code ===} / {@code ***} / {@code ☆☆} / {@code ——} …）。
     *
     * <p>★必须预编译：原先 {@code cleanChapterTitle} 里写的是 {@code t.replaceFirst(...)}，
     * 而 {@code String.replaceFirst} 每次调用都会 {@code Pattern.compile} 一遍 —— 一本
     * 1200 章的书就是 1200 次正则编译（首次安装、JIT 未预热时每次编译都是几十万纳秒级），
     * 与「切章慢」叠加在一起。改成复用同一个 {@link Pattern} 后这 1200 次编译全部省掉。</p>
     */
    private static final Pattern TITLE_TAIL_DECOR =
            Pattern.compile("[\\p{S}=*~\\-_#+<>·•※〓—]+$");

    public static TxtContent parse(File file) throws IOException {
        return parse(file, null);
    }

    /**
     * 解析 TXT。{@code customChapterRegex} 非空 = 用户为本书自定义的目录规则（见
     * {@link TocRuleInfer}，目录弹窗「自定义目录规则」生成）—— 它与内置 {@link #CHAPTER}
     * **叠加（并集）**：内置能识别的章节全部保留，自定义规则再把它认识的其它格式补进来，
     * 两套命中按章首 offset 归并去重。为空/null = 仅用内置 {@link #CHAPTER}。
     * 自定义规则编译失败时静默回退内置 —— 坏规则不该让书打不开。
     */
    public static TxtContent parse(File file, String customChapterRegex) throws IOException {
        return parse(file, customChapterRegex, null);
    }

    /**
     * 解析 TXT。{@code customChapterRegex} / {@code excludeRegex} 语义见
     * {@link #splitChapters(String, String, String)}：前者是自定义**正向**规则
     * （与内置 CHAPTER 并集），后者是**排除**规则（命中章首所在整行即剔除该章）。
     * 两者均可为 null/空；编译失败都当没填。
     */
    public static TxtContent parse(File file, String customChapterRegex, String excludeRegex) throws IOException {
        byte[] bytes = readAll(file);
        String encoding = detectEncoding(bytes);
        String text;
        if ("UTF-8".equals(encoding)) {
            text = new String(bytes, StandardCharsets.UTF_8);
        } else if (encoding.startsWith("UTF-16")) {
            text = new String(bytes, Charset.forName(encoding));
        } else if ("GBK".equals(encoding)) {
            text = new String(bytes, Charset.forName("GBK"));
        } else if ("BIG5".equals(encoding)) {
            text = new String(bytes, Charset.forName("BIG5"));
        } else {
            text = new String(bytes, StandardCharsets.UTF_8);
        }

        // ★解完码立刻丢掉原始字节数组：几十 MB 的书这一份就是几十 MB，
        //   后面「换行归一 + 章节切分」还要再分配整份字符串，不释放峰值会到 2 倍以上
        //   （实测 50MB 的 TXT 峰值 198MB，192MB 堆直接 OOM）。
        bytes = null;

        // 统一换行符：浏览器在 pre-wrap 文本节点里会把 CR / CRLF 都归一化成单个 LF，
        // 若不先归一化，fullText 的字符偏移与页面 textContent 长度会对不上，导致续读/目录/搜索定位错位。
        // 同时 TextView 渲染 \r 也会出现空白控制字符，归一化对两种阅读模式都有益。
        text = normalizeNewlines(text);

        TxtContent content = new TxtContent();
        content.fullText = text;
        content.encoding = encoding;
        content.chapters = splitChapters(text, customChapterRegex, excludeRegex);
        return content;
    }

    /**
     * 只按给定规则对**已解码的全文**重新切章 —— 应用 / 恢复自定义目录规则时调用：
     * 不重读文件、不重新识别编码（那是最贵的两步），几毫秒完成。
     * {@code customRegex} 非空 = 内置规则 ∪ 自定义规则（并集，见
     * {@link #splitChapters(String, String)}）；为空/null = 仅内置 {@link #CHAPTER}。
     */
    public static List<Chapter> resplit(String fullText, String customRegex) {
        return resplit(fullText, customRegex, null);
    }

    /**
     * 同 {@link #resplit(String, String)}，另加排除规则 {@code excludeRegex}
     * （命中章首所在整行即剔除该章，被剔章节的内容并进上一章）。
     */
    public static List<Chapter> resplit(String fullText, String customRegex, String excludeRegex) {
        if (fullText == null) return new ArrayList<>();
        return splitChapters(fullText, customRegex, excludeRegex);
    }

    /**
     * 切章总入口：内置 {@link #CHAPTER} 的命中 ∪ 自定义规则的命中。
     *
     * <p>★「叠加」而不是「替换」：用户配自定义规则的初衷是「内置规则识别不了的格式
     * 也想要」（如「079 标题」这种纯数字编号），不是「把内置的废掉」——一本书里
     * 「第82章 英雄」和「079 犯五月份」常常混排，替换会让其中一类整批消失。
     * 所以两套规则都跑，命中按 start 归并：同一行两套都命中时只留一条（标题取内置的，
     * 已识别章节的表现不因新增自定义而变），排序后重建章节区间。</p>
     *
     * <p>自定义规则编译失败 = 当没填，退回纯内置 —— 坏规则不该让书打不开。</p>
     */
    private static List<Chapter> splitChapters(String text, String customRegex) {
        return splitChapters(text, customRegex, null);
    }

    /**
     * 切章总入口：内置 {@link #CHAPTER} 的命中 ∪ 自定义规则的命中，再按排除规则过滤。
     *
     * <p>★「叠加」而不是「替换」：用户配自定义规则的初衷是「内置规则识别不了的格式
     * 也想要」（如「079 标题」这种纯数字编号），不是「把内置的废掉」——一本书里
     * 「第82章 英雄」和「079 犯五月份」常常混排，替换会让其中一类整批消失。
     * 所以两套规则都跑，命中按 start 归并：同一行两套都命中时只留一条（标题取内置的，
     * 已识别章节的表现不因新增自定义而变），排序后重建章节区间。</p>
     *
     * <p>★排除规则 {@code excludeRegex}：正文里「1932年…」「1933年3月1日…」这种
     * 年月日开头的行会被「数字开头」的自定义规则误判成章节 —— 用户喂几行这样的行，
     * {@link TocRuleInfer}（forExclusion 模式）推出行首格式（如 {@code \d+年…}），
     * 这里对每个章首所在<b>整行</b>做 {@code find()}，命中即把该章剔掉（内容并进
     * 上一章），剩下章节的区间自动收紧。编译失败 = 当没填。</p>
     */
    private static List<Chapter> splitChapters(String text, String customRegex, String excludeRegex) {
        Pattern custom = null;
        if (customRegex != null && !customRegex.trim().isEmpty()) {
            try {
                custom = Pattern.compile(customRegex);
            } catch (Exception ignored) {
                custom = null;
            }
        }
        Pattern exclude = null;
        if (excludeRegex != null && !excludeRegex.trim().isEmpty()) {
            try {
                exclude = Pattern.compile(excludeRegex);
            } catch (Exception ignored) {
                exclude = null;
            }
        }
        List<Integer> starts = new ArrayList<>();
        List<String> titles = new ArrayList<>();
        collectBuiltinChapterMatches(text, starts, titles);
        if (custom != null) {
            List<Integer> cStarts = new ArrayList<>();
            List<String> cTitles = new ArrayList<>();
            collectChapterMatches(text, custom, cStarts, cTitles);
            mergeChapterMatches(starts, titles, cStarts, cTitles);
        }
        if (exclude != null) filterExcluded(text, starts, titles, exclude);
        List<Chapter> list = new ArrayList<>();
        if (starts.isEmpty()) {
            // 一套规则都没命中：整本当成一章（与旧行为一致）
            list.add(new Chapter("正文", 0, text.length()));
            return list;
        }
        for (int i = 0; i < starts.size(); i++) {
            int s = starts.get(i);
            int e = (i + 1 < starts.size()) ? starts.get(i + 1) : text.length();
            list.add(new Chapter(titles.get(i), s, e));
        }
        return list;
    }

    /**
     * 内置 {@link #CHAPTER} 的命中收集 —— **行级预筛 + 命中行才跑正则**。
     *
     * <p>★★不要改回 {@code CHAPTER.matcher(整本).find()}：内置正则带 {@code (?m)^}，
     * 引擎会对<b>每一行</b>都尝试全部三条分支，而每条分支里都有 {@code \p{P}\p{S}}
     * （两段装饰符号）和中文数字字符集 —— Android 的 {@code java.util.regex} 在
     * Unicode 类别匹配上比桌面 JDK 慢一个量级，几百章的书（十几万行、几百万字）光切章
     * 就要好几秒；首次安装后进程还没被 JIT 预热（debug 构建甚至全程解释执行）时更会拖到
     * 十几秒，用户看到的就是「卡在正在解析文本」。</p>
     *
     * <p>★为什么可以按行切分而不改变语义：内置正则里唯一可能跨行的构造是 {@code ^}
     * （{@code (?m)} 行首），其余全是行内字符类，最长尾缀 {@code [^\n]{0,40}} 明确不跨行
     * ⇒ 每个命中严格落在一行之内。于是先按 {@code '\n'} 切行、只把「可能是章名」的行交给
     * 正则，得到的 offset 与标题与整本匹配逐条相同（真机同款 534 万字样本实测 1286 章全等）。</p>
     *
     * <p>★预筛依据：正则即使全部分支都走完，最后一个分支也必然以 {@code 第}／{@code Chapter}
     * （首字母 {@code C}）开头，而「正文」型前缀只会引出 {@code 正}／{@code 作}。所以一行的
     * 第一个「实义字符」（跳过空白与装饰符号）不在这四个字里就<b>一定</b>不命中。
     * 中文小说里九成以上的行首是汉字或引号，绝大多数行只需 1~3 次 {@code charAt} 即可排除，
     * 正则只跑在真正以「第X章」开头的行上（样本里约 2%）。</p>
     */
    private static void collectBuiltinChapterMatches(String text, List<Integer> starts,
                                                     List<String> titles) {
        final int n = text.length();
        int lineStart = 0;
        while (lineStart < n) {
            int lineEnd = text.indexOf('\n', lineStart);
            if (lineEnd < 0) lineEnd = n;
            if (isChapterLineCandidate(text, lineStart, lineEnd)) {
                // region 而不是 substring：不分配字符串，且 start() 直接给绝对偏移。
                // useAnchoringBounds 默认 true ⇒ ^ 匹配 region 起点，与行首语义一致。
                Matcher m = CHAPTER.matcher(text);
                m.region(lineStart, lineEnd);
                while (m.find()) {
                    if (m.end() == m.start()) continue;
                    starts.add(m.start());
                    String t = (m.groupCount() >= 1 && m.group(1) != null) ? m.group(1) : m.group();
                    titles.add(cleanChapterTitle(t));
                }
            }
            lineStart = lineEnd + 1;
        }
    }

    /**
     * 这一行的第一个「实义字符」有没有可能是章名起点。
     *
     * <p>跳过行首空白（正则里的 {@code [ \t\u3000]}）与装饰符号串
     * （{@code [\p{P}\p{S}]+}），再看第一个剩下的字符：只有 {@code 第}／{@code C}
     * ／{@code 正}／{@code 作} 需要真跑正则。</p>
     *
     * <p>{@code Character.getType(c)} 落在 20~30 就是 {@code \p{P}\p{S}}：Java 的
     * 标点类型是 {@code DASH_PUNCTUATION(20)} ~ {@code OTHER_PUNCTUATION(24)}、
     * {@code INITIAL_QUOTE_PUNCTUATION(29)}、{@code FINAL_QUOTE_PUNCTUATION(30)}，
     * 符号类型是 {@code MATH_SYMBOL(25)} ~ {@code OTHER_SYMBOL(28)}，正好连续覆盖 20~30，
     * 中间没有别的类型 —— 用区间判断与正则的 {@code \p{P}\p{S}} 完全等价。</p>
     */
    private static boolean isChapterLineCandidate(String text, int from, int to) {
        int p = from;
        while (p < to) {
            char c = text.charAt(p);
            if (c == ' ' || c == '\t' || c == '\u3000') {
                p++;
                continue;
            }
            // ★常用汉字快路径：汉字不可能是装饰符号，所以命中区里只可能是「第/正/作」，
            //   其余汉字当场判否 —— 省掉 Character.getType 的调用（在 Android 上它要查
            //   Unicode 属性表）。中文小说里绝大多数行首就是这几个区的汉字，这条快路径
            //   让预筛退化成「一次 charAt + 两三次比较」。
            if (c >= 0x4E00 && c <= 0x9FFF) {
                return c == '第' || c == '正' || c == '作';
            }
            int type = Character.getType(c);
            if (type >= Character.DASH_PUNCTUATION && type <= Character.FINAL_QUOTE_PUNCTUATION) {
                p++;
                continue;
            }
            break;
        }
        if (p >= to) return false;   // 全是空白/装饰符号的行不可能命中
        char c = text.charAt(p);
        return c == '第' || c == 'C' || c == '正' || c == '作';
    }

    /**
     * 收集一个模式的全部命中：章首 offset + 目录标题。
     *
     * <p>★零宽命中（{@code m.start() == m.end()}）直接跳过：用户手填的正则可以写出
     * {@code (?=…)} / {@code ^} 这种零宽模式，不跳的话全书每一行都会变成一个空标题章节。</p>
     *
     * <p>★标题取捕获组 1（真正的「第X章…」本体），把行首的「正文」前缀从目录标题里去掉
     * —— 目录里显示「第一章 初入江湖」而不是「正文 第一章 初入江湖」；章首 offset 仍用
     * m.start()（含前缀那一行的行首），跳章落点才会对齐到正文行。标题再经 cleanChapterTitle
     * 清一次尾部：装饰符号在组内（「===第一章===」捕获到的是「第一章===」），以及「【第一章】」
     * 这种左括号被前缀吃掉后残留在尾部的孤立右括号。</p>
     *
     * <p>★只有模式真的带捕获组时才取 group(1)：内置规则与 {@link TocRuleInfer}
     * 的推断结果都恰好只有 1 个组，但用户**手填**的正则可以没有组 ——
     * 无组时 {@code group(1)} 抛 IndexOutOfBoundsException（实测 JDK17：{@code No group 1}），
     * 预览/应用时直接崩，所以先问 groupCount，没组就退回整段匹配。</p>
     */
    private static void collectChapterMatches(String text, Pattern pattern,
                                              List<Integer> starts, List<String> titles) {
        Matcher m = pattern.matcher(text);
        while (m.find()) {
            if (m.end() == m.start()) continue;
            starts.add(m.start());
            String t = (m.groupCount() >= 1 && m.group(1) != null) ? m.group(1) : m.group();
            titles.add(cleanChapterTitle(t));
        }
    }

    /**
     * 归并两套「已按 start 升序」的命中（内置 + 自定义）进第一套（就地改写）。
     * start 完全相同 = 同一行被两套规则同时命中（如「第82章 英雄」内置和自定义都认），
     * 只保留一条，标题取**内置**的 —— 自定义规则是「补漏」，不该把原本已识别章节的标题改掉。
     */
    private static void mergeChapterMatches(List<Integer> starts, List<String> titles,
                                            List<Integer> addStarts, List<String> addTitles) {
        int i = 0, j = 0;
        List<Integer> outStarts = new ArrayList<>(starts.size() + addStarts.size());
        List<String> outTitles = new ArrayList<>(titles.size() + addTitles.size());
        while (i < starts.size() || j < addStarts.size()) {
            int s;
            String t;
            if (j >= addStarts.size()
                    || (i < starts.size() && starts.get(i).intValue() <= addStarts.get(j).intValue())) {
                s = starts.get(i).intValue();
                t = titles.get(i);
                i++;
            } else {
                s = addStarts.get(j).intValue();
                t = addTitles.get(j);
                j++;
            }
            if (!outStarts.isEmpty() && outStarts.get(outStarts.size() - 1).intValue() == s) {
                continue; // 同 start 去重（内置先入，故内置标题胜出）
            }
            outStarts.add(s);
            outTitles.add(t);
        }
        starts.clear();
        starts.addAll(outStarts);
        titles.clear();
        titles.addAll(outTitles);
    }

    /**
     * 按排除规则剔除章首命中：对每个章首所在**整行**做 find，命中即剔
     * （就地双指针压缩，保序）。剔完后 starts/titles 同步变短，调用方按新列表
     * 重建区间 —— 被剔章节的内容自然并进上一章。
     */
    private static void filterExcluded(String text, List<Integer> starts, List<String> titles,
                                       Pattern exclude) {
        int w = 0;
        for (int r = 0; r < starts.size(); r++) {
            if (lineMatchesExclude(text, starts.get(r), exclude)) continue;
            if (w != r) {
                starts.set(w, starts.get(r));
                titles.set(w, titles.get(r));
            }
            w++;
        }
        while (starts.size() > w) {
            starts.remove(starts.size() - 1);
            titles.remove(titles.size() - 1);
        }
    }

    /** 章首所在整行（从章首到行尾）是否命中排除规则。 */
    private static boolean lineMatchesExclude(String text, int start, Pattern exclude) {
        int lineEnd = text.indexOf('\n', start);
        if (lineEnd < 0) lineEnd = text.length();
        return exclude.matcher(text.substring(start, lineEnd)).find();
    }

    /**
     * 目录里显示的章节名：去掉尾部的装饰符号与孤立的右括号。
     * 例：「第一章===」→「第一章」；「第一章 ===」→「第一章」；「第1章】」→「第1章」。
     * ★不做「见括号就剥」：只剥那些**在标题里找不到配对左括号**的右括号，
     *   所以「第一章 【完】」这种正常内容会被原样保留。
     */
    private static String cleanChapterTitle(String raw) {
        String t = raw == null ? "" : raw.trim();
        // ① 尾部的装饰符号：「第一章===」→「第一章」，「☆第六章☆」→「第六章」。
        //    ★只吃「符号类」（\p{S}，如 === *** ～～ ☆ ★ ◆ ※ 〓 与全角＝）和
        //      几个纯装饰的标点（- _ # + < > · • —）；
        //      句读（。，！？；：）与「【完】」的右括号都不在里面，
        //      所以「第一章 【完】」「第一章 谁赢了？」这种正常标题不会被削。
        //      括号交给下面 ② 单独按配对判断。
        t = TITLE_TAIL_DECOR.matcher(t).replaceFirst("").trim();
        // ② 尾部孤立的右括号：「第一章】」→「第一章」；「第一章 【完】」保持不变（标题里有「【」）。
        if (t.length() > 1) {
            String open = "【《「『〈〔（([{";
            String close = "】》」』〉〕）)]}";
            int ci = close.indexOf(t.charAt(t.length() - 1));
            if (ci >= 0 && t.indexOf(open.charAt(ci)) < 0) {
                t = t.substring(0, t.length() - 1).trim();
            }
        }
        return t.isEmpty() ? (raw == null ? "" : raw.trim()) : t;
    }

    /**
     * 换行归一：CRLF / CR 统一成 LF。
     *
     * <p>★★这里是「大 TXT 打不开」的真凶，别再改回 {@code String.replace}：
     * Android 的 {@code String.replace(CharSequence, CharSequence)} 内部走
     * {@code Pattern.compile(target, LITERAL)} + 逐段 {@code StringBuilder.append}，
     * 一本 450 万字、十几万行的 CRLF 书要**几十秒**（真机 thread dump 实测：解析线程 66s CPU
     * 全耗在这行，界面就一直停在「正在解析文本…」）；同一行代码在桌面 JDK 上只要几百毫秒
     * —— 这也是「电脑上测不出来、手机上卡死」的典型来源。</p>
     *
     * <p>改成**单趟 char 扫描**：一次 {@code getChars} 拷进 char[]，边走边写回同一个数组
     * （写指针永远不追上读指针），CRLF 只产出一个 LF。整本只分配一份 char[]，
     * 耗时是 O(n) 的 memcpy 级，450 万字在真机上几十毫秒。</p>
     */
    private static String normalizeNewlines(String text) {
        if (text == null) return null;
        final int n = text.length();
        final int firstCr = text.indexOf('\r');
        if (firstCr < 0) return text;            // 纯 LF：一份都不拷
        final char[] buf = new char[n];
        text.getChars(0, n, buf, 0);
        int w = 0;
        for (int r = 0; r < n; r++) {
            char ch = buf[r];
            if (ch != '\r') {
                buf[w++] = ch;
                continue;
            }
            buf[w++] = '\n';
            // CRLF 只产出一个 LF：下一个若不是 LF 就不用多走一步
            if (r + 1 < n && buf[r + 1] == '\n') r++;
        }
        return new String(buf, 0, w);
    }

    public static String detectEncoding(byte[] bytes) {
        if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF) {
            return "UTF-8";
        }
        if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xFE) {
            return "UTF-16LE";
        }
        if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFE && (bytes[1] & 0xFF) == 0xFF) {
            return "UTF-16BE";
        }
        if (isUtf8(bytes)) return "UTF-8";
        // 退化为 GBK（覆盖简体中文绝大多数场景；如需繁体可再尝试 BIG5）
        return "GBK";
    }

    /**
     * 整份数据是否为合法 UTF-8（有任何一个字节不合法就返回 false ⇒ 判定为 GBK）。
     *
     * <p>★刻意用「4KB 小缓冲流式解码」而不是 {@code dec.decode(ByteBuffer.wrap(b))} 一把梭：
     * 后者内部会按 averageCharsPerByte 预分配一份**跟文件等量**的 CharBuffer
     * （50MB 的书就是 50MB+ 的一次性分配），实测 128MB 堆的大 TXT 正是崩在这一行。
     * 改成流式后结果与原来完全一致（同样是一遇非法字节就 false），但内存占用固定 4KB。</p>
     */
    private static boolean isUtf8(byte[] b) {
        try {
            CharsetDecoder dec = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT);
            ByteBuffer in = ByteBuffer.wrap(b);
            CharBuffer out = CharBuffer.allocate(4096);
            for (;;) {
                // 输入整份就是全部内容，直接按 endOfInput=true 解码；
                // 缓冲写满（isOverflow）就清空继续，直到 underflow（读完）。
                CoderResult cr = dec.decode(in, out, true);
                if (cr.isError()) return false;
                if (cr.isOverflow()) {
                    out.clear();
                    continue;
                }
                break;
            }
            for (;;) {
                CoderResult cr = dec.flush(out);
                if (cr.isError()) return false;
                if (cr.isOverflow()) {
                    out.clear();
                    continue;
                }
                break;
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static byte[] readAll(File file) throws IOException {
        try (FileInputStream in = new FileInputStream(file)) {
            long len = file.length();
            if (len > Integer.MAX_VALUE - 8) len = Integer.MAX_VALUE - 8;
            byte[] buf = new byte[(int) len];
            int off = 0, n;
            while ((n = in.read(buf, off, buf.length - off)) > 0) off += n;
            if (off != buf.length) {
                byte[] b2 = new byte[off];
                System.arraycopy(buf, 0, b2, 0, off);
                return b2;
            }
            return buf;
        }
    }
}

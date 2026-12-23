package com.comicreader.utils.ebook;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 目录规则推断：用户每行输入一条章节标题（**不带任何正则**），据此自动推断出章节识别正则。
 * 供「自定义目录规则」弹窗使用 —— 内置规则（{@link TxtParser} 的 CHAPTER）识别不了的目录格式，
 * 由用户喂几行样例，这里把样例的公共结构泛化成一条 Java 正则，交给 TxtParser 重新切章。
 *
 * <p>算法（多样本「段级 LCS 共识 + 按字符类别泛化」）：</p>
 * <ol>
 *   <li>每行切成「段」序列：ASCII 数字连续段 / 全角数字连续段 / 汉字数字连续段 / 其它单字符；</li>
 *   <li>多样本求段级最长公共子序列（LCS）作为「共识骨架」—— 常量与数字段落在共识里，
 *       标题等差异区是共识段之间的「间隔」；</li>
 *   <li>共识段按类别生成正则：常量原样（转义），数字段泛化为 {@code \d+} / 汉字数字类 / 合并数字类；</li>
 *   <li>间隔段按内容泛化：纯数字 → 数字类；否则 → 标题区 {@code [^\n]{0,80}}（贪婪收到行尾）
 *       或中间可变区 {@code [^\n]{1,80}?}（非贪婪）；</li>
 *   <li>安全阀：共识信息量（常量字符数 + 数字段最大跨度）少于 2 字符、或不足最短样例的 25% 一律拒绝
 *       —— 「楔子 / 尾声」这种无公共结构的行推断不出规则，硬猜会误匹配正文。</li>
 *   <li>排除模式（{@code forExclusion=true}，供「排除规则」用）：共识段取**全部**
 *       （含第一个数字段之后的常量，如「1932年…」的「年」），且**不收尾部标题区** ——
 *       排除规则只认「行首格式前缀」，命中整行即从目录里剔除；尾部 {@code [^\n]{0,80}}
 *       只会把该排除的面放宽（年月日行尾的散文也参与匹配），排除要的是紧格式。</li>
 * </ol>
 *
 * <p>输出正则与内置 CHAPTER 完全同构：{@code (?m)^[ \t\u3000]*} 行首锚定（★水平空白类，
 * 绝不用 {@code \s} —— 它含换行，会让独占一行的章名把下一行吃进标题，见 TxtParser 注释），
 * 一个捕获组包住「从第一个共识段到行尾」，TxtParser.splitChapters 直接消费。</p>
 *
 * <p>纯 JDK 逻辑（无 Android 依赖），可直接 javac + java 跑用例验证。</p>
 */
public final class TocRuleInfer {

    /** 推断结果。{@code ok=false} 时 {@code error} 给出可向用户展示的原因。 */
    public static final class Result {
        public boolean ok;
        /** 完整 Java 正则（含行首锚定与捕获组），交给 TxtParser.resplit */
        public String regex;
        /** 人类可读的格式描述，如「第 + 数字 + 章 + 标题」 */
        public String desc;
        /** 失败原因（ok=false 时非空） */
        public String error;

        public Result() {
        }
    }

    // 段类型
    private static final int T_NUM = 0;   // ASCII 数字 0-9 连续段
    private static final int T_FNUM = 1;  // 全角数字 ０-９ 连续段
    private static final int T_CNUM = 2;  // 汉字数字连续段
    private static final int T_CHAR = 3;  // 其它单字符

    private static final String CNUM_CHARS = "〇零一二三四五六七八九十百千两壹贰叁肆伍陆柒捌玖拾佰仟";
    private static final String FNUM_CHARS = "０１２３４５６７８９";

    /** 一行切段后的元素。 */
    private static final class Seg {
        final int type;
        final String text;

        Seg(int type, String text) {
            this.type = type;
            this.text = text;
        }
    }

    private TocRuleInfer() {
    }

    public static Result infer(List<String> rawSamples) {
        return infer(rawSamples, false);
    }

    /**
     * @param forExclusion true = 推「排除规则」：只认行首格式前缀（如用户喂
     *        「1932年在内战最后阶段宣布退位的德皇」+「1933年3月1日，议会中来自东普鲁士的议员团体提出了对奥匈的弹劾案」
     *        → {@code (?m)^[ \t\u3000]*(\d+年[^\n]{1,80}?的)}），TxtParser 用它把正文里
     *        年月日开头的行从章节里踢掉；false = 推正向章节规则（同 {@link #infer(List)}）。
     */
    public static Result infer(List<String> rawSamples, boolean forExclusion) {
        Result r = new Result();

        // ① 清洗：trim、去空行；少于 2 行无法推断结构；过多取前 30 行
        List<String> lines = new ArrayList<>();
        if (rawSamples != null) {
            for (String s : rawSamples) {
                if (s == null) continue;
                String t = s.trim();
                if (t.isEmpty()) continue;
                if (t.length() > 100) t = t.substring(0, 100);
                lines.add(t);
                if (lines.size() >= 30) break;
            }
        }
        if (lines.size() < 2) {
            r.error = "请至少输入 2 行章节标题";
            return r;
        }

        // ② 每行切段
        List<List<Seg>> seqs = new ArrayList<>();
        for (String ln : lines) seqs.add(splitSegs(ln));

        // ③ 段级 LCS 共识骨架（与所有样本的公共子序列）
        List<Seg> cons = seqs.get(0);
        for (int i = 1; i < seqs.size(); i++) {
            cons = lcs(cons, seqs.get(i));
            if (cons.isEmpty()) break;
        }

        // ④ 安全阀 A：共识信息量 = 常量字符数 + 数字段在各样本中的最大跨度。
        //    「楔子 / 尾声」共识为空；「第1章 x / Chapter 2 y」共识只有 1 个空格 —— 都拒。
        int minLen = Integer.MAX_VALUE;
        for (String ln : lines) minLen = Math.min(minLen, ln.length());
        int[][] loc = new int[seqs.size()][];
        for (int i = 0; i < seqs.size(); i++) loc[i] = locate(cons, seqs.get(i));
        int consWeight = 0;
        for (int j = 0; j < cons.size(); j++) {
            Seg c = cons.get(j);
            if (c.type == T_CHAR) {
                consWeight += c.text.length();
            } else {
                int maxLen = 1;
                for (int i = 0; i < seqs.size(); i++) {
                    int p = loc[i][j];
                    if (p >= 0 && p < seqs.get(i).size()) {
                        maxLen = Math.max(maxLen, seqs.get(i).get(p).text.length());
                    }
                }
                consWeight += maxLen;
            }
        }
        if (consWeight < 2 || consWeight * 4 < minLen) {
            r.error = "样例之间的相同文字太少（共同部分仅 " + consWeight + " 字符），无法可靠推断，请换几行格式一致的标题";
            return r;
        }

        // ⑤ 头区间（第一个共识段之前）：全空 → 无前缀；全同 → 字面量；全符号 → 可选符号前缀；
        //    含汉字/字母且不一致 → 拒绝并提示
        List<String> heads = new ArrayList<>();
        for (int i = 0; i < seqs.size(); i++) {
            StringBuilder hb = new StringBuilder();
            for (int p = 0; p < loc[i][0]; p++) hb.append(seqs.get(i).get(p).text);
            heads.add(hb.toString());
        }
        String headRegex = "";
        boolean allEmpty = true;
        for (String h : heads) if (!h.isEmpty()) allEmpty = false;
        if (!allEmpty) {
            boolean allSame = true;
            for (String h : heads) if (!h.equals(heads.get(0))) allSame = false;
            if (allSame) {
                headRegex = "(?:" + quote(heads.get(0)) + ")?";
            } else {
                boolean allSym = true;
                for (String h : heads) {
                    for (int k = 0; k < h.length(); k++) {
                        if (!isSymOrSpace(h.charAt(k))) {
                            allSym = false;
                            break;
                        }
                    }
                    if (!allSym) break;
                }
                if (allSym) {
                    headRegex = "[\\p{P}\\p{S}]*";
                } else {
                    r.error = "样例行首内容不一致（如「" + heads.get(0) + "」），请只输入从章节号开始的部分";
                    return r;
                }
            }
        }

        // ⑥ 生成正则主体：头区间已单独处理，这里按「格式共识段 + 共识段之间的间隔」交替拼装，
        //    第一个数字共识段（章号）之后到行尾的是标题区（贪婪收到行尾）。
        //    注意 j==0 时前面没有共识段，它前面的内容就是头区间（已在 ⑤ 处理），不能重复。

        // ★标题区边界 = 第一个「数字共识段」（章号）。它之后的一切（共识字面量 + 差异段）
        //   一律整体泛化成标题区，不当格式常量 —— 章号后缀（「章」、二级序号）与标题
        //   都会被 LCS 的 segEqual（数字段按 type 匹配）并进共识，「076 犯五月份…76 /
        //   077 犯五月份…77」的共识含 犯、五、月份病的时候就该写福如、结尾 76/77，
        //   旧版把标题套路文字钉进正则，书名各异的章节整章漏掉。行首到第一个章号的
        //   字面量（第 / Chapter / 【 / ===）是格式前缀，保留；「第X章」的「章」进标题区
        //   泛化后（第[汉字数字]+[^\n]{0,80}）照样匹配同类行，且更宽容。
        int firstNum = -1;
        for (int j = 0; j < cons.size(); j++) {
            if (cons.get(j).type != T_CHAR) {
                firstNum = j;
                break;
            }
        }
        List<Seg> fmt = firstNum >= 0 ? new ArrayList<>(cons.subList(0, firstNum + 1)) : cons;
        int baseIdx = firstNum >= 0 ? firstNum : cons.size() - 1;
        List<String> tailTexts = new ArrayList<>();
        for (int i = 0; i < seqs.size(); i++) {
            StringBuilder tb = new StringBuilder();
            int base = loc[i][baseIdx];
            for (int p = base + 1; p < seqs.get(i).size(); p++) {
                tb.append(seqs.get(i).get(p).text);
            }
            tailTexts.add(tb.toString());
        }

        // ★排除模式用**全部共识段**（含第一个数字段之后的常量「年」「章」），
        //   正向模式只用到第一个数字共识段（章号）为止，其后进标题区。
        List<Seg> segs = forExclusion ? cons : fmt;

        StringBuilder body = new StringBuilder();
        List<String> descParts = new ArrayList<>();
        if (!headRegex.isEmpty()) descParts.add("行首符号");
        StringBuilder literalRun = new StringBuilder(); // 相邻字面量段合并成一个 desc 词
        for (int j = 0; j < segs.size(); j++) {
            if (j > 0) {
                // 中间间隔：fmt[j-1] 与 fmt[j] 之间的差异区（非贪婪，绝不吃到行尾）
                List<String> gapTexts = new ArrayList<>();
                for (int i = 0; i < seqs.size(); i++) {
                    StringBuilder gb = new StringBuilder();
                    for (int p = loc[i][j - 1] + 1; p < loc[i][j]; p++) gb.append(seqs.get(i).get(p).text);
                    gapTexts.add(gb.toString());
                }
                String gap = gapPart(gapTexts, false);
                if (!gap.isEmpty()) {
                    if (literalRun.length() > 0) {
                        descParts.add(literalRun.toString());
                        literalRun.setLength(0);
                    }
                    body.append(gap);
                    descParts.add("任意内容");
                }
            }
            // 格式共识段本身
            Seg c = segs.get(j);
            if (c.type == T_CHAR) {
                body.append(quote(c.text));
                literalRun.append(c.text);
            } else {
                // 数字段：看各样本对应文本，决定泛化类别
                List<String> numTexts = new ArrayList<>();
                for (int i = 0; i < seqs.size(); i++) {
                    int p = loc[i][j];
                    numTexts.add(p >= 0 && p < seqs.get(i).size() ? seqs.get(i).get(p).text : "");
                }
                if (literalRun.length() > 0) {
                    descParts.add(literalRun.toString());
                    literalRun.setLength(0);
                }
                body.append(digitClass(numTexts));
                descParts.add("数字");
            }
        }
        // 尾部间隔（第一个数字共识段之后到行尾）—— 一定是标题区
        // ★排除模式（forExclusion）整块跳过，理由见 segs 处注释。
        if (!forExclusion && !fmt.isEmpty()) {
            String tail = gapPart(tailTexts, true);
            if (!tail.isEmpty()) {
                if (literalRun.length() > 0) {
                    descParts.add(literalRun.toString());
                    literalRun.setLength(0);
                }
                body.append(tail);
                descParts.add("标题");
            }
        }
        if (literalRun.length() > 0) descParts.add(literalRun.toString());

        String regex = "(?m)^[ \\t\\u3000]*" + headRegex + "(" + body + ")";
        // ⑦ 编译校验（理论上必然成功，兜底）
        try {
            Pattern.compile(regex);
        } catch (PatternSyntaxException e) {
            r.error = "推断结果无法编译，请调整样例";
            return r;
        }
        r.ok = true;
        r.regex = regex;
        r.desc = String.join(" + ", descParts);
        return r;
    }

    /**
     * 排除规则的「勾选版」：用户在「当前规则生成的目录」里勾掉不要的章节，这里把勾选项
     * 变成一条排除正则（TxtParser.filterExcluded 消费：命中章首所在整行即踢）。
     *
     * <ul>
     *   <li>0 行 → null（不排除）；</li>
     *   <li>1 行 → 该行的<b>精确匹配</b>（行首/行尾空白容差，只踢这一章）；</li>
     *   <li>≥2 行 → 先按 forExclusion 模式推断「行首格式」—— 同格式的行一并排除
     *       （用户只勾 2~3 条样例，成百上千条同类误匹配全排掉）；推断失败
     *       （行间没有公共结构）回落为多条精确文本的并集，至少保证勾选的几行被踢掉。</li>
     * </ul>
     *
     * <p>输入行建议传「章首所在整行」（TxtParser.filterExcluded 匹配的就是它），
     * 前后空白无所谓 —— 内部统一 trim，正则两头都有空白容差。</p>
     */
    public static String inferExclusion(List<String> rawLines) {
        List<String> lines = new ArrayList<>();
        if (rawLines != null) {
            for (String s : rawLines) {
                if (s == null) continue;
                String t = s.trim();
                if (t.isEmpty()) continue;
                lines.add(t);
            }
        }
        if (lines.isEmpty()) return null;
        if (lines.size() == 1) {
            String rx = "(?m)^[ \\t\\u3000]*" + quote(lines.get(0)) + "[ \\t\\u3000]*$";
            try {
                Pattern.compile(rx);
                return rx;
            } catch (PatternSyntaxException e) {
                return null;
            }
        }

        Result r = infer(lines, true);
        if (r.ok) return r.regex;
        StringBuilder sb = new StringBuilder("(?m)^[ \\t\\u3000]*(?:");
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) sb.append('|');
            sb.append(quote(lines.get(i)));
        }

        String rx = sb.append(')').toString();
        try {
            Pattern.compile(rx);
            return rx;
        } catch (PatternSyntaxException e) {
            return null;
        }
    }

    // ===== 内部工具 =====

    /** 一行切段：数字三类连续段 + 其它单字符。 */
    private static List<Seg> splitSegs(String s) {
        List<Seg> out = new ArrayList<>();
        int i = 0;
        int n = s.length();
        while (i < n) {
            char c = s.charAt(i);
            int type;
            if (c >= '0' && c <= '9') type = T_NUM;
            else if (FNUM_CHARS.indexOf(c) >= 0) type = T_FNUM;
            else if (CNUM_CHARS.indexOf(c) >= 0) type = T_CNUM;
            else {
                out.add(new Seg(T_CHAR, String.valueOf(c)));
                i++;
                continue;
            }
            int j = i;
            while (j < n && typeOf(s.charAt(j)) == type) j++;
            out.add(new Seg(type, s.substring(i, j)));
            i = j;
        }
        return out;
    }

    private static int typeOf(char c) {
        if (c >= '0' && c <= '9') return T_NUM;
        if (FNUM_CHARS.indexOf(c) >= 0) return T_FNUM;
        if (CNUM_CHARS.indexOf(c) >= 0) return T_CNUM;
        return T_CHAR;
    }

    /** 段相等：类型相同；T_CHAR 还要求字符相同。 */
    private static boolean segEqual(Seg a, Seg b) {
        if (a.type != b.type) return false;
        if (a.type == T_CHAR) return a.text.equals(b.text);
        return true;
    }

    /** 段级 LCS。 */
    private static List<Seg> lcs(List<Seg> a, List<Seg> b) {
        int n = a.size();
        int m = b.size();
        if (n == 0 || m == 0) return new ArrayList<>();
        int[][] dp = new int[n + 1][m + 1];
        for (int i = n - 1; i >= 0; i--) {
            for (int j = m - 1; j >= 0; j--) {
                dp[i][j] = segEqual(a.get(i), b.get(j))
                        ? dp[i + 1][j + 1] + 1
                        : Math.max(dp[i + 1][j], dp[i][j + 1]);
            }
        }
        List<Seg> out = new ArrayList<>();
        int i = 0;
        int j = 0;
        while (i < n && j < m) {
            if (segEqual(a.get(i), b.get(j))) {
                out.add(a.get(i));
                i++;
                j++;
            } else if (dp[i + 1][j] >= dp[i][j + 1]) {
                i++;
            } else {
                j++;
            }
        }
        return out;
    }

    /** 共识段序列在样本段序列中的下标（贪心最早匹配；cons 必为 seq 子序列）。 */
    private static int[] locate(List<Seg> cons, List<Seg> seq) {
        int[] idx = new int[cons.size()];
        int j = 0;
        for (int p = 0; p < seq.size() && j < cons.size(); p++) {
            if (segEqual(seq.get(p), cons.get(j))) {
                idx[j] = p;
                j++;
            }
        }
        for (; j < cons.size(); j++) idx[j] = -1;
        return idx;
    }

    /**
     * 间隔段（共识段之间的差异区）泛化：
     * 空 → 空；纯数字类 → 数字类；否则 → 标题区/中间可变区。
     *
     * @param texts 各样本在该区间的文本
     * @param tail  true = 最后一个间隔（标题区，贪婪收到行尾）；false = 中间可变区（非贪婪）
     */
    private static String gapPart(List<String> texts, boolean tail) {
        boolean any = false;
        for (String t : texts) if (!t.isEmpty()) any = true;
        if (!any) return "";
        boolean allNum = true;
        for (String t : texts) {
            for (int k = 0; k < t.length(); k++) {
                if (typeOf(t.charAt(k)) == T_CHAR) {
                    allNum = false;
                    break;
                }
            }
            if (!allNum) break;
        }
        if (allNum) return digitClass(texts);
        return tail ? "[^\\n]{0,80}" : "[^\\n]{1,80}?";
    }

    /** 数字段/纯数字间隔的正则类：全 ASCII → \d+；全汉字数字 → 汉字数字类；混合 → 合并类。 */
    private static String digitClass(List<String> texts) {
        boolean hasAscii = false;
        boolean hasFn = false;
        boolean hasCn = false;
        for (String t : texts) {
            for (int k = 0; k < t.length(); k++) {
                int ty = typeOf(t.charAt(k));
                if (ty == T_NUM) hasAscii = true;
                else if (ty == T_FNUM) hasFn = true;
                else if (ty == T_CNUM) hasCn = true;
            }
        }
        if (hasAscii && !hasFn && !hasCn) return "\\d+";
        if (hasCn && !hasAscii && !hasFn) return "[" + CNUM_CHARS + "]+";
        if (hasFn && !hasAscii && !hasCn) return "[" + FNUM_CHARS + "]+";
        return "[0-9" + FNUM_CHARS + CNUM_CHARS + "]+";
    }

    /** 正则元字符转义（逐字符；空格保留原样）。 */
    private static String quote(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ("\\.[]{}()*+?^$|".indexOf(c) >= 0) sb.append('\\');
            sb.append(c);
        }
        return sb.toString();
    }

    /** 符号 / 空白类字符（\p{P}\p{S} 加三种空白）—— 用于判定行首可变前缀。 */
    private static boolean isSymOrSpace(char c) {
        if (c == ' ' || c == '\t' || c == '\u3000') return true;
        int t = Character.getType(c);
        return t == Character.START_PUNCTUATION || t == Character.END_PUNCTUATION
                || t == Character.CONNECTOR_PUNCTUATION || t == Character.DASH_PUNCTUATION
                || t == Character.OTHER_PUNCTUATION || t == Character.INITIAL_QUOTE_PUNCTUATION
                || t == Character.FINAL_QUOTE_PUNCTUATION
                || t == Character.MATH_SYMBOL || t == Character.CURRENCY_SYMBOL
                || t == Character.MODIFIER_SYMBOL || t == Character.OTHER_SYMBOL;
    }

    /** 字母 / 汉字类字符（\p{L}）—— 尾部共识裁剪用：标题公共首字属于这类，要泛化掉。 */
    private static boolean isLetterLike(char c) {
        int t = Character.getType(c);
        return t == Character.UPPERCASE_LETTER || t == Character.LOWERCASE_LETTER
                || t == Character.TITLECASE_LETTER || t == Character.MODIFIER_LETTER
                || t == Character.OTHER_LETTER;
    }
}

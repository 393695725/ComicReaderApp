package com.comicreader.utils.ebook.tts;

/**
 * 听书用的断句器：把整本纯文本按「句」切开，每次只返回 [start, end) 两个偏移。
 *
 * <p>为什么不用「整章一次 speak」：系统 TTS 的 {@code QUEUE_FLUSH} 一次只吞一段文本，
 * 整章丢进去就再也收不回来 —— 没法暂停在某一句、没法上一句/下一句、也没法把听书位置
 * 回写成阅读进度。所以统一按句投喂，一句话一个 utteranceId，由 {@link TtsSession} 串起来。
 *
 * <p>切句口径：
 * <ul>
 *   <li>主终止符：{@code 。！？!?；;…} 与换行；终止符后面紧跟的收尾引号/括号一并吞掉
 *       （「他说：『走吧。』」要在「。』」之后断，否则收尾引号会单独成句、被念成停顿）；</li>
 *   <li>次级断点：{@code ，、,：:} —— 只在单句超过 {@link #MAX_LEN} 字时才启用，
 *       避免一大段没有句号的网络小说被硬切成半句话；真的找不到次级断点就硬切；</li>
 *   <li>纯空白/纯标点的碎片直接跳过（引擎念出来是几声杂音，还会让进度条原地踏步）。</li>
 * </ul>
 *
 * <p>★偏移一律相对 {@code fullText}（TxtParser 归一化后的整本字符串），
 * 与阅读器的 {@code currentCharOffset} / {@code pageStartChars} 同一坐标系，
 * 这样「听到哪、页面翻到哪」才能对得上。
 */
public final class SentenceSplitter {

    /** 单句上限。远小于 TextToSpeech.getMaxSpeechInputLength()（约 4000），留出正常停顿。 */
    public static final int MAX_LEN = 180;

    private SentenceSplitter() {
    }

    /**
     * 取 {@code from} 之后的下一个句子。
     *
     * @return {@code int[]{start, end}}；已到文末返回 null
     */
    public static int[] next(String text, int from) {
        if (text == null) return null;
        final int n = text.length();
        if (from < 0) from = 0;
        int i = from;
        // 跳过段首空白与零宽字符（段间通常有 \n\n，不跳过的话会切出一堆空句）
        while (i < n && (isSpace(text.charAt(i)) || isInvisible(text.charAt(i)))) i++;
        if (i >= n) return null;

        final int start = i;
        int secondary = -1;   // 最近一个次级断点（断点之后的位置）
        int end = -1;

        while (i < n) {
            char c = text.charAt(i);
            if (isTerminator(c)) {
                // 吞掉紧跟的收尾符号：「。”」「！』」「…）」
                int j = i + 1;
                while (j < n && (isCloser(text.charAt(j)) || isInvisible(text.charAt(j)))) j++;
                end = j;
                break;
            }
            if (isSecondary(c)) secondary = i + 1;
            i++;
            if (i - start >= MAX_LEN) {
                end = (secondary > start) ? secondary : i;
                break;
            }
        }
        if (end < 0) end = n;                      // 文末无终止符
        // 去掉句尾空白（含换行），否则 Q 里会带一串空白，部分引擎会多停一拍
        while (end > start && isSpace(text.charAt(end - 1))) end--;
        if (end <= start) {
            // 理论上只会出现在「全是空白」时，而空白在开头已跳过；保险起见前移一格
            return next(text, start + 1);
        }
        return new int[]{start, end};
    }

    /**
     * 取 {@code before} 之前（不含包含 before 的那一句）的上一句。
     * 用「向前取一段窗口再正向扫」实现：句子最长 {@link #MAX_LEN}，窗口给 6 倍足够。
     *
     * @return {@code int[]{start, end}}；已是全文第一句则返回 null
     */
    public static int[] prev(String text, int before) {
        if (text == null || before <= 0) return null;
        int from = Math.max(0, before - MAX_LEN * 6);
        int[] last = null;
        int i = from;
        for (int guard = 0; guard < 400; guard++) {
            int[] r = next(text, i);
            if (r == null) break;
            // ★只有「整句都在 before 之前」才算上一句：跨越 before 的那一句正是当前句，
            // 拿它当「上一句」会变成原地重念（停在句中时尤其明显）。
            if (r[1] > before) break;
            last = r;
            i = r[1];
        }
        return last;
    }

    /**
     * 听书前的轻量清洗：去零宽字符、把换行/连续空白压成一个空格。
     * 不做替换字/多音字处理（那是引擎的事），只保证喂进去的串没有会让引擎打磕巴的杂质。
     */
    public static String clean(String raw) {
        if (raw == null) return "";
        StringBuilder sb = new StringBuilder(raw.length());
        boolean lastSpace = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (isInvisible(c)) continue;
            if (isSpace(c)) {
                if (!lastSpace && sb.length() > 0) sb.append(' ');
                lastSpace = true;
                continue;
            }
            sb.append(c);
            lastSpace = false;
        }
        int len = sb.length();
        while (len > 0 && sb.charAt(len - 1) == ' ') {
            sb.setLength(--len);
        }
        return sb.toString();
    }

    private static boolean isTerminator(char c) {
        return c == '。' || c == '！' || c == '？' || c == '!' || c == '?'
                || c == '；' || c == ';' || c == '…' || c == '\n' || c == '\r';
    }

    private static boolean isSecondary(char c) {
        return c == '，' || c == '、' || c == ',' || c == '：' || c == ':' || c == '—';
    }

    private static boolean isCloser(char c) {
        return c == '”' || c == '’' || c == '」' || c == '』' || c == '）' || c == ')'
                || c == '》' || c == '】' || c == '〉' || c == '”' || c == '\''
                || c == '"' || c == '】';
    }

    private static boolean isSpace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u3000' || c == '\u00A0';
    }

    private static boolean isInvisible(char c) {
        return c == '\u200B' || c == '\u200C' || c == '\u200D' || c == '\uFEFF';
    }
}

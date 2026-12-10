package com.jobcompass.index;

import java.text.Normalizer;
import java.util.Locale;

/**
 * 技能 norm_key 规范化，与 pipeline/src/jiwh/normkey.py 同一规则（用该文件的 SAMPLES 核对过）：
 * NFKC → 小写 → 删空白 → 删标点与连接符（保留 + 与 #，区分 C / C++ / C#）；不去版本号。
 */
public final class NormKey {
    /** normkey.py 的 _DROP_RE（空白另判）。 */
    private static final String DROP = "-_./\\·•,，、;；:：'\"`()（）[]【】{}<>《》!！?？|~～@&*^%$";
    /** 证据定位（grounding.py / mockllm）在此基础上多删 。…—= 四个字符。 */
    private static final String DROP_TEXT = DROP + "。…—=";

    private NormKey() {
    }

    public static String of(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String s = Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(s.length());
        s.codePoints().filter(cp -> !drop(cp, false)).forEach(sb::appendCodePoint);
        return sb.toString();
    }

    static boolean drop(int cp, boolean text) {
        return Character.isWhitespace(cp) || Character.isSpaceChar(cp) || (text ? DROP_TEXT : DROP).indexOf(cp) >= 0;
    }

    /** 逐字规范化并记录每个规范化字符在原文中的 [start, end)，用于把规范化串中的命中映射回原文。 */
    public static final class Mapped {
        public final String text;
        public final String norm;
        public final int[] start;
        public final int[] end;

        public Mapped(String text) {
            this.text = text;
            StringBuilder sb = new StringBuilder(text.length());
            int[] st = new int[text.length() * 2 + 4];
            int[] en = new int[text.length() * 2 + 4];
            int n = 0;
            for (int i = 0; i < text.length(); ) {
                int cp = text.codePointAt(i);
                int next = i + Character.charCount(cp);
                String s = Normalizer.normalize(new String(Character.toChars(cp)), Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
                for (int j = 0; j < s.length(); ) {
                    int c = s.codePointAt(j);
                    j += Character.charCount(c);
                    if (drop(c, true)) {
                        continue;
                    }
                    for (char ch : Character.toChars(c)) {
                        if (n >= st.length) {
                            st = java.util.Arrays.copyOf(st, n * 2);
                            en = java.util.Arrays.copyOf(en, n * 2);
                        }
                        sb.append(ch);
                        st[n] = i;
                        en[n] = next;
                        n++;
                    }
                }
                i = next;
            }
            this.norm = sb.toString();
            this.start = st;
            this.end = en;
        }

        /** 规范化后的 needle 在原文中的第一处区间；找不到返回 null。 */
        public int[] find(String needle, int from) {
            String nk = normText(needle);
            if (nk.isEmpty()) {
                return null;
            }
            int pos = norm.indexOf(nk, from);
            return pos < 0 ? null : new int[]{start[pos], end[pos + nk.length() - 1], pos};
        }
    }

    /** 与 Mapped 相同口径的整串规范化（多删 。…—=）。 */
    public static String normText(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        String t = Normalizer.normalize(s, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        t.codePoints().filter(cp -> !drop(cp, true)).forEach(sb::appendCodePoint);
        return sb.toString();
    }
}

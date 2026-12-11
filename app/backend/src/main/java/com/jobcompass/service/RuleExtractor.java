package com.jobcompass.service;

import com.jobcompass.index.NormKey;
import com.jobcompass.index.SkillDict;
import com.jobcompass.index.Snapshot;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 规则抽取（大模型不可用时的降级），照 dev/mockllm/server.py 的 extract()：
 * 词表 = dim_skill 标准名 + dim_skill_alias 非正则别名（规范化键，长词优先）；英文词按词边界；
 * 证据取所在分句（超 30 字截窗口）；分句里有「优先/加分/了解/plus」判 preferred。
 * 另加一遍英文词扫描：带版本号的写法（Vue3、Python3.10）走正则别名归一；
 * 字典外、出现在技能语境里的英文技术名记为 known=false（进入 S7 候选队列）。
 */
public final class RuleExtractor {
    public record Found(String skillId, String name, String raw, String type, String level, String evidence,
                        int evStart, int evEnd, int pos, boolean known) {
    }

    private static final Pattern CLAUSE = Pattern.compile("[。；;\\n！!？?]");
    private static final Pattern PREFERRED = Pattern.compile("优先|加分|了解|plus", Pattern.CASE_INSENSITIVE);
    private static final Pattern WORD = Pattern.compile("[A-Za-z][A-Za-z0-9+#]*(?:[.\\-][A-Za-z0-9+#]+)*");
    private static final Pattern SKILL_CUE = Pattern.compile("熟悉|掌握|精通|了解|使用|会用|熟练|具备|能够|经验|优先|加分|擅长|运用|基于|开发|搭建|框架|工具");
    // ACT: 停用词只覆盖 JD 里常见的非技能英文词；漏网的进候选队列由管理员在 S7 拉黑即可。
    private static final Set<String> STOP = Set.of("and", "the", "for", "with", "etc", "plus", "years", "year", "team", "work",
            "good", "strong", "skills", "skill", "knowledge", "experience", "development", "developer", "engineer", "job",
            "offer", "base", "kpi", "okr", "b2b", "b2c", "cet", "gpa", "top", "app", "web", "hr", "ceo", "cto", "pc",
            "ok", "not", "are", "you", "our", "can", "will", "use", "using", "used", "able", "must", "have", "has", "one",
            "two", "three", "level", "senior", "junior", "intern", "remote", "bonus", "native", "english", "chinese", "via");

    private RuleExtractor() {
    }

    public static List<Found> extract(Snapshot snap, String text) {
        NormKey.Mapped m = new NormKey.Mapped(text);
        boolean[] takenN = new boolean[m.norm.length()];
        boolean[] takenO = new boolean[text.length()];
        Set<String> seen = new HashSet<>();
        List<Found> out = new ArrayList<>();
        SkillDict dict = snap.dict;

        for (Map.Entry<String, String> term : snap.terms) {
            String key = term.getKey();
            boolean ascii = key.chars().allMatch(c -> c < 128);
            if (key.length() < 2 && ascii) {
                continue;
            }
            int from = 0;
            while (true) {
                int pos = m.norm.indexOf(key, from);
                if (pos < 0) {
                    break;
                }
                int end = pos + key.length();
                int a = m.start[pos];
                int b = m.end[end - 1];
                boolean boundary = !ascii || !(asciiAlnum(text, a - 1) || asciiAlnum(text, b));
                if (boundary && !any(takenN, pos, end)) {
                    for (int i = pos; i < end; i++) {
                        takenN[i] = true;
                    }
                    for (int i = a; i < b; i++) {
                        takenO[i] = true;
                    }
                    SkillDict.Skill s = dict.skill(term.getValue());
                    if (s != null && seen.add(s.id())) {
                        out.add(found(text, a, b, s.id(), s.name(), s.type(), true));
                    }
                    break;
                }
                from = pos + 1;
            }
        }

        Matcher w = WORD.matcher(text);
        int unknown = 0;
        while (w.find()) {
            int a = w.start();
            int b = w.end();
            if (any(takenO, a, b)) {
                continue;
            }
            String tok = w.group();
            SkillDict.Hit h = dict.lookup(NormKey.of(tok));
            if (h.matched()) {
                SkillDict.Skill s = dict.skill(h.skillId());
                if (seen.add(s.id())) {
                    out.add(found(text, a, b, s.id(), s.name(), s.type(), true));
                }
            } else if ("unmatched".equals(h.status()) && unknown < 5 && candidateWord(tok)) {
                Found f = found(text, a, b, null, tok, null, false);
                if (SKILL_CUE.matcher(f.evidence()).find() && seen.add("nk:" + NormKey.of(tok))) {
                    out.add(f);
                    unknown++;
                }
            }
        }
        out.sort(Comparator.comparingInt(Found::pos));
        return out;
    }

    private static boolean candidateWord(String tok) {
        String low = tok.toLowerCase(Locale.ROOT);
        return tok.length() >= 3 && tok.length() <= 30 && !STOP.contains(low) && tok.chars().anyMatch(Character::isLetter);
    }

    /** 证据：命中所在分句（去首尾空白）；超 30 字时退到逗号小分句，仍超长取命中前 12 字起的 30 字窗口。 */
    private static Found found(String text, int a, int b, String skillId, String name, String type, boolean known) {
        int ca = 0;
        Matcher c = CLAUSE.matcher(text);
        while (c.find() && c.end() <= a) {
            ca = c.end();
        }
        int cb = text.length();
        c = CLAUSE.matcher(text);
        if (c.find(b)) {
            cb = c.start();
        }
        int s = ca;
        int e = cb;
        if (e - s > 30) {
            // 先退到逗号分隔的小分句；仍超长再取窗口，并且不把英文单词截成半截
            int sa = Math.max(text.lastIndexOf('，', a - 1), text.lastIndexOf(',', a - 1)) + 1;
            int sb = firstOf(text, b, cb, '，', ',');
            s = Math.max(ca, sa);
            e = Math.min(cb, sb);
            if (e - s > 30) {
                s = Math.max(s, a - 12);
                e = Math.min(e, Math.max(b, s + 30));
                while (s < a && asciiAlnum(text, s - 1) && asciiAlnum(text, s)) {
                    s++;
                }
                while (e > b && asciiAlnum(text, e - 1) && asciiAlnum(text, e)) {
                    e--;
                }
            }
        }
        while (s < e && Character.isWhitespace(text.charAt(s))) {
            s++;
        }
        while (e > s && Character.isWhitespace(text.charAt(e - 1))) {
            e--;
        }
        String ev = text.substring(s, e);
        String level = PREFERRED.matcher(ev).find() ? "preferred" : "required";
        return new Found(skillId, name, text.substring(a, b), type, level, ev, s, e, a, known);
    }

    private static int firstOf(String text, int from, int limit, char x, char y) {
        for (int i = from; i < limit; i++) {
            char ch = text.charAt(i);
            if (ch == x || ch == y) {
                return i;
            }
        }
        return limit;
    }

    private static boolean asciiAlnum(String text, int i) {
        if (i < 0 || i >= text.length()) {
            return false;
        }
        char ch = text.charAt(i);
        return ch < 128 && Character.isLetterOrDigit(ch);
    }

    private static boolean any(boolean[] taken, int a, int b) {
        for (int i = a; i < b; i++) {
            if (taken[i]) {
                return true;
            }
        }
        return false;
    }

    /** 规则判岗位类别（照 mockllm 的 CATEGORY_RULES，作用于岗位名称，按顺序取第一个命中）。 */
    private static final List<Map.Entry<String, Pattern>> CATEGORY_RULES = List.of(
            Map.entry("llm_aigc", Pattern.compile("大模型|aigc|llm|agent|多模态|prompt")),
            Map.entry("ai_algorithm", Pattern.compile("算法|机器学习|深度学习|视觉|cv|nlp|推荐|感知")),
            Map.entry("hardware_chip_embedded", Pattern.compile("嵌入式|硬件|芯片|ic|fpga|pcb|plc|电气|电子|机器人|无人机|单片机|固件|驱动|射频")),
            Map.entry("data_bigdata", Pattern.compile("数据|大数据|数仓|bi|etl|hadoop")),
            Map.entry("frontend_dev", Pattern.compile("前端|web|h5|小程序")),
            Map.entry("mobile_client_dev", Pattern.compile("android|ios|客户端|移动|鸿蒙|flutter|游戏开发|unity|u3d")),
            Map.entry("test_ops_security", Pattern.compile("测试|运维|安全|dba|sre|devops|网络工程")),
            Map.entry("product_ops_design", Pattern.compile("产品|运营|设计师|ui|ux|交互|视觉|策划")),
            Map.entry("sales_marketing_support", Pattern.compile("销售|市场|商务|售前|售后|支持|实施|客服|顾问")),
            Map.entry("backend_dev", Pattern.compile("java|后端|服务端|开发|工程师|架构|golang|c\\+\\+|python")));

    public static String categoryByTitle(String title) {
        if (title == null || title.isBlank()) {
            return null;
        }
        String t = title.toLowerCase(Locale.ROOT);
        return CATEGORY_RULES.stream().filter(e -> e.getValue().matcher(t).find()).map(Map.Entry::getKey).findFirst().orElse(null);
    }

    /** 没有岗位名称时按技能投票：各类别全国画像里已命中技能的权重之和取最大。 */
    public static String categoryBySkills(Snapshot snap, Set<String> skillIds) {
        String best = null;
        double bestScore = 0;
        for (String cat : snap.categoryCn.keySet()) {
            double score = 0;
            for (Snapshot.GroupSkill g : snap.group(cat, "ALL")) {
                if (skillIds.contains(g.skillId())) {
                    score += g.weight();
                }
            }
            if (score > bestScore) {
                bestScore = score;
                best = cat;
            }
        }
        return best;
    }
}

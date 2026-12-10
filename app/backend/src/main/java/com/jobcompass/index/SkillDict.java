package com.jobcompass.index;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 技能词典与别名归一，与 jiwh/llm/skilldict.py 同一顺序：黑名单 → 精确/人工/大模型去重别名（按 priority、rule_id）
 * → 正则别名（作用于 norm_key）→ 未命中。词表来自 ji_ads.dim_skill / dim_skill_alias / dim_skill_blocklist。
 */
public final class SkillDict {
    public record Skill(String id, String name, String type, String l1, String l1Cn, String emergingGroup,
                        int learnCost, String status) {
        public boolean active() {
            return status == null || "active".equals(status);
        }
    }

    public record Alias(String ruleId, String normKey, String pattern, String skillId, String ruleType, int priority) {
    }

    public record Hit(String status, String skillId, String ruleId) {
        public boolean matched() {
            return "matched".equals(status);
        }
    }

    private record Rx(Pattern p, String skillId, String ruleId) {
    }

    public final Map<String, Skill> skills;
    public final Set<String> blocked;
    private final Map<String, String[]> exact = new HashMap<>();
    private final List<Rx> regex;

    public SkillDict(Collection<Skill> skills, List<Alias> aliases, Set<String> blocked) {
        Map<String, Skill> m = new HashMap<>();
        skills.forEach(s -> m.put(s.id(), s));
        this.skills = m;
        this.blocked = blocked;
        Comparator<Alias> order = Comparator.comparingInt(Alias::priority).thenComparing(Alias::ruleId);
        aliases.stream().filter(a -> !"regex".equals(a.ruleType()) && a.normKey() != null && !a.normKey().isEmpty())
                .sorted(order).forEach(a -> exact.putIfAbsent(a.normKey(), new String[]{a.skillId(), a.ruleId()}));
        this.regex = aliases.stream().filter(a -> "regex".equals(a.ruleType()) && a.pattern() != null && !a.pattern().isEmpty())
                .sorted(order).map(a -> {
                    try {
                        return new Rx(Pattern.compile(a.pattern()), a.skillId(), a.ruleId());
                    } catch (Exception e) {
                        return null;
                    }
                }).filter(java.util.Objects::nonNull).toList();
    }

    /** norm_key → 命中状态：matched / blocked / unmatched / inactive。 */
    public Hit lookup(String key) {
        if (key == null || key.isEmpty()) {
            return new Hit("unmatched", null, null);
        }
        if (blocked.contains(key)) {
            return new Hit("blocked", null, null);
        }
        String[] hit = exact.get(key);
        if (hit == null) {
            for (Rx r : regex) {
                if (r.p().matcher(key).find()) {
                    hit = new String[]{r.skillId(), r.ruleId()};
                    break;
                }
            }
        }
        if (hit == null) {
            return new Hit("unmatched", null, null);
        }
        Skill s = skills.get(hit[0]);
        return new Hit(s != null && s.active() ? "matched" : "inactive", hit[0], hit[1]);
    }

    /** 先按写法 name，再按原文 raw 归一。 */
    public Hit lookup(String name, String raw) {
        Hit h = lookup(NormKey.of(name));
        if (!h.matched() && raw != null && !raw.equals(name)) {
            Hit r = lookup(NormKey.of(raw));
            if (r.matched() || "blocked".equals(r.status())) {
                return r;
            }
        }
        return h;
    }

    /** 规则抽取的词表：启用技能的标准名 + 非正则别名键（不含黑名单），供最长匹配。 */
    public Map<String, String> terms() {
        Map<String, String> t = new HashMap<>();
        exact.forEach((k, v) -> {
            Skill s = skills.get(v[0]);
            if (s != null && s.active()) {
                t.put(k, v[0]);
            }
        });
        skills.values().stream().filter(Skill::active).forEach(s -> {
            String k = NormKey.of(s.name());
            if (!k.isEmpty() && !exact.containsKey(k)) {
                t.putIfAbsent(k, s.id());
            }
        });
        blocked.forEach(t::remove);
        return t;
    }

    public Skill skill(String id) {
        return id == null ? null : skills.get(id);
    }
}

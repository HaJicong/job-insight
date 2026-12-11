package com.jobcompass.llm;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobcompass.config.AppProps;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.Yaml;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 读 prompts/*.md（与 Python 批处理同一批文件），渲染方式照 pipeline/src/jiwh/llm/prompts.py：
 * YAML 头 + "## system" / "## user" 两节；占位符 {{name}}，缺值即报错；领域包提供 category_block、type_block、
 * type_enum 与 few-shot（few-shot 展开成「用户模板(vars) → 助手(output 紧凑 JSON)」放在真实输入之前）。
 * 领域包目录取 JI_PROMPTS_DIR 的同级 domain_packs/it（镜像内 /app/domain_packs/it）。
 */
@Component
public class PromptStore {
    private static final Pattern PH = Pattern.compile("\\{\\{\\s*([a-zA-Z_][a-zA-Z0-9_]*)\\s*\\}\\}");
    private static final Pattern SECTION = Pattern.compile("^##\\s+(system|user)\\s*$", Pattern.MULTILINE);

    public record Template(String id, String version, Map<String, Object> meta, String system, String user) {
        public String name() {
            return id + "." + version;
        }

        public double temperature() {
            return meta.get("temperature") instanceof Number n ? n.doubleValue() : 0;
        }

        public int maxTokens() {
            return meta.get("max_tokens") instanceof Number n ? n.intValue() : 1200;
        }

        public boolean json() {
            return !Boolean.FALSE.equals(meta.get("json"));
        }
    }

    private record Pack(Map<String, String> blocks, Map<String, List<Map<String, Object>>> fewShots) {
    }

    private final Path dir;
    private final Map<String, Template> cache = new ConcurrentHashMap<>();
    private volatile Pack pack;
    private final ObjectMapper mapper = new ObjectMapper();

    public PromptStore(AppProps props) {
        this.dir = Path.of(props.promptsDir());
    }

    public Template load(String name) {
        return cache.computeIfAbsent(name, this::read);
    }

    private Template read(String name) {
        try {
            String text = Files.readString(dir.resolve(name + ".md"), StandardCharsets.UTF_8);
            if (!text.startsWith("---")) {
                throw new IllegalStateException("提示词缺少 YAML 头：" + name);
            }
            String[] parts = text.split("---", 3);
            Map<String, Object> meta = new Yaml().load(parts[1]);
            Matcher m = SECTION.matcher(parts[2]);
            Map<String, String> sections = new HashMap<>();
            String key = null;
            int last = 0;
            while (m.find()) {
                if (key != null) {
                    sections.put(key, parts[2].substring(last, m.start()).strip());
                }
                key = m.group(1);
                last = m.end();
            }
            if (key != null) {
                sections.put(key, parts[2].substring(last).strip());
            }
            if (!name.equals(meta.get("id") + "." + meta.get("version")) || !sections.containsKey("system") || !sections.containsKey("user")) {
                throw new IllegalStateException("提示词格式不对：" + name);
            }
            return new Template(String.valueOf(meta.get("id")), String.valueOf(meta.get("version")), meta,
                    sections.get("system"), sections.get("user"));
        } catch (java.io.IOException e) {
            throw new IllegalStateException("读不到提示词：" + name);
        }
    }

    /** 组装 messages：system → few-shot 多轮 → 真实输入。 */
    public List<Map<String, String>> messages(Template t, Map<String, String> values) {
        Map<String, String> all = new HashMap<>();
        boolean needPack = PH.matcher(t.system()).results().anyMatch(r -> r.group(1).endsWith("_block") || r.group(1).equals("type_enum"))
                || t.meta().get("few_shot") != null;
        Pack p = needPack ? pack() : null;
        if (p != null) {
            all.putAll(p.blocks());
        }
        all.putAll(values);
        List<Map<String, String>> msgs = new ArrayList<>();
        msgs.add(Map.of("role", "system", "content", render(t.system(), all)));
        Object shotKey = t.meta().get("few_shot");
        if (shotKey != null) {
            List<Map<String, Object>> shots = p.fewShots().get(String.valueOf(shotKey));
            if (shots == null) {
                throw new IllegalStateException("提示词 " + t.name() + " 需要领域包 few-shot：" + shotKey);
            }
            for (Map<String, Object> shot : shots) {
                Map<String, String> v = new HashMap<>(p.blocks());
                ((Map<?, ?>) shot.get("vars")).forEach((k, val) -> v.put(String.valueOf(k), String.valueOf(val)));
                msgs.add(Map.of("role", "user", "content", render(t.user(), v)));
                try {
                    msgs.add(Map.of("role", "assistant", "content", mapper.writeValueAsString(shot.get("output"))));
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }
        }
        msgs.add(Map.of("role", "user", "content", render(t.user(), all)));
        return msgs;
    }

    static String render(String text, Map<String, String> values) {
        Matcher m = PH.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String v = values.get(m.group(1));
            if (v == null) {
                throw new IllegalStateException("提示词占位符没有取值：" + m.group(1));
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(v));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private Pack pack() {
        Pack p = pack;
        if (p != null) {
            return p;
        }
        Path root = dir.resolveSibling("domain_packs").resolve("it");
        try {
            Yaml yaml = new Yaml();
            Map<String, Object> meta = yaml.load(Files.readString(root.resolve("pack.yaml"), StandardCharsets.UTF_8));
            Map<String, Map<String, Object>> cats = yaml.load(Files.readString(root.resolve(String.valueOf(meta.get("job_categories"))), StandardCharsets.UTF_8));
            Map<String, Object> types = yaml.load(Files.readString(root.resolve(String.valueOf(meta.get("skill_types"))), StandardCharsets.UTF_8));
            Map<String, String> blocks = new LinkedHashMap<>();
            List<String> lines = new ArrayList<>();
            cats.forEach((code, v) -> lines.add("- " + code + "：" + v.get("name") + "。" + v.get("definition")));
            blocks.put("category_block", String.join("\n", lines));
            List<String> tl = new ArrayList<>();
            types.forEach((k, v) -> tl.add("- " + k + "：" + v));
            blocks.put("type_block", String.join("\n", tl));
            blocks.put("type_enum", String.join(" | ", types.keySet()));
            Map<String, List<Map<String, Object>>> few = new HashMap<>();
            Object fs = meta.get("few_shot");
            if (fs instanceof Map<?, ?> fm) {
                for (Map.Entry<?, ?> e : fm.entrySet()) {
                    List<Map<String, Object>> shots = new ArrayList<>();
                    for (String line : Files.readAllLines(root.resolve(String.valueOf(e.getValue())), StandardCharsets.UTF_8)) {
                        if (!line.isBlank()) {
                            shots.add(mapper.readValue(line, Map.class));
                        }
                    }
                    few.put(String.valueOf(e.getKey()), shots);
                }
            }
            p = new Pack(blocks, few);
            pack = p;
            return p;
        } catch (Exception e) {
            throw new IllegalStateException("读不到领域包 " + root + "：" + e.getMessage());
        }
    }
}

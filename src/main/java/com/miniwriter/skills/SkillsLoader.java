package com.miniwriter.skills;

import com.miniwriter.config.AppProps;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

@Component
public class SkillsLoader {

    private static final Logger log = LoggerFactory.getLogger(SkillsLoader.class);

    private final Path skillsRoot;
    private final Map<String, SkillMeta> metas = new LinkedHashMap<>();

    public SkillsLoader(AppProps props) {
        this.skillsRoot = Path.of(props.skillsDir()).toAbsolutePath().normalize();
    }

    @PostConstruct
    public void scan() {
        metas.clear();
        if (!Files.isDirectory(skillsRoot)) {
            log.warn("skills 目录不存在: {}", skillsRoot);
            return;
        }
        try (Stream<Path> dirs = Files.list(skillsRoot)) {
            dirs.filter(Files::isDirectory).sorted().forEach(dir -> {
                Path md = dir.resolve("SKILL.md");
                if (!Files.isRegularFile(md)) return;
                try {
                    Map<String, String> fm = parseFrontmatter(Files.readString(md));
                    String name = fm.getOrDefault("name", dir.getFileName().toString());
                    String desc = fm.getOrDefault("description", "");
                    metas.put(name, new SkillMeta(name, desc));
                } catch (IOException e) {
                    log.warn("读取 skill 失败: {}", md, e);
                }
            });
        } catch (IOException e) {
            log.warn("扫描 skills 失败", e);
        }
        log.info("已加载 {} 个 skill: {}", metas.size(), metas.keySet());
    }

    public List<SkillMeta> metas() {
        return new ArrayList<>(metas.values());
    }

    public String metadataPrompt() {
        StringBuilder sb = new StringBuilder("可用技能（任务匹配触发场景时，先用 load_skill 加载正文再动手）：\n");
        for (SkillMeta m : metas.values()) {
            sb.append("- ").append(m.name()).append(": ").append(m.description()).append('\n');
        }
        return sb.toString();
    }

    /** 第二层：正文。返回 null 表示 skill 不存在。 */
    public String loadBody(String name) throws IOException {
        Path dir = resolveSkillDir(name);
        if (dir == null) return null;
        String raw = Files.readString(dir.resolve("SKILL.md"));
        String body = stripFrontmatter(raw);
        if (body.length() > 10000) {
            log.warn("skill {} 正文超过建议长度({} chars)，建议精简主干、细节移入 resources", name, body.length());
        }
        return body;
    }

    /** 第三层：资源。返回 null 表示不存在。 */
    public String loadResource(String skill, String resource) throws IOException {
        Path dir = resolveSkillDir(skill);
        if (dir == null) return null;
        Path p = dir.resolve(resource).normalize();
        if (!p.startsWith(dir) || !Files.isRegularFile(p)) return null;
        return Files.readString(p);
    }

    public String availableNames() {
        return String.join(", ", metas.keySet());
    }

    private Path resolveSkillDir(String name) throws IOException {
        SkillMeta meta = metas.get(name);
        if (meta == null) return null;
        Path dir = skillsRoot.resolve(name).normalize();
        if (!dir.startsWith(skillsRoot)) return null;
        Path real = dir.toRealPath();
        if (!real.startsWith(skillsRoot.toRealPath())) return null;
        return real;
    }

    static Map<String, String> parseFrontmatter(String raw) {
        Map<String, String> fm = new LinkedHashMap<>();
        if (!raw.startsWith("---")) return fm;
        int end = raw.indexOf("\n---", 3);
        if (end < 0) return fm;
        String block = raw.substring(raw.indexOf('\n') + 1, end);
        for (String line : block.split("\n")) {
            int colon = line.indexOf(':');
            if (colon > 0) {
                fm.put(line.substring(0, colon).trim(), line.substring(colon + 1).trim());
            }
        }
        return fm;
    }

    static String stripFrontmatter(String raw) {
        if (!raw.startsWith("---")) return raw;
        int end = raw.indexOf("\n---", 3);
        if (end < 0) return raw;
        int bodyStart = raw.indexOf('\n', end + 1);
        return bodyStart < 0 ? "" : raw.substring(bodyStart + 1).strip();
    }
}
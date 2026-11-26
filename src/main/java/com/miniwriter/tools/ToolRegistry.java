package com.miniwriter.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.miniwriter.agent.PhaseGate;
import com.miniwriter.config.AppProps;
import com.miniwriter.llm.ToolCall;
import com.miniwriter.memory.MemoryService;
import com.miniwriter.skills.SkillsLoader;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

@Component
public class ToolRegistry {

    private final ObjectMapper mapper = new ObjectMapper();
    private final Path workspaceRoot;
    private final SkillsLoader skills;
    private final MemoryService memory;
    private final PhaseGate phaseGate;
    private final List<ObjectNode> schemas;
    private final Map<String, Integer> callSignatures = new HashMap<>();

    public ToolRegistry(AppProps props, SkillsLoader skills, MemoryService memory, PhaseGate phaseGate) {
        this.workspaceRoot = Path.of(props.workspace()).toAbsolutePath().normalize();
        this.skills = skills;
        this.memory = memory;
        this.phaseGate = phaseGate;
        this.schemas = buildSchemas();
        try {
            Files.createDirectories(workspaceRoot);
        } catch (IOException e) {
            throw new IllegalStateException("无法创建工作区: " + workspaceRoot, e);
        }
    }

    public Path workspaceRoot() {
        return workspaceRoot;
    }

    public List<ObjectNode> schemas() {
        return schemas;
    }

    public void resetRepeatDetection() {
        callSignatures.clear();
    }

    /** 同工具+同参数第 2 次出现返回 true。 */
    public boolean isRepeat(ToolCall tc) {
        String sig = tc.name() + ":" + tc.argumentsJson();
        int n = callSignatures.merge(sig, 1, Integer::sum);
        return n >= 2;
    }

    public ToolResult execute(ToolCall tc) {
        try {
            JsonNode args = mapper.readTree(tc.argumentsJson() == null || tc.argumentsJson().isBlank()
                    ? "{}" : tc.argumentsJson());
            return switch (tc.name()) {
                case "read_file" -> readFile(str(args, "path"));
                case "write_file" -> writeFile(str(args, "path"), str(args, "content"));
                case "load_skill" -> loadSkill(str(args, "name"));
                case "read_skill_resource" -> readSkillResource(str(args, "skill"), str(args, "resource"));
                case "update_memory" -> updateMemory(str(args, "entry"), args.path("mode").asText("append"));
                case "set_phase" -> setPhase(str(args, "phase"));
                default -> ToolResult.fail("未知工具 " + tc.name() + "。可用工具：read_file, write_file, load_skill, read_skill_resource, update_memory, set_phase");
            };
        } catch (MissingArg e) {
            return ToolResult.fail("缺少参数 " + e.getMessage() + "，请补全后重试。");
        } catch (Exception e) {
            return ToolResult.fail("工具执行出错：" + e.getMessage() + "。请检查参数后重试，或换一种方式推进任务。");
        }
    }

    // ---------- 工具实现 ----------

    private ToolResult readFile(String rel) throws IOException {
        Path p = safeWorkspacePath(rel);
        if (p == null) return ToolResult.fail("路径越界：只能读取工作区内文件，路径应为相对路径（如 outline.md）。");
        if (!Files.isRegularFile(p)) {
            return ToolResult.fail("文件 " + rel + " 不存在。当前工作区文件：" + listNames() + "。如需新建请用 write_file。");
        }
        String content = Files.readString(p);
        String head = rel + "（" + content.length() + " 字符）内容如下：\n";
        if (content.length() > 8000) {
            return ToolResult.ok(head + content.substring(0, 8000) + "\n…[已截断，共 " + content.length() + " 字符]");
        }
        return ToolResult.ok(head + content);
    }

    private ToolResult writeFile(String rel, String content) throws IOException {
        Path p = safeWorkspacePath(rel);
        if (p == null) return ToolResult.fail("路径越界：只能写工作区内文件，路径应为相对路径（如 draft.md）。");
        Files.createDirectories(p.getParent());
        Files.writeString(p, content);
        return ToolResult.ok("已写入 " + rel + "，共 " + content.length() + " 字。");
    }

    private ToolResult loadSkill(String name) throws IOException {
        String body = skills.loadBody(name);
        if (body == null) {
            return ToolResult.fail("没有名为 " + name + " 的 skill。可用：" + skills.availableNames());
        }
        return ToolResult.ok("skill「" + name + "」正文如下：\n" + body);
    }

    private ToolResult readSkillResource(String skill, String resource) throws IOException {
        String content = skills.loadResource(skill, resource);
        if (content == null) {
            return ToolResult.fail("资源 " + skill + "/" + resource + " 不存在。请先 load_skill 查看正文中引用的资源路径。");
        }
        return ToolResult.ok("资源 " + skill + "/" + resource + " 内容如下：\n" + content);
    }

    private ToolResult updateMemory(String entry, String mode) throws IOException {
        if ("replace_all".equals(mode)) {
            memory.replaceAll(entry);
            return ToolResult.ok("长期记忆已全量更新。");
        }
        memory.append(entry);
        return ToolResult.ok("已记入长期记忆：" + entry);
    }

    private ToolResult setPhase(String phaseName) {
        PhaseGate.Phase target;
        try {
            target = PhaseGate.Phase.valueOf(phaseName);
        } catch (IllegalArgumentException e) {
            return ToolResult.fail("无效阶段 " + phaseName + "。可选：REQUIREMENT, OUTLINE, DRAFT, FINAL");
        }
        String err = phaseGate.advance(target);
        if (err != null) return ToolResult.fail(err);
        return ToolResult.ok("阶段已推进到 " + target + "。");
    }

    // ---------- 路径安全 ----------

    public Path safeWorkspacePath(String rel) {
        if (rel == null || rel.isBlank()) return null;
        Path p = workspaceRoot.resolve(rel).normalize();
        return p.startsWith(workspaceRoot) ? p : null;
    }

    public String listNames() {
        try (Stream<Path> s = Files.list(workspaceRoot)) {
            List<String> names = new ArrayList<>(s.filter(Files::isRegularFile)
                    .map(p -> p.getFileName().toString()).sorted().toList());
            return names.isEmpty() ? "（空）" : String.join(", ", names);
        } catch (IOException e) {
            return "（无法列出）";
        }
    }

    private static String str(JsonNode args, String field) {
        JsonNode n = args.get(field);
        if (n == null || n.isNull() || n.asText().isBlank()) throw new MissingArg(field);
        return n.asText();
    }

    private static class MissingArg extends RuntimeException {
        MissingArg(String field) {
            super(field);
        }
    }

    // ---------- 工具 schema（description 是写给模型看的工作简报） ----------

    private List<ObjectNode> buildSchemas() {
        List<ObjectNode> list = new ArrayList<>();
        list.add(schema("read_file",
                "读取工作区中的一个文件并返回全文。当你需要查看已有大纲、稿件或用户提供的资料时使用。不要凭记忆复述文件内容，先读再引用。文件不存在时会返回现有文件清单。",
                Map.of("path", prop("string", "相对工作区路径，如 outline.md")), List.of("path")));
        list.add(schema("write_file",
                "把内容写入工作区文件（覆盖写入）。用于产出大纲、初稿、终稿等交付物。修改已有稿件时先 read_file 再整体写回。不要把稿件全文贴在聊天回复里，写入文件即可。",
                Map.of("path", prop("string", "相对工作区路径，如 draft.md"),
                        "content", prop("string", "完整文件内容（Markdown）")), List.of("path", "content")));
        list.add(schema("load_skill",
                "加载一个写作规范 skill 的正文。当任务匹配系统提示词中某个 skill 的触发场景时，先加载它再开始写作。只加载与当前任务相关的那一个，不要全部加载。",
                Map.of("name", prop("string", "skill 名称，见系统提示词中的可用技能清单")), List.of("name")));
        list.add(schema("read_skill_resource",
                "读取 skill 正文中引用的资源文件（模板、缺陷清单）。仅当已加载的 SKILL.md 正文提到该资源时使用，交稿前按缺陷清单自查。",
                Map.of("skill", prop("string", "skill 名称"),
                        "resource", prop("string", "资源相对路径，如 resources/defect-checklist.md")),
                List.of("skill", "resource")));
        list.add(schema("update_memory",
                "把用户的长期偏好写入记忆文件，跨会话生效。当用户表达稳定的风格偏好（喜欢/讨厌的写法、读者群、署名习惯）时使用。一次性的任务要求不要记。",
                Map.of("entry", prop("string", "一条简洁的偏好陈述；mode=replace_all 时为全量记忆内容"),
                        "mode", prop("string", "append（默认，追加一条）或 replace_all（全量重写）")),
                List.of("entry")));
        list.add(schema("set_phase",
                "申报任务进入下一阶段。完成需求理解进入 OUTLINE；大纲写入文件后进入 DRAFT；稿件完成并按缺陷清单自查后进入 FINAL。只能前进或停留，不能回退跳步。",
                Map.of("phase", prop("string", "REQUIREMENT / OUTLINE / DRAFT / FINAL")), List.of("phase")));
        return list;
    }

    private ObjectNode schema(String name, String description, Map<String, ObjectNode> props, List<String> required) {
        ObjectNode fn = mapper.createObjectNode();
        fn.put("name", name);
        fn.put("description", description);
        ObjectNode params = fn.putObject("parameters");
        params.put("type", "object");
        ObjectNode pn = params.putObject("properties");
        props.forEach(pn::set);
        ArrayNode req = params.putArray("required");
        required.forEach(req::add);
        ObjectNode tool = mapper.createObjectNode();
        tool.put("type", "function");
        tool.set("function", fn);
        return tool;
    }

    private ObjectNode prop(String type, String desc) {
        ObjectNode n = mapper.createObjectNode();
        n.put("type", type);
        n.put("description", desc);
        return n;
    }
}
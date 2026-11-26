package com.miniwriter.web;

import com.miniwriter.agent.AgentLoop;
import com.miniwriter.agent.ContextManager;
import com.miniwriter.agent.PhaseGate;
import com.miniwriter.skills.SkillMeta;
import com.miniwriter.skills.SkillsLoader;
import com.miniwriter.tools.ToolRegistry;
import com.miniwriter.trace.TraceLogger;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

@RestController
@RequestMapping("/api")
public class FileController {

    private static final Set<String> HIDDEN = Set.of("session.jsonl", "trace.jsonl");

    private final ToolRegistry tools;
    private final SkillsLoader skills;
    private final TraceLogger trace;
    private final PhaseGate phaseGate;
    private final ContextManager ctx;
    private final AgentLoop agentLoop;
    private final ChatController chat;

    public FileController(ToolRegistry tools, SkillsLoader skills, TraceLogger trace,
                          PhaseGate phaseGate, ContextManager ctx, AgentLoop agentLoop, ChatController chat) {
        this.tools = tools;
        this.skills = skills;
        this.trace = trace;
        this.phaseGate = phaseGate;
        this.ctx = ctx;
        this.agentLoop = agentLoop;
        this.chat = chat;
    }

    @GetMapping("/files")
    public List<Map<String, Object>> files() throws IOException {
        Path root = tools.workspaceRoot();
        if (!Files.isDirectory(root)) return List.of();
        try (Stream<Path> s = Files.list(root)) {
            return s.filter(Files::isRegularFile)
                    .filter(p -> !HIDDEN.contains(p.getFileName().toString()))
                    .sorted(Comparator.comparing((Path p) -> p.getFileName().toString()))
                    .map(p -> {
                        try {
                            return Map.<String, Object>of(
                                    "name", p.getFileName().toString(),
                                    "size", Files.size(p),
                                    "mtime", Files.getLastModifiedTime(p).toMillis());
                        } catch (IOException e) {
                            return Map.<String, Object>of("name", p.getFileName().toString(), "size", 0, "mtime", 0);
                        }
                    }).toList();
        }
    }

    @GetMapping("/files/{name}")
    public ResponseEntity<String> fileContent(@PathVariable String name) throws IOException {
        Path p = tools.safeWorkspacePath(name);
        if (p == null || !Files.isRegularFile(p)) {
            return ResponseEntity.status(404).body("文件不存在或路径越界");
        }
        return ResponseEntity.ok().contentType(MediaType.TEXT_PLAIN).body(Files.readString(p));
    }

    @GetMapping("/files/{name}/download")
    public ResponseEntity<byte[]> download(@PathVariable String name) throws IOException {
        Path p = tools.safeWorkspacePath(name);
        if (p == null || !Files.isRegularFile(p)) {
            return ResponseEntity.status(404).build();
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + p.getFileName() + "\"")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(Files.readAllBytes(p));
    }

    @GetMapping("/skills")
    public List<SkillMeta> skillList() {
        return skills.metas();
    }

    @GetMapping("/trace")
    public Object traceRecent(@RequestParam(defaultValue = "100") int limit) {
        return trace.recent(Math.min(limit, 500));
    }

    @GetMapping("/state")
    public Map<String, Object> state() {
        return Map.of(
                "phase", phaseGate.current().name(),
                "estimatedTokens", ctx.estimateTokens(),
                "busy", chat.isBusy());
    }

    @PostMapping("/reset")
    public Object reset() {
        if (chat.isBusy()) {
            return ResponseEntity.status(409).body(Map.of("error", "任务进行中，无法开始新任务"));
        }
        agentLoop.reset();
        return Map.of("ok", true);
    }
}
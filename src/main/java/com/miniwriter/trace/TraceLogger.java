package com.miniwriter.trace;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.miniwriter.config.AppProps;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

@Component
public class TraceLogger {

    private static final Logger log = LoggerFactory.getLogger(TraceLogger.class);
    private static final int BUFFER_SIZE = 500;

    private final ObjectMapper mapper = new ObjectMapper();
    private final Path traceFile;
    private final Deque<ObjectNode> buffer = new ArrayDeque<>();

    public TraceLogger(AppProps props) {
        this.traceFile = Path.of(props.workspace()).toAbsolutePath().normalize().resolve("trace.jsonl");
    }

    public synchronized void log(int round, String tool, Object args, boolean ok, String result, long ms) {
        ObjectNode n = mapper.createObjectNode();
        n.put("ts", LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME));
        n.put("round", round);
        n.put("tool", tool);
        n.set("args", mapper.valueToTree(args));
        n.put("ok", ok);
        n.put("result", result.length() > 300 ? result.substring(0, 300) + "…" : result);
        n.put("ms", ms);
        buffer.addLast(n);
        if (buffer.size() > BUFFER_SIZE) buffer.removeFirst();
        try {
            Files.createDirectories(traceFile.getParent());
            Files.writeString(traceFile, mapper.writeValueAsString(n) + "\n",
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            log.warn("轨迹落盘失败", e);
        }
    }

    public synchronized List<ObjectNode> recent(int limit) {
        List<ObjectNode> all = new ArrayList<>(buffer);
        int from = Math.max(0, all.size() - limit);
        return all.subList(from, all.size());
    }
}
package com.miniwriter.memory;

import com.miniwriter.config.AppProps;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;

@Component
public class MemoryService {

    private final Path memoryFile;

    public MemoryService(AppProps props) {
        this.memoryFile = Path.of(props.workspace()).toAbsolutePath().normalize().resolve("memory.md");
    }

    public synchronized String read() {
        try {
            return Files.isRegularFile(memoryFile) ? Files.readString(memoryFile) : "";
        } catch (IOException e) {
            return "";
        }
    }

    public synchronized void append(String entry) throws IOException {
        Files.createDirectories(memoryFile.getParent());
        if (!Files.exists(memoryFile)) {
            Files.writeString(memoryFile, "# 长期记忆\n\n");
        }
        Files.writeString(memoryFile, "- [" + LocalDate.now() + "] " + entry.strip() + "\n",
                StandardOpenOption.APPEND);
    }

    public synchronized void replaceAll(String content) throws IOException {
        Files.createDirectories(memoryFile.getParent());
        Files.writeString(memoryFile, "# 长期记忆\n\n" + content.strip() + "\n");
    }
}
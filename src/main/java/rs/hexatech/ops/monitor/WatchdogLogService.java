package rs.hexatech.ops.monitor;

import jakarta.enterprise.context.ApplicationScoped;
import rs.hexatech.ops.config.OpsConfig;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

@ApplicationScoped
public class WatchdogLogService {

    private final OpsConfig opsConfig;

    public WatchdogLogService(OpsConfig opsConfig) {
        this.opsConfig = opsConfig;
    }

    public WatchdogLogView readTail(int lines) {
        int limit = Math.min(Math.max(lines, 20), 500);
        String configured = opsConfig.watchdogLogPath();
        Path path = Path.of(configured);
        if (!Files.isRegularFile(path)) {
            return new WatchdogLogView(
                    configured,
                    false,
                    "Log file not found: " + configured
                            + " (mount host /var/log/hexatech-watchdog.log into the ops container)",
                    List.of()
            );
        }
        try {
            List<String> tail = tailFile(path, limit);
            return new WatchdogLogView(configured, true, null, tail);
        } catch (IOException e) {
            return new WatchdogLogView(configured, false, e.getClass().getSimpleName() + ": " + e.getMessage(), List.of());
        }
    }

    private static List<String> tailFile(Path path, int limit) throws IOException {
        ArrayDeque<String> deque = new ArrayDeque<>(limit);
        try (var reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (deque.size() == limit) {
                    deque.removeFirst();
                }
                deque.addLast(line);
            }
        }
        return new ArrayList<>(deque);
    }

    public record WatchdogLogView(
            String path,
            boolean ok,
            String error,
            List<String> lines
    ) {
        public String text() {
            if (lines == null || lines.isEmpty()) {
                return "";
            }
            return String.join("\n", lines);
        }

        public int size() {
            return lines == null ? 0 : lines.size();
        }
    }
}

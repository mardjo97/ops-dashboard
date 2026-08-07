package rs.hexatech.ops.actions;

import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import rs.hexatech.ops.config.OpsConfig;
import rs.hexatech.ops.registry.ManagedService;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

@ApplicationScoped
public class DockerActionService {

    private final OpsConfig opsConfig;

    public DockerActionService(OpsConfig opsConfig) {
        this.opsConfig = opsConfig;
    }

    public ActionResult start(ManagedService service) {
        return compose(service, List.of("up", "-d"));
    }

    public ActionResult stop(ManagedService service) {
        return compose(service, List.of("stop"));
    }

    public ActionResult restart(ManagedService service) {
        return compose(service, List.of("restart"));
    }

    public ActionResult deploy(ManagedService service) {
        ensurePathAllowed(service.deployPath);
        Path dir = Path.of(service.deployPath);
        StringBuilder log = new StringBuilder();

        if (!Files.isDirectory(dir)) {
            if (service.gitUrl == null || service.gitUrl.isBlank()) {
                return ActionResult.fail("Deploy path missing and no gitUrl configured: " + dir);
            }
            Path parent = dir.getParent();
            ActionResult clone = run(
                    parent != null ? parent : Path.of(opsConfig.deployRoot()),
                    List.of(opsConfig.gitBin(), "clone", service.gitUrl, dir.getFileName().toString()),
                    300
            );
            log.append(clone.output()).append('\n');
            if (!clone.ok()) {
                return ActionResult.fail("git clone failed:\n" + log);
            }
        } else {
            ActionResult pull = run(dir, List.of(opsConfig.gitBin(), "pull", "--autostash"), 180);
            log.append(pull.output()).append('\n');
            if (!pull.ok()) {
                return ActionResult.fail("git pull failed:\n" + log);
            }
        }

        ActionResult up = compose(service, List.of("up", "-d", "--build"));
        log.append(up.output());
        if (!up.ok()) {
            return ActionResult.fail("compose up failed:\n" + log);
        }
        return ActionResult.ok("Deploy finished for " + service.id + "\n" + trim(log.toString()));
    }

    public ActionResult cloneOnly(ManagedService service) {
        ensurePathAllowed(service.deployPath);
        Path dir = Path.of(service.deployPath);
        if (Files.isDirectory(dir)) {
            return ActionResult.ok("Path already exists: " + dir);
        }
        if (service.gitUrl == null || service.gitUrl.isBlank()) {
            return ActionResult.fail("gitUrl is required to clone");
        }
        Path parent = dir.getParent() != null ? dir.getParent() : Path.of(opsConfig.deployRoot());
        try {
            Files.createDirectories(parent);
        } catch (Exception e) {
            return ActionResult.fail("Cannot create parent dir: " + e.getMessage());
        }
        return run(
                parent,
                List.of(opsConfig.gitBin(), "clone", service.gitUrl, dir.getFileName().toString()),
                300
        );
    }

    private ActionResult compose(ManagedService service, List<String> subcommand) {
        ensurePathAllowed(service.deployPath);
        Path dir = Path.of(service.deployPath);
        if (!Files.isDirectory(dir)) {
            return ActionResult.fail("Deploy path does not exist: " + dir + " (use Deploy to clone first)");
        }
        String file = service.composeFile == null || service.composeFile.isBlank()
                ? "docker-compose.yml"
                : service.composeFile;
        String project = service.composeProject == null || service.composeProject.isBlank()
                ? service.id
                : service.composeProject;

        List<String> cmd = new ArrayList<>();
        cmd.add(opsConfig.dockerBin());
        cmd.add("compose");
        cmd.add("-p");
        cmd.add(project);
        cmd.add("-f");
        cmd.add(file);
        cmd.addAll(subcommand);
        return run(dir, cmd, 600);
    }

    private ActionResult run(Path workDir, List<String> command, int timeoutSeconds) {
        Log.infof("Running in %s: %s", workDir, String.join(" ", command));
        try {
            ProcessBuilder pb = new ProcessBuilder(command);
            pb.directory(workDir.toFile());
            pb.redirectErrorStream(true);
            Process process = pb.start();
            StringBuilder output = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append('\n');
                    if (output.length() > 50_000) {
                        output.append("…(truncated)…\n");
                        break;
                    }
                }
            }
            boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                return ActionResult.fail("Timeout after " + timeoutSeconds + "s\n" + output);
            }
            int code = process.exitValue();
            String text = trim(output.toString());
            if (code == 0) {
                return ActionResult.ok(text.isBlank() ? "OK" : text);
            }
            return ActionResult.fail("Exit " + code + "\n" + text);
        } catch (Exception e) {
            Log.error("Command failed", e);
            return ActionResult.fail(e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    private void ensurePathAllowed(String deployPath) {
        if (deployPath == null || deployPath.isBlank()) {
            throw new IllegalArgumentException("deployPath is required");
        }
        Path root = Path.of(opsConfig.deployRoot()).toAbsolutePath().normalize();
        Path target = Path.of(deployPath).toAbsolutePath().normalize();
        if (!target.startsWith(root)) {
            throw new IllegalArgumentException("deployPath must be under " + root + " (got " + target + ")");
        }
    }

    private static String trim(String s) {
        if (s == null) {
            return "";
        }
        String t = s.trim();
        return t.length() > 4000 ? t.substring(t.length() - 4000) : t;
    }

    public record ActionResult(boolean ok, String output) {
        public static ActionResult ok(String output) {
            return new ActionResult(true, output);
        }

        public static ActionResult fail(String output) {
            return new ActionResult(false, output);
        }
    }
}

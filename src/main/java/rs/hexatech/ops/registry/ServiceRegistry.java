package rs.hexatech.ops.registry;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import io.quarkus.logging.Log;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import rs.hexatech.ops.config.OpsConfig;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

@ApplicationScoped
public class ServiceRegistry {

    private final OpsConfig opsConfig;
    private final ObjectMapper objectMapper;
    private final CopyOnWriteArrayList<ManagedService> services = new CopyOnWriteArrayList<>();

    public ServiceRegistry(OpsConfig opsConfig, ObjectMapper objectMapper) {
        this.opsConfig = opsConfig;
        this.objectMapper = objectMapper.copy().enable(SerializationFeature.INDENT_OUTPUT);
    }

    void onStart(@Observes StartupEvent event) {
        loadOrSeed();
    }

    public List<ManagedService> list() {
        return List.copyOf(services);
    }

    public Optional<ManagedService> find(String id) {
        return services.stream().filter(s -> s.id.equals(id)).findFirst();
    }

    public synchronized ManagedService add(ManagedService service) {
        if (service.id == null || service.id.isBlank()) {
            throw new IllegalArgumentException("id is required");
        }
        String id = service.id.trim().toLowerCase().replaceAll("[^a-z0-9-_]", "-");
        if (find(id).isPresent()) {
            throw new IllegalArgumentException("Service already exists: " + id);
        }
        service.id = id;
        if (service.name == null || service.name.isBlank()) {
            service.name = id;
        }
        if (service.composeFile == null || service.composeFile.isBlank()) {
            service.composeFile = "docker-compose.yml";
        }
        if (service.composeProject == null || service.composeProject.isBlank()) {
            service.composeProject = id;
        }
        if (service.deployPath == null || service.deployPath.isBlank()) {
            service.deployPath = opsConfig.deployRoot() + "/" + id;
        }
        services.add(service);
        persist();
        return service;
    }

    public synchronized void update(ManagedService service) {
        for (int i = 0; i < services.size(); i++) {
            if (services.get(i).id.equals(service.id)) {
                services.set(i, service);
                persist();
                return;
            }
        }
        throw new IllegalArgumentException("Service not found: " + service.id);
    }

    public synchronized void remove(String id) {
        services.removeIf(s -> s.id.equals(id));
        persist();
    }

    private void loadOrSeed() {
        Path file = registryFile();
        try {
            Files.createDirectories(file.getParent());
            if (Files.exists(file)) {
                RegistryFile parsed = objectMapper.readValue(file.toFile(), RegistryFile.class);
                services.clear();
                if (parsed.services != null) {
                    services.addAll(parsed.services);
                }
                boolean changed = rewriteLegacyOptPaths();
                changed = applyAdminKeysFromEnv() || changed;
                if (changed) {
                    persist();
                }
                Log.infof("Loaded %d services from %s", services.size(), file);
            } else {
                services.clear();
                services.addAll(defaultServices());
                applyAdminKeysFromEnv();
                persist();
                Log.infof("Seeded default services to %s", file);
            }
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load services registry: " + file, e);
        }
    }

    private void persist() {
        Path file = registryFile();
        try {
            Files.createDirectories(file.getParent());
            objectMapper.writeValue(file.toFile(), new RegistryFile(new ArrayList<>(services)));
        } catch (IOException e) {
            throw new IllegalStateException("Failed to save services registry: " + file, e);
        }
    }

    private Path registryFile() {
        return Path.of(opsConfig.dataDir()).toAbsolutePath().normalize().resolve("services.json");
    }

    /** Host /opt is bind-mounted at deployRoot (/host/opt); rewrite old absolute /opt paths. */
    private boolean rewriteLegacyOptPaths() {
        String root = opsConfig.deployRoot();
        boolean changed = false;
        for (ManagedService s : services) {
            if (s.deployPath != null && s.deployPath.startsWith("/opt/") && !s.deployPath.startsWith(root)) {
                s.deployPath = root + s.deployPath.substring("/opt".length());
                changed = true;
            }
        }
        return changed;
    }

    /** Apply *_ADMIN_KEY env values onto matching services when set. */
    private boolean applyAdminKeysFromEnv() {
        boolean changed = false;
        changed = applyAdminKey("farma", opsConfig.farmaAdminKey()) || changed;
        changed = applyAdminKey("pcelinjak", opsConfig.pcelinjakAdminKey()) || changed;
        changed = applyAdminKey("cvmaker", opsConfig.cvmakerAdminKey()) || changed;
        changed = applyAdminKey("notification", opsConfig.notificationAdminKey()) || changed;
        changed = applyAdminKey("teren", opsConfig.terenAdminKey()) || changed;
        return changed;
    }

    private boolean applyAdminKey(String serviceId, Optional<String> keyOpt) {
        String key = keyOpt == null ? null : keyOpt.filter(k -> !k.isBlank()).orElse(null);
        if (key == null) {
            return false;
        }
        for (ManagedService s : services) {
            if (serviceId.equals(s.id) && !key.equals(s.adminKey)) {
                s.adminKey = key;
                return true;
            }
        }
        return false;
    }

    private List<ManagedService> defaultServices() {
        String root = opsConfig.deployRoot();
        return List.of(
                new ManagedService(
                        "farma",
                        "Farma",
                        "http://host.docker.internal:8081/q/health",
                        "http://host.docker.internal:8081/admin/stats",
                        root + "/farma",
                        "farma",
                        "https://github.com/mardjo97/farma.git"
                ),
                new ManagedService(
                        "pcelinjak",
                        "Pčelinjak",
                        "http://host.docker.internal:8082/q/health",
                        "http://host.docker.internal:8082/admin/stats",
                        root + "/pcelinjak",
                        "pcelinjak",
                        "https://github.com/mardjo97/pcelinjak.git"
                ),
                new ManagedService(
                        "notification",
                        "Notification Service",
                        "http://host.docker.internal:8087/q/health",
                        "http://host.docker.internal:8087/admin/stats",
                        root + "/notification-service",
                        "notification-service",
                        "https://github.com/mardjo97/notification-service.git"
                ),
                new ManagedService(
                        "cvmaker",
                        "CV Maker",
                        "http://host.docker.internal:8086/q/health",
                        "http://host.docker.internal:8086/admin/stats",
                        root + "/cvmaker",
                        "cvmaker",
                        "https://github.com/mardjo97/cvmaker.git"
                ),
                new ManagedService(
                        "teren",
                        "Teren",
                        "http://host.docker.internal:8091/q/health",
                        "http://host.docker.internal:8091/admin/stats",
                        root + "/teren",
                        "teren",
                        "https://github.com/mardjo97/teren.git"
                )
        );
    }

    public static class RegistryFile {
        public List<ManagedService> services;

        public RegistryFile() {
        }

        public RegistryFile(List<ManagedService> services) {
            this.services = services;
        }
    }
}

package rs.hexatech.ops.monitor;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import rs.hexatech.ops.registry.ManagedService;
import rs.hexatech.ops.registry.ServiceRegistry;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@ApplicationScoped
public class ServiceMonitor {

    private final ServiceRegistry serviceRegistry;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .build();

    public ServiceMonitor(ServiceRegistry serviceRegistry, ObjectMapper objectMapper) {
        this.serviceRegistry = serviceRegistry;
        this.objectMapper = objectMapper;
    }

    public List<ServiceStatus> collect() {
        List<ServiceStatus> result = new ArrayList<>();
        for (ManagedService service : serviceRegistry.list()) {
            result.add(probe(service));
        }
        return result;
    }

    private ServiceStatus probe(ManagedService service) {
        long start = System.currentTimeMillis();
        boolean up = false;
        String healthDetail = "unreachable";
        Long latency = null;

        if (service.healthUrl != null && !service.healthUrl.isBlank()) {
            try {
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create(service.healthUrl))
                        .timeout(Duration.ofSeconds(5))
                        .GET()
                        .build();
                HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                latency = System.currentTimeMillis() - start;
                up = response.statusCode() >= 200 && response.statusCode() < 300;
                healthDetail = summarizeHealth(response.body(), response.statusCode());
            } catch (Exception e) {
                latency = System.currentTimeMillis() - start;
                healthDetail = e.getClass().getSimpleName() + ": " + safeMsg(e);
            }
        } else {
            healthDetail = "healthUrl not set";
        }

        Map<String, Object> stats = Map.of();
        String statsError = null;
        if (service.statsUrl != null && !service.statsUrl.isBlank()) {
            try {
                HttpRequest.Builder builder = HttpRequest.newBuilder()
                        .uri(URI.create(service.statsUrl))
                        .timeout(Duration.ofSeconds(5))
                        .GET();
                if (service.adminKey != null && !service.adminKey.isBlank()) {
                    builder.header("X-Admin-Key", service.adminKey);
                }
                HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() >= 200 && response.statusCode() < 300) {
                    stats = objectMapper.readValue(response.body(), new TypeReference<LinkedHashMap<String, Object>>() {
                    });
                } else if (response.statusCode() == 404) {
                    statsError = "stats endpoint not implemented yet";
                } else {
                    statsError = "HTTP " + response.statusCode();
                }
            } catch (Exception e) {
                statsError = e.getClass().getSimpleName() + ": " + safeMsg(e);
            }
        } else {
            statsError = "stats URL not configured";
        }

        return new ServiceStatus(
                service.id,
                service.name,
                up,
                healthDetail,
                latency,
                stats,
                statsError,
                service.deployPath,
                service.gitUrl
        );
    }

    public List<ServiceFeedback> collectFeedback() {
        List<ServiceFeedback> result = new ArrayList<>();
        for (ManagedService service : serviceRegistry.list()) {
            result.add(fetchFeedback(service));
        }
        return result;
    }

    public List<ServiceRecent> collectRecent() {
        List<ServiceRecent> result = new ArrayList<>();
        for (ManagedService service : serviceRegistry.list()) {
            result.add(fetchRecent(service));
        }
        return result;
    }

    private ServiceRecent fetchRecent(ManagedService service) {
        String url = siblingAdminUrl(service.statsUrl, "/admin/recent");
        if (url == null) {
            return new ServiceRecent(service.id, service.name, false, "stats URL not configured", null, List.of());
        }
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(8))
                    .GET();
            if (service.adminKey != null && !service.adminKey.isBlank()) {
                builder.header("X-Admin-Key", service.adminKey);
            }
            HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 404) {
                return new ServiceRecent(
                        service.id,
                        service.name,
                        false,
                        "no GET /admin/recent yet",
                        null,
                        List.of()
                );
            }
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                return new ServiceRecent(
                        service.id,
                        service.name,
                        false,
                        "HTTP " + response.statusCode(),
                        null,
                        List.of()
                );
            }
            return parseRecent(service.id, service.name, response.body());
        } catch (Exception e) {
            return new ServiceRecent(
                    service.id,
                    service.name,
                    false,
                    e.getClass().getSimpleName() + ": " + safeMsg(e),
                    null,
                    List.of()
            );
        }
    }

    @SuppressWarnings("unchecked")
    private ServiceRecent parseRecent(String id, String name, String body) {
        try {
            Object parsed = objectMapper.readValue(body, Object.class);
            if (!(parsed instanceof Map<?, ?> map)) {
                return new ServiceRecent(id, name, false, "unexpected recent payload", null, List.of());
            }
            Map<String, Object> root = (Map<String, Object>) map;
            String generatedAt = str(root.get("generatedAt"));
            List<RecentGroup> groups = new ArrayList<>();
            for (Map.Entry<String, Object> entry : root.entrySet()) {
                if ("generatedAt".equals(entry.getKey())) {
                    continue;
                }
                if (!(entry.getValue() instanceof List<?> list)) {
                    continue;
                }
                List<RecentItem> items = new ArrayList<>();
                for (Object rowObj : list) {
                    if (!(rowObj instanceof Map<?, ?> rowMap)) {
                        continue;
                    }
                    Map<String, Object> row = (Map<String, Object>) rowMap;
                    items.add(new RecentItem(
                            row.get("id"),
                            firstStr(row, "createdAt", "dateCreated"),
                            firstStr(row, "label", "title", "name", "email"),
                            firstStr(row, "detail", "extra")
                    ));
                }
                groups.add(new RecentGroup(entry.getKey(), prettyLabel(entry.getKey()), items));
            }
            return new ServiceRecent(id, name, true, null, generatedAt, groups);
        } catch (Exception e) {
            return new ServiceRecent(id, name, false, e.getClass().getSimpleName() + ": " + safeMsg(e), null, List.of());
        }
    }

    private static String prettyLabel(String key) {
        if (key == null || key.isBlank()) {
            return "Items";
        }
        return Character.toUpperCase(key.charAt(0)) + key.substring(1);
    }

    static String siblingAdminUrl(String statsUrl, String adminPath) {
        if (statsUrl == null || statsUrl.isBlank()) {
            return null;
        }
        String trimmed = statsUrl.trim();
        if (trimmed.endsWith("/admin/stats")) {
            return trimmed.substring(0, trimmed.length() - "/admin/stats".length()) + adminPath;
        }
        if (trimmed.endsWith("/admin/stats/")) {
            return trimmed.substring(0, trimmed.length() - "/admin/stats/".length()) + adminPath;
        }
        return null;
    }

    private ServiceFeedback fetchFeedback(ManagedService service) {
        String url = feedbackUrl(service.statsUrl);
        if (url == null) {
            return new ServiceFeedback(service.id, service.name, false, "stats URL not configured", List.of());
        }
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(8))
                    .GET();
            if (service.adminKey != null && !service.adminKey.isBlank()) {
                builder.header("X-Admin-Key", service.adminKey);
            }
            HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 404) {
                return new ServiceFeedback(
                        service.id,
                        service.name,
                        false,
                        "no GET /admin/feedback yet",
                        List.of()
                );
            }
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                return new ServiceFeedback(
                        service.id,
                        service.name,
                        false,
                        "HTTP " + response.statusCode(),
                        List.of()
                );
            }
            return new ServiceFeedback(service.id, service.name, true, null, parseItems(response.body()));
        } catch (Exception e) {
            return new ServiceFeedback(
                    service.id,
                    service.name,
                    false,
                    e.getClass().getSimpleName() + ": " + safeMsg(e),
                    List.of()
            );
        }
    }

    static String feedbackUrl(String statsUrl) {
        return siblingAdminUrl(statsUrl, "/admin/feedback");
    }

    @SuppressWarnings("unchecked")
    private List<FeedbackItem> parseItems(String body) {
        try {
            Object parsed = objectMapper.readValue(body, Object.class);
            List<Map<String, Object>> raw;
            if (parsed instanceof List<?> list) {
                raw = (List<Map<String, Object>>) list;
            } else if (parsed instanceof Map<?, ?> map) {
                Object items = map.get("items");
                if (!(items instanceof List<?>)) {
                    return List.of();
                }
                raw = (List<Map<String, Object>>) items;
            } else {
                return List.of();
            }
            List<FeedbackItem> out = new ArrayList<>();
            for (Map<String, Object> row : raw) {
                if (row == null) {
                    continue;
                }
                String extra = joinExtra(str(row.get("appVersion")), str(row.get("locale")));
                out.add(new FeedbackItem(
                        row.get("id"),
                        firstStr(row, "createdAt", "dateCreated"),
                        firstStr(row, "email"),
                        firstStr(row, "type", "tip"),
                        firstStr(row, "title", "naslov"),
                        firstStr(row, "message", "opis"),
                        extra
                ));
            }
            return out;
        } catch (Exception e) {
            return List.of();
        }
    }

    private static String firstStr(Map<String, Object> row, String... keys) {
        for (String key : keys) {
            String value = str(row.get(key));
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private static String str(Object value) {
        if (value == null) {
            return null;
        }
        String s = String.valueOf(value).trim();
        return s.isEmpty() || "null".equals(s) ? null : s;
    }

    private static String joinExtra(String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (part == null || part.isBlank()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(" · ");
            }
            sb.append(part);
        }
        return sb.isEmpty() ? null : sb.toString();
    }

    private String summarizeHealth(String body, int status) {
        if (body == null || body.isBlank()) {
            return "HTTP " + status;
        }
        try {
            Map<String, Object> json = objectMapper.readValue(body, new TypeReference<>() {
            });
            Object statusField = json.get("status");
            if (statusField != null) {
                return String.valueOf(statusField);
            }
        } catch (Exception ignored) {
        }
        return "HTTP " + status;
    }

    private static String safeMsg(Exception e) {
        String msg = e.getMessage();
        if (msg == null || msg.isBlank()) {
            return "error";
        }
        return msg.length() > 120 ? msg.substring(0, 120) + "…" : msg;
    }
}

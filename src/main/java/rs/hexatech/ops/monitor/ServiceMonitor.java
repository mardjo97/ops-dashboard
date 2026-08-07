package rs.hexatech.ops.monitor;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import rs.hexatech.ops.config.OpsConfig;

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

    private final OpsConfig opsConfig;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .build();

    public ServiceMonitor(OpsConfig opsConfig, ObjectMapper objectMapper) {
        this.opsConfig = opsConfig;
        this.objectMapper = objectMapper;
    }

    public List<ServiceStatus> collect() {
        List<ServiceStatus> result = new ArrayList<>();
        for (OpsConfig.ServiceConfig service : opsConfig.services()) {
            result.add(probe(service));
        }
        return result;
    }

    private ServiceStatus probe(OpsConfig.ServiceConfig service) {
        long start = System.currentTimeMillis();
        boolean up = false;
        String healthDetail = "unreachable";
        Long latency = null;

        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(service.healthUrl()))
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

        Map<String, Object> stats = Map.of();
        String statsError = null;
        if (service.statsUrl().isPresent() && !service.statsUrl().get().isBlank()) {
            try {
                HttpRequest.Builder builder = HttpRequest.newBuilder()
                        .uri(URI.create(service.statsUrl().get()))
                        .timeout(Duration.ofSeconds(5))
                        .GET();
                service.adminKey().filter(k -> !k.isBlank())
                        .ifPresent(key -> builder.header("X-Admin-Key", key));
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
                service.id(),
                service.name(),
                up,
                healthDetail,
                latency,
                stats,
                statsError
        );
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
            // not JSON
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

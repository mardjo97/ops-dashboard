package rs.hexatech.ops.auth;

import jakarta.enterprise.context.ApplicationScoped;
import rs.hexatech.ops.config.OpsConfig;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@ApplicationScoped
public class SessionStore {

    public static final String COOKIE_NAME = "OPS_SESSION";

    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    private final OpsConfig opsConfig;

    public SessionStore(OpsConfig opsConfig) {
        this.opsConfig = opsConfig;
    }

    public boolean authenticate(String username, String password) {
        String expectedUser = opsConfig.admin().username();
        String expectedPass = opsConfig.admin().password();
        return constantTimeEquals(expectedUser, username) && constantTimeEquals(expectedPass, password);
    }

    public String createSession(String username) {
        purgeExpired();
        String id = UUID.randomUUID().toString();
        Instant expires = Instant.now().plusSeconds(opsConfig.admin().sessionTtlHours() * 3600L);
        sessions.put(id, new Session(username, expires));
        return id;
    }

    public Optional<Session> getValid(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return Optional.empty();
        }
        Session session = sessions.get(sessionId);
        if (session == null) {
            return Optional.empty();
        }
        if (session.expiresAt().isBefore(Instant.now())) {
            sessions.remove(sessionId);
            return Optional.empty();
        }
        return Optional.of(session);
    }

    public void invalidate(String sessionId) {
        if (sessionId != null) {
            sessions.remove(sessionId);
        }
    }

    private void purgeExpired() {
        Instant now = Instant.now();
        sessions.entrySet().removeIf(e -> e.getValue().expiresAt().isBefore(now));
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        byte[] x = a.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] y = b.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if (x.length != y.length) {
            // still compare to reduce timing leak on length
            int result = x.length ^ y.length;
            int len = Math.min(x.length, y.length);
            for (int i = 0; i < len; i++) {
                result |= x[i] ^ y[i];
            }
            return false;
        }
        int result = 0;
        for (int i = 0; i < x.length; i++) {
            result |= x[i] ^ y[i];
        }
        return result == 0;
    }

    public record Session(String username, Instant expiresAt) {
    }
}

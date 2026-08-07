package rs.hexatech.ops.config;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;
import io.smallrye.config.WithName;

import java.util.List;
import java.util.Optional;

@ConfigMapping(prefix = "ops")
public interface OpsConfig {

    Admin admin();

    List<ServiceConfig> services();

    interface Admin {
        String username();

        String password();

        @WithName("session-ttl-hours")
        @WithDefault("12")
        int sessionTtlHours();
    }

    interface ServiceConfig {
        String id();

        String name();

        @WithName("health-url")
        String healthUrl();

        @WithName("stats-url")
        Optional<String> statsUrl();

        @WithName("admin-key")
        Optional<String> adminKey();
    }
}

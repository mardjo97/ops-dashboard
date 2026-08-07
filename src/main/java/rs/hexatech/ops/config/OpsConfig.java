package rs.hexatech.ops.config;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;
import io.smallrye.config.WithName;

@ConfigMapping(prefix = "ops")
public interface OpsConfig {

    Admin admin();

    @WithName("data-dir")
    @WithDefault("./data")
    String dataDir();

    @WithName("deploy-root")
    @WithDefault("/host/opt")
    String deployRoot();

    @WithName("docker-bin")
    @WithDefault("docker")
    String dockerBin();

    @WithName("git-bin")
    @WithDefault("git")
    String gitBin();

    interface Admin {
        String username();

        String password();

        @WithName("session-ttl-hours")
        @WithDefault("12")
        int sessionTtlHours();
    }
}

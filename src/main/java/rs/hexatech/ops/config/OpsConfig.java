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

    @WithName("farma-admin-key")
    @WithDefault("")
    String farmaAdminKey();

    @WithName("pcelinjak-admin-key")
    @WithDefault("")
    String pcelinjakAdminKey();

    @WithName("cvmaker-admin-key")
    @WithDefault("")
    String cvmakerAdminKey();

    @WithName("notification-admin-key")
    @WithDefault("")
    String notificationAdminKey();

    interface Admin {
        String username();

        String password();

        @WithName("session-ttl-hours")
        @WithDefault("12")
        int sessionTtlHours();
    }
}

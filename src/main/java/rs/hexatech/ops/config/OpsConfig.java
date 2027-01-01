package rs.hexatech.ops.config;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;
import io.smallrye.config.WithName;

import java.util.Optional;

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

    /** Host watchdog log inside the container (compose should mount the host file here). */
    @WithName("watchdog-log-path")
    @WithDefault("/host/var/log/hexatech-watchdog.log")
    String watchdogLogPath();

    /** Optional: empty/unset is fine (SmallRye rejects "" for plain String). */
    @WithName("farma-admin-key")
    Optional<String> farmaAdminKey();

    @WithName("pcelinjak-admin-key")
    Optional<String> pcelinjakAdminKey();

    @WithName("cvmaker-admin-key")
    Optional<String> cvmakerAdminKey();

    @WithName("notification-admin-key")
    Optional<String> notificationAdminKey();

    @WithName("teren-admin-key")
    Optional<String> terenAdminKey();

    interface Admin {
        String username();

        String password();

        @WithName("session-ttl-hours")
        @WithDefault("12")
        int sessionTtlHours();
    }
}

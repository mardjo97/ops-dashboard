package rs.hexatech.ops.registry;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public class ManagedService {

    public String id;
    public String name;
    public String healthUrl;
    public String statsUrl;
    public String adminKey;
    public String deployPath;
    public String composeProject;
    public String composeFile = "docker-compose.yml";
    public String gitUrl;

    public ManagedService() {
    }

    public ManagedService(
            String id,
            String name,
            String healthUrl,
            String statsUrl,
            String deployPath,
            String composeProject,
            String gitUrl
    ) {
        this.id = id;
        this.name = name;
        this.healthUrl = healthUrl;
        this.statsUrl = statsUrl;
        this.deployPath = deployPath;
        this.composeProject = composeProject;
        this.gitUrl = gitUrl;
        this.composeFile = "docker-compose.yml";
        this.adminKey = "";
    }
}

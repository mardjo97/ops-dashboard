package rs.hexatech.ops.monitor;

import java.util.List;
import java.util.Map;

public record ServiceStatus(
        String id,
        String name,
        boolean up,
        String healthDetail,
        Long latencyMs,
        Map<String, Object> stats,
        String statsError,
        String deployPath,
        String gitUrl
) {
    public List<PlatformChart> platformCharts() {
        return PlatformCharts.from(stats);
    }
}

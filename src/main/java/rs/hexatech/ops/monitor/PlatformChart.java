package rs.hexatech.ops.monitor;

import java.util.List;

public record PlatformChart(
        String title,
        long total,
        String mostUsed,
        List<PlatformSlice> slices
) {
}

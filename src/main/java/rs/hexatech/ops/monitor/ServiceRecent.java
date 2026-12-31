package rs.hexatech.ops.monitor;

import java.util.List;

public record ServiceRecent(
        String id,
        String name,
        boolean up,
        String error,
        String generatedAt,
        List<RecentGroup> groups
) {
    public int size() {
        if (groups == null) {
            return 0;
        }
        return groups.stream().mapToInt(RecentGroup::size).sum();
    }
}

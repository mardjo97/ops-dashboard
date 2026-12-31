package rs.hexatech.ops.monitor;

import java.util.List;

public record RecentGroup(
        String key,
        String label,
        List<RecentItem> items
) {
    public int size() {
        return items == null ? 0 : items.size();
    }
}

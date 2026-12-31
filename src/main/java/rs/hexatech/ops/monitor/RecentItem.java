package rs.hexatech.ops.monitor;

public record RecentItem(
        Object id,
        String createdAt,
        String label,
        String detail
) {
}

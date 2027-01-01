package rs.hexatech.ops.monitor;

public record PlatformSlice(
        String label,
        long value,
        int percent,
        String color,
        String path
) {
}

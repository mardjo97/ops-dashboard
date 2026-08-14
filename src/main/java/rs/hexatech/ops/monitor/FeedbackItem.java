package rs.hexatech.ops.monitor;

public record FeedbackItem(
        Object id,
        String createdAt,
        String email,
        String type,
        String title,
        String message,
        String extra
) {
}

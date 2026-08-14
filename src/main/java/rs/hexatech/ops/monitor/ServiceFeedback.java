package rs.hexatech.ops.monitor;

import java.util.List;

public record ServiceFeedback(
        String id,
        String name,
        boolean up,
        String error,
        List<FeedbackItem> items
) {
    public int size() {
        return items == null ? 0 : items.size();
    }
}

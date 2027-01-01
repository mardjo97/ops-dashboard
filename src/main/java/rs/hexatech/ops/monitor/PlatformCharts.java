package rs.hexatech.ops.monitor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class PlatformCharts {

    private static final String[] SUFFIXES = {"Web", "Android", "Ios", "Unknown"};
    private static final String[] LABELS = {"Web", "Android", "iOS", "Unknown"};
    private static final String[] COLORS = {"#3d8bfd", "#2f9e6b", "#c084fc", "#9aa8b5"};
    private static final Map<String, String> TITLES = Map.of(
            "usersLoggedIn", "Logins",
            "usersCreated", "Users created",
            "cvsCreated", "CVs created",
            "cvsUpdated", "CV updates",
            "cvsExported", "CV exports"
    );

    private PlatformCharts() {
    }

    public static List<PlatformChart> from(Map<String, Object> stats) {
        if (stats == null || stats.isEmpty()) {
            return List.of();
        }
        Map<String, long[]> grouped = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : stats.entrySet()) {
            String key = entry.getKey();
            int suffixIndex = suffixIndex(key);
            if (suffixIndex < 0) {
                continue;
            }
            String prefix = key.substring(0, key.length() - SUFFIXES[suffixIndex].length());
            if (prefix.isBlank()) {
                continue;
            }
            grouped.computeIfAbsent(prefix, ignored -> new long[SUFFIXES.length])[suffixIndex] = asLong(entry.getValue());
        }
        if (grouped.isEmpty()) {
            return List.of();
        }

        List<String> prefixes = new ArrayList<>(grouped.keySet());
        prefixes.sort((left, right) -> {
            if (left.equals("usersLoggedIn")) {
                return -1;
            }
            if (right.equals("usersLoggedIn")) {
                return 1;
            }
            return left.compareTo(right);
        });

        List<PlatformChart> charts = new ArrayList<>();
        for (String prefix : prefixes) {
            charts.add(toChart(prefix, grouped.get(prefix)));
        }
        return charts;
    }

    private static PlatformChart toChart(String prefix, long[] values) {
        long total = 0;
        for (long value : values) {
            total += Math.max(value, 0);
        }
        List<PlatformSlice> slices = new ArrayList<>();
        List<String> leaders = new ArrayList<>();
        long mostValue = -1;
        double start = -Math.PI / 2;
        for (int i = 0; i < values.length; i++) {
            long value = Math.max(values[i], 0);
            int percent = total == 0 ? 0 : (int) Math.round(value * 100.0 / total);
            String path = "";
            if (total > 0 && value > 0) {
                double sweep = (value / (double) total) * Math.PI * 2;
                path = slicePath(21, 21, 18, start, start + sweep, value == total);
                start += sweep;
            }
            slices.add(new PlatformSlice(LABELS[i], value, percent, COLORS[i], path));
            if (value > mostValue) {
                mostValue = value;
                leaders.clear();
                leaders.add(LABELS[i]);
            } else if (value == mostValue && value > 0) {
                leaders.add(LABELS[i]);
            }
        }
        String mostUsed = total == 0 || leaders.isEmpty() ? "n/a" : String.join(" / ", leaders);
        return new PlatformChart(TITLES.getOrDefault(prefix, humanize(prefix)), total, mostUsed, slices);
    }

    private static String slicePath(double cx, double cy, double radius, double start, double end, boolean full) {
        if (full) {
            return "M " + cx + " " + (cy - radius)
                    + " A " + radius + " " + radius + " 0 1 1 " + cx + " " + (cy + radius)
                    + " A " + radius + " " + radius + " 0 1 1 " + cx + " " + (cy - radius)
                    + " Z";
        }
        double x1 = cx + radius * Math.cos(start);
        double y1 = cy + radius * Math.sin(start);
        double x2 = cx + radius * Math.cos(end);
        double y2 = cy + radius * Math.sin(end);
        int large = (end - start) > Math.PI ? 1 : 0;
        return String.format(Locale.US,
                "M %.3f %.3f L %.3f %.3f A %.3f %.3f 0 %d 1 %.3f %.3f Z",
                cx, cy, x1, y1, radius, radius, large, x2, y2);
    }

    private static int suffixIndex(String key) {
        for (int i = 0; i < SUFFIXES.length; i++) {
            if (key.endsWith(SUFFIXES[i]) && key.length() > SUFFIXES[i].length()) {
                return i;
            }
        }
        return -1;
    }

    private static long asLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value == null) {
            return 0;
        }
        try {
            return Long.parseLong(value.toString());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String humanize(String prefix) {
        String spaced = prefix.replaceAll("([a-z])([A-Z])", "$1 $2");
        return spaced.substring(0, 1).toUpperCase(Locale.ROOT) + spaced.substring(1);
    }
}

package shogun.task;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

final class ProgressTooltip {
    private static final String DEFAULT_TOOL_TIP = "Shogun";
    private final Map<Object, String> entries = new LinkedHashMap<>();

    void update(Object id, String label) {
        entries.put(Objects.requireNonNull(id), Objects.requireNonNull(label));
    }

    void remove(Object id) {
        entries.remove(id);
    }

    String getToolTip() {
        if (entries.isEmpty()) {
            return DEFAULT_TOOL_TIP;
        }
        return DEFAULT_TOOL_TIP + "\n" + String.join("\n", entries.values());
    }
}
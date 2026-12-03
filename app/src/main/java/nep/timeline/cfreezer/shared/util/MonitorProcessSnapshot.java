package nep.timeline.cfreezer.shared.util;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Compact cross-process cache for monitor rows: package:user:uid:processes:frozen:rssKb:verifiedMethod. */
public final class MonitorProcessSnapshot {
    public static final String SETTINGS_KEY = "cfreezer_monitor_process_snapshot";

    private MonitorProcessSnapshot() {
    }

    public static String encode(List<String> rows) {
        if (rows == null || rows.isEmpty()) {
            return "";
        }
        return String.join("\n", rows);
    }

    public static List<String> decode(String encoded) {
        if (encoded == null || encoded.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> result = new ArrayList<>();
        for (String row : encoded.split("\\n")) {
            if (row != null && !row.isEmpty()) {
                result.add(row);
            }
        }
        return result;
    }
}

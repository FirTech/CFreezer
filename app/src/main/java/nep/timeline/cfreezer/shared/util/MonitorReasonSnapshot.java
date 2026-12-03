package nep.timeline.cfreezer.shared.util;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Compact cross-process snapshot of active, event-driven exemption reasons. */
public final class MonitorReasonSnapshot {
    public static final String SETTINGS_KEY = "cfreezer_monitor_dynamic_reasons";
    private static final Set<String> KNOWN_REASONS = Set.of(
            "VISIBLE", "LOCATION", "AUDIO", "CAMERA", "RECORDING", "VPN", "INPUT", "WINDOW", "FORE_GROUND",
            "BROADCASTING", "NETWORK", "TASK", "WAITING_PUSH", "LAUNCH_GUARD", "FREEZE_VERIFY_FAILED"
    );
    /**
     * Reasons whose lifetime can be shorter than the snapshot's write rate limit, listed beside the
     * vocabulary above so the two cannot drift apart. An executing broadcast receiver is the clearest
     * one: it runs for the instant it is dispatched, and its exemption deliberately leaves the next
     * freeze attempt on schedule, so the code is usually gone within one freeze interval. A push wait
     * ends the moment the notification lands, which can be well under the write interval too. A
     * waiting VISIBLE or a foreground service lasts far longer, so holding those back to the rate
     * limit costs only a late tag, while holding back a transient reason would usually publish it
     * after it had gone.
     */
    private static final Set<String> TRANSIENT_REASONS = Set.of("BROADCASTING", "WAITING_PUSH", "TASK");

    private MonitorReasonSnapshot() {
    }

    public static String key(String packageName, int userId) {
        return packageName + "#" + userId;
    }

    public static String encode(Map<String, String> reasons) {
        if (reasons == null || reasons.isEmpty()) {
            return "";
        }
        StringBuilder output = new StringBuilder();
        for (Map.Entry<String, String> entry : reasons.entrySet()) {
            if (!isValid(entry.getKey(), entry.getValue())) {
                continue;
            }
            if (output.length() > 0) {
                output.append(';');
            }
            output.append(entry.getKey()).append('=').append(entry.getValue());
        }
        return output.toString();
    }

    public static Map<String, String> decode(String encoded) {
        if (encoded == null || encoded.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> reasons = new LinkedHashMap<>();
        for (String item : encoded.split(";")) {
            int separator = item.indexOf('=');
            if (separator <= 0 || separator == item.length() - 1) {
                continue;
            }
            String key = item.substring(0, separator);
            String reason = item.substring(separator + 1);
            if (isValid(key, reason)) {
                reasons.put(key, reason);
            }
        }
        return reasons;
    }

    private static boolean isValid(String key, String reason) {
        return key != null
                && !key.isEmpty()
                && key.indexOf(';') < 0
                && key.indexOf('=') < 0
                && key.contains("#")
                && KNOWN_REASONS.contains(reason);
    }

    /**
     * Whether a reason can appear and disappear faster than the snapshot is written. A null or unknown
     * reason is not transient: nothing is known about its lifetime, and the callers only use this to
     * decide whether a write may bypass the rate limit.
     */
    public static boolean isTransientReason(String reason) {
        return reason != null && TRANSIENT_REASONS.contains(reason);
    }

    /**
     * Whether an encoded snapshot involves a reason that {@link #isTransientReason} accepts. Callers
     * use this to decide whether the snapshot must be published before the write rate limit elapses.
     * Entries that {@link #decode} would drop are ignored, so a malformed entry cannot force a write
     * that carries no information.
     */
    public static boolean containsTransientReason(String encoded) {
        for (Map.Entry<String, String> entry : decode(encoded).entrySet()) {
            if (isTransientReason(entry.getValue())) {
                return true;
            }
        }
        return false;
    }
}

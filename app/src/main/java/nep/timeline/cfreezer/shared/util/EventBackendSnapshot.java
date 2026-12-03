package nep.timeline.cfreezer.shared.util;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** Compact boot-time availability cache for optional kernel/Binder event backends. */
public final class EventBackendSnapshot {
    public static final String SETTINGS_KEY = "freezer_event_backend_snapshot";
    private static final String MILLET_PREFIX = "millet.";

    public enum Channel { NETWORK, BINDER, SIGNAL, MONITOR }

    public enum Status { UNKNOWN, MISSING, DETECTED, FAILED, WAITING, RECEIVED }

    private EventBackendSnapshot() {
    }

    public static String encode(Map<Integer, Boolean> availability) {
        if (availability == null || availability.isEmpty()) {
            return "";
        }
        StringBuilder result = new StringBuilder();
        for (Map.Entry<Integer, Boolean> entry : availability.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                continue;
            }
            if (result.length() > 0) {
                result.append(';');
            }
            result.append(entry.getKey()).append('=').append(entry.getValue() ? '1' : '0');
        }
        return result.toString();
    }

    public static Map<Integer, Boolean> decode(String encoded) {
        if (encoded == null || encoded.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<Integer, Boolean> result = new LinkedHashMap<>();
        for (String part : encoded.split(";")) {
            String[] keyValue = part.split("=", 2);
            if (keyValue.length != 2) {
                continue;
            }
            try {
                result.put(Integer.parseInt(keyValue[0]), "1".equals(keyValue[1]));
            } catch (NumberFormatException ignored) {
            }
        }
        return result;
    }

    public static String appendMillet(String encoded, Map<Channel, Status> channels) {
        StringBuilder result = new StringBuilder(encoded);
        for (Map.Entry<Channel, Status> entry : channels.entrySet()) {
            if (result.length() > 0) result.append(';');
            result.append(MILLET_PREFIX).append(entry.getKey()).append('=').append(entry.getValue());
        }
        return result.toString();
    }

    public static Map<Channel, Status> decodeMillet(String encoded) {
        Map<Channel, Status> result = new EnumMap<>(Channel.class);
        if (encoded == null) return result;
        for (String part : encoded.split(";")) {
            if (!part.startsWith(MILLET_PREFIX)) continue;
            int separator = part.indexOf('=');
            if (separator < 0) continue;
            try {
                result.put(Channel.valueOf(part.substring(MILLET_PREFIX.length(), separator)),
                        Status.valueOf(part.substring(separator + 1)));
            } catch (IllegalArgumentException ignored) {
                // Snapshots may come from another app/core version.
            }
        }
        return result;
    }
}

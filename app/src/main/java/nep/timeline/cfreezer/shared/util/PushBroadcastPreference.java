package nep.timeline.cfreezer.shared.util;

import java.util.Map;
import java.util.Set;

/** The global setting supplies a default and each app/user key can override it. */
public final class PushBroadcastPreference {
    private PushBroadcastPreference() {}

    public static boolean enabled(boolean globalDefault, boolean legacyIgnored,
                                  Set<String> legacyAllowed, Map<String, Boolean> overrides, String key) {
        Boolean override = overrides == null ? null : overrides.get(key);
        if (override != null) return override;
        return globalDefault || (!legacyIgnored && legacyAllowed != null && legacyAllowed.contains(key));
    }

    public static void set(Map<String, Boolean> overrides, Set<String> legacyAllowed, String key,
                           boolean globalDefault, boolean enabled) {
        legacyAllowed.remove(key);
        if (enabled == globalDefault) overrides.remove(key);
        else overrides.put(key, enabled);
    }
}

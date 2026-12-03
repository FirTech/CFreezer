package nep.timeline.cfreezer.shared.util;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Accumulates Doze time from observed state transitions.
 *
 * <p>Time is attributed to the state that was in effect during the interval since the previous
 * observation, not to the state at the new observation. That distinction matters on a device that
 * suspends: the sampler does not run while the CPU is parked, so a tick that arrives an hour later
 * must credit that hour to the state the device was in when it parked -- crediting it to the new
 * state would make a doze session start an hour late and lose the whole interval.
 *
 * <p>Kinds are kept apart on purpose:
 * <ul>
 *   <li>{@link Kind#NATURAL_DEEP} -- the platform entered deep idle with the screen off. This is the
 *       only kind the product calls "打盹".</li>
 *   <li>{@link Kind#FORCED_DEEP} -- deep idle held by the module's {@code force-idle}, including with
 *       the screen on. Apps are suspended, but the user is often holding the phone, so counting it as
 *       "打盹" made the number grow while the phone was in use.</li>
 *   <li>{@link Kind#LIGHT} -- light idle. Previously invisible.</li>
 * </ul>
 *
 * <p>Per-application time is accumulated only for {@link Kind#NATURAL_DEEP} and only for applications
 * that were already frozen when the interval began. Several applications can be frozen at the same
 * time, so the per-application values may sum to more than the total -- they answer "how long was this
 * application frozen while the device dozed", which is a per-application measure, not a partition of
 * the total.
 */
public final class DozeIntervalAccumulator {
    /** What the device is doing right now, from the point of view of Doze. */
    public enum Kind {
        NONE,
        NATURAL_DEEP,
        FORCED_DEEP,
        LIGHT
    }

    /**
     * Sanity bound for one interval. A suspended device can leave a long gap between two ticks, and
     * that gap is real doze time; this bound only rejects a nonsensical clock jump.
     */
    public static final long MAX_INTERVAL_MS = 24L * 60L * 60L * 1000L;

    private long lastTickMs = -1L;
    private Kind kind = Kind.NONE;
    private long naturalDeepMs;
    private long forcedDeepMs;
    private long lightMs;
    private long naturalEntries;
    private long forcedEntries;
    private long lastEventMs = -1L;
    private String lastEvent = "";
    private final Map<String, Long> frozenSince = new LinkedHashMap<>();
    private final Map<String, Long> perAppMs = new LinkedHashMap<>();

    /**
     * Feeds one observation.
     *
     * @param nowMs      monotonic time of this observation
     * @param nextKind   the state observed now
     * @param frozenKeys applications frozen now; only relevant while the device is naturally dozing
     */
    public synchronized void update(long nowMs, Kind nextKind, java.util.Collection<String> frozenKeys) {
        if (nextKind == null) {
            nextKind = Kind.NONE;
        }
        if (lastTickMs >= 0L && nowMs > lastTickMs) {
            long delta = nowMs - lastTickMs;
            if (delta <= MAX_INTERVAL_MS) {
                switch (kind) {
                    case NATURAL_DEEP -> naturalDeepMs += delta;
                    case FORCED_DEEP -> forcedDeepMs += delta;
                    case LIGHT -> lightMs += delta;
                    default -> {
                    }
                }
                if (kind == Kind.NATURAL_DEEP) {
                    // Attribution uses the frozen set as it was during the interval -- i.e. before
                    // this tick's set is applied -- so an application that froze halfway through is
                    // not credited with the whole interval.
                    for (String key : frozenSince.keySet()) {
                        perAppMs.merge(key, delta, Long::sum);
                    }
                }
            }
        }

        if (nextKind != kind) {
            if (nextKind == Kind.NATURAL_DEEP) {
                naturalEntries++;
            } else if (nextKind == Kind.FORCED_DEEP) {
                forcedEntries++;
            }
            lastEventMs = nowMs;
            lastEvent = describe(kind, nextKind);
        }

        Set<String> current = frozenKeys == null ? Collections.emptySet() : new HashSet<>(frozenKeys);
        frozenSince.keySet().retainAll(current);
        for (String key : current) {
            if (key != null && !key.isEmpty()) {
                frozenSince.putIfAbsent(key, nowMs);
            }
        }
        lastTickMs = nowMs;
        kind = nextKind;
    }

    private static String describe(Kind from, Kind to) {
        if (to == Kind.NATURAL_DEEP) return "进入自然打盹";
        if (to == Kind.FORCED_DEEP) return "进入强制保持";
        if (to == Kind.LIGHT) return "进入轻打盹";
        if (from == Kind.NATURAL_DEEP) return "退出自然打盹";
        if (from == Kind.FORCED_DEEP) return "退出强制保持";
        if (from == Kind.LIGHT) return "退出轻打盹";
        return "状态变化";
    }

    public synchronized Kind kind() {
        return kind;
    }

    /** Compact state code for the cross-process snapshot: 0 none, 1 natural, 2 forced, 3 light. */
    public synchronized int stateCode() {
        switch (kind) {
            case NATURAL_DEEP:
                return 1;
            case FORCED_DEEP:
                return 2;
            case LIGHT:
                return 3;
            default:
                return 0;
        }
    }

    public synchronized long naturalDeepMs() {
        return naturalDeepMs;
    }

    public synchronized long forcedDeepMs() {
        return forcedDeepMs;
    }

    public synchronized long lightMs() {
        return lightMs;
    }

    public synchronized long naturalEntries() {
        return naturalEntries;
    }

    public synchronized long forcedEntries() {
        return forcedEntries;
    }

    public synchronized long lastEventMs() {
        return lastEventMs;
    }

    public synchronized String lastEvent() {
        return lastEvent;
    }

    /** Per-application time, longest first. */
    public synchronized List<Map.Entry<String, Long>> rankedApps() {
        List<Map.Entry<String, Long>> rows = new ArrayList<>(perAppMs.entrySet());
        rows.sort((left, right) -> Long.compare(right.getValue(), left.getValue()));
        return rows;
    }

    synchronized void resetForTests() {
        lastTickMs = -1L;
        kind = Kind.NONE;
        naturalDeepMs = 0L;
        forcedDeepMs = 0L;
        lightMs = 0L;
        naturalEntries = 0L;
        forcedEntries = 0L;
        lastEventMs = -1L;
        lastEvent = "";
        frozenSince.clear();
        perAppMs.clear();
    }
}

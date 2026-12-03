package nep.timeline.cfreezer.shared.util;

/**
 * Decides which freeze tag one monitor row carries.
 *
 * <p>Separated from the UI so the rule is testable without an Android runtime. The core's row is
 * {@code package:user:uid:processes:frozen:rssKb:method}; the last field is the method that verified
 * the freeze and may be empty (older snapshots, or a freeze recorded by a path that did not carry a
 * verification result). An empty method must still produce a tag, because the row's frozen count
 * already proves the processes are frozen -- dropping the tag made those applications look unfrozen.
 */
public final class MonitorFrozenTag {
    /** Shown when the row is frozen but the freeze method is unknown. */
    public static final String FROZEN = "FROZEN";
    /** The core reports this when the cgroup says frozen but the platform flag does not. */
    public static final String SYSTEM_NOT_FLAGGED = "SYSTEM_NOT_FLAGGED_BUT_FROZEN";
    /** Effective kernel freeze without a matching CFreezer process claim. */
    public static final String KERNEL = "KERNEL";
    /** Two different methods verified processes of the same application. */
    public static final String MIXED = "MIXED";
    /**
     * Some processes of the application are frozen and some are not.
     *
     * <p>Rendered as its own label rather than the method: "V2冻结" on an application that is
     * playing in a floating window (one background process frozen, the player running) claims a
     * state the user can see is false.
     */
    public static final String PARTIAL = "PARTIAL";

    private MonitorFrozenTag() {
    }

    /**
     * The tag for a row with {@code frozen} of {@code total} processes frozen.
     *
     * <p>A partially frozen application gets its own tag instead of the method label; a row with
     * nothing frozen has no tag at all.
     */
    public static String typeFor(int frozen, int total, String method) {
        if (frozen <= 0 || total <= 0) {
            return null;
        }
        return frozen < total ? PARTIAL : resolve(method);
    }

    /**
     * @param method the core's recorded method, possibly null or empty
     * @return a non-empty tag for a frozen row
     */
    public static String resolve(String method) {
        if (method == null) {
            return FROZEN;
        }
        String trimmed = method.trim();
        return trimmed.isEmpty() ? FROZEN : trimmed;
    }

    /**
     * Builds the visible label. Kept here rather than in the composable so a locale change cannot
     * silently reintroduce a hard-coded string, and so the rule is covered by a JVM test.
     *
     * @param type          the tag from {@link #resolve}
     * @param freezeSuffix  the localised "frozen" word (already including any leading space)
     * @param mixedSuffix   the localised "mixed" word (already including any leading space)
     */
    public static String label(String type, String freezeSuffix, String mixedSuffix) {
        return label(type, freezeSuffix, mixedSuffix, freezeSuffix);
    }

    /**
     * Builds the visible label, with a dedicated word for a partially frozen application.
     *
     * @param partialLabel localised "partially frozen", already complete
     */
    public static String label(String type, String freezeSuffix, String mixedSuffix, String partialLabel) {
        if (type == null || type.isEmpty()) {
            return "";
        }
        if (PARTIAL.equals(type)) {
            return partialLabel;
        }
        if (SYSTEM_NOT_FLAGGED.equals(type)) {
            return "V2" + freezeSuffix;
        }
        if (MIXED.equals(type)) {
            return mixedSuffix + freezeSuffix;
        }
        if (FROZEN.equals(type)) {
            // "V2冻结" would claim a method that was never verified; state only what is known.
            return freezeSuffix.trim();
        }
        return type + freezeSuffix;
    }
}

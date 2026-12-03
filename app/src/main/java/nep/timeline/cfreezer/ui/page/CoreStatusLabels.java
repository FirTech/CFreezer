package nep.timeline.cfreezer.ui.page;

/**
 * Maps the raw status strings the core reports for the tombstone-core card onto renderable kinds.
 *
 * <p>The core reports fixed English tokens ({@code Active}, {@code Available},
 * {@code Ready: /data/misc/CFreezer}), and the data binder uses them as its protocol, so the
 * manager must not translate them on the wire. The card, however, is read in the user's own
 * language, so the tokens are translated here instead, at the point where they become text.
 *
 * <p>Anything unrecognised is kept verbatim: a future core status must show up as itself rather
 * than disappear behind a generic label.
 */
public final class CoreStatusLabels {
    public enum Kind {
        ACTIVE,
        INACTIVE,
        AVAILABLE,
        UNAVAILABLE,
        AUTHORIZED,
        UNAUTHORIZED,
        CONFIG_READY,
        CONFIG_MISSING,
        NONE,
        RAW,
    }

    private static final String CONFIG_READY_PREFIX = "Ready: ";
    private static final String CONFIG_MISSING_PREFIX = "Missing: ";

    private CoreStatusLabels() {
    }

    public static Kind classify(String value) {
        if (value == null) {
            return Kind.RAW;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return Kind.RAW;
        }
        if (trimmed.startsWith(CONFIG_READY_PREFIX)) {
            return Kind.CONFIG_READY;
        }
        if (trimmed.startsWith(CONFIG_MISSING_PREFIX)) {
            return Kind.CONFIG_MISSING;
        }
        return switch (trimmed) {
            case "Active" -> Kind.ACTIVE;
            case "Not active" -> Kind.INACTIVE;
            case "Available" -> Kind.AVAILABLE;
            case "Unavailable" -> Kind.UNAVAILABLE;
            case "Authorized" -> Kind.AUTHORIZED;
            case "Unauthorized" -> Kind.UNAUTHORIZED;
            case "None" -> Kind.NONE;
            default -> Kind.RAW;
        };
    }

    /** The directory a "Ready: …" or "Missing: …" value names, or the value itself. */
    public static String path(String value) {
        if (value == null) {
            return "";
        }
        int separator = value.indexOf(':');
        return separator < 0 ? value.trim() : value.substring(separator + 1).trim();
    }
}

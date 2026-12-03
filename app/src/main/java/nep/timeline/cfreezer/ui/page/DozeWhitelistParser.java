package nep.timeline.cfreezer.ui.page;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import nep.timeline.cfreezer.shared.util.DozeWhitelistRestorePolicy;
import nep.timeline.cfreezer.shared.util.AlarmAppProtection;

/**
 * Extracts the package names from {@code cmd deviceidle whitelist} output.
 *
 * <p>A line is a comma-separated record such as
 * {@code system-excidle,com.android.providers.calendar,10201}: one or more source prefixes, package
 * names and UIDs, several entries possibly sharing one line. Only tokens shaped like a package name
 * survive, so a UID or a prefix can never be rendered — or acted on — as an application.
 *
 * <p>Being unreadable and being empty are different states, and {@link #fromCommand(boolean, List)}
 * keeps them apart: a failed run is unavailable, a successful run with no entries is an empty
 * whitelist.
 */
public final class DozeWhitelistParser {
    private DozeWhitelistParser() {
    }

    /** One reading of the platform whitelist: whether it could be read, and what it names. */
    public static final class Reading {
        public final boolean available;
        public final List<String> packages;
        private final List<String> userPackages;
        private final Set<String> systemPackages;

        private Reading(boolean available, List<String> packages, List<String> userPackages,
                        List<String> systemPackages) {
            this.available = available;
            this.packages = Collections.unmodifiableList(new ArrayList<>(packages));
            this.userPackages = Collections.unmodifiableList(new ArrayList<>(userPackages));
            this.systemPackages = new LinkedHashSet<>(systemPackages);
        }

        /** Removable entries that do not belong to a clock or a network-wake app. */
        public List<String> bulkRemovalTargets(Collection<String> networkReceiveKeys) {
            Set<String> protectedPackages = DozeWhitelistRestorePolicy.packagesFromKeys(networkReceiveKeys);
            List<String> targets = new ArrayList<>(userPackages);
            targets.removeAll(systemPackages);
            targets.removeAll(protectedPackages);
            targets.removeIf(AlarmAppProtection::isProtected);
            return targets;
        }
    }

    /** Wraps one read of the command: {@code success} is the exit status, {@code lines} its output. */
    public static Reading fromCommand(boolean success, List<String> lines) {
        if (!success) {
            return new Reading(false, Collections.emptyList(), Collections.emptyList(), Collections.emptyList());
        }
        return new Reading(true, extract(lines),
                extractPackagesWithSource(lines, "user"::equals),
                extractPackagesWithSource(lines, source -> source.equals("system") || source.startsWith("system-")));
    }

    private static List<String> extractPackagesWithSource(
            List<String> lines, java.util.function.Predicate<String> source) {
        if (lines == null) {
            return Collections.emptyList();
        }
        Set<String> packages = new LinkedHashSet<>();
        for (String line : lines) {
            if (line == null) {
                continue;
            }
            String[] tokens = line.split(",");
            for (int index = 0; index + 2 < tokens.length; index++) {
                if (!source.test(tokens[index].trim())) {
                    continue;
                }
                String packageName = tokens[index + 1].trim();
                if (isValidPackageName(packageName) && tokens[index + 2].trim().matches("[0-9]+")) {
                    packages.add(packageName);
                }
            }
        }
        return new ArrayList<>(packages);
    }

    /** The package names in the output, in first-seen order, without duplicates. */
    public static List<String> extract(List<String> lines) {
        if (lines == null) {
            return Collections.emptyList();
        }
        Set<String> packages = new LinkedHashSet<>();
        for (String line : lines) {
            if (line == null) {
                continue;
            }
            for (String token : line.split(",")) {
                String candidate = token.trim();
                if (isValidPackageName(candidate)) {
                    packages.add(candidate);
                }
            }
        }
        return Collections.unmodifiableList(new ArrayList<>(packages));
    }

    /**
     * Whether a token is a plausible package name: at least two dot-separated segments of ASCII
     * letters, digits and underscores, not starting a segment with a digit.
     *
     * <p>This is the boundary between typed text and a root shell argument, so it is deliberately a
     * whitelist of characters rather than a blacklist: no whitespace, no shell metacharacters and no
     * trailing dot can pass.
     */
    public static boolean isValidPackageName(String candidate) {
        if (candidate == null) {
            return false;
        }
        String name = candidate.trim();
        if (name.isEmpty() || name.length() > 255) {
            return false;
        }
        int segments = 0;
        int index = 0;
        while (index < name.length()) {
            if (!isNameStart(name.charAt(index))) {
                return false;
            }
            index++;
            while (index < name.length() && name.charAt(index) != '.') {
                if (!isNamePart(name.charAt(index))) {
                    return false;
                }
                index++;
            }
            segments++;
            if (index < name.length()) {
                index++;
                if (index == name.length()) {
                    return false;
                }
            }
        }
        return segments >= 2;
    }

    private static boolean isNameStart(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_';
    }

    private static boolean isNamePart(char c) {
        return isNameStart(c) || (c >= '0' && c <= '9');
    }
}

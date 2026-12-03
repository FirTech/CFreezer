package nep.timeline.cfreezer.shared.local;

import java.util.List;

import nep.timeline.cfreezer.hook.utils.FrozenPathPolicy;

/**
 * Asks the device whether a freeze method can work before the settings page offers it.
 *
 * <p>Two cgroup v1 shapes exist in the wild, and both count as support: a per-uid cgroup exposing
 * {@code freezer.state}, and the membership cgroups OPPO/vivo pre-create ({@code /dev/freezer/
 * frozen}, {@code /dev/freezer/thaw}) where freezing means moving a pid in. Checking only the
 * former is what made this device report "不支持" while its V1 interface was right there.
 *
 * <p>The probe goes through the root shell rather than {@link java.io.File#exists()}: SELinux can
 * deny a plain {@code stat} from the manager's domain, which would report "unsupported" on devices
 * that do support the interface.
 */
public final class CFreezerModeProbe {
    /** Printed by the probe command when at least one candidate path exists. */
    static final String AVAILABLE_MARKER = "FREEZER_V1_AVAILABLE";

    private CFreezerModeProbe() {
    }

    public static boolean isV1Available(int uid) {
        try {
            return parseV1Probe(RootCommandExecutor.runQuiet(buildV1ProbeCommand(uid)).getOut());
        } catch (Throwable ignored) {
            return false;
        }
    }

    static String buildV1ProbeCommand(int uid) {
        StringBuilder command = new StringBuilder();
        List<String> candidates = new java.util.ArrayList<>(FrozenPathPolicy.cgroupV1MembershipCandidates());
        candidates.addAll(FrozenPathPolicy.cgroupV1Candidates(uid));
        for (String path : candidates) {
            command.append("if [ -e ")
                    .append(LocalFileBinder.quote(path))
                    .append(" ]; then printf '")
                    .append(AVAILABLE_MARKER)
                    .append("\\n'; fi; ");
        }
        return command.toString();
    }

    static boolean parseV1Probe(List<String> output) {
        if (output == null) {
            return false;
        }
        for (String line : output) {
            if (line != null && line.trim().equals(AVAILABLE_MARKER)) {
                return true;
            }
        }
        return false;
    }
}

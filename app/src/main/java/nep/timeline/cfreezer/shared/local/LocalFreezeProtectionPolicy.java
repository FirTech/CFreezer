package nep.timeline.cfreezer.shared.local;

/**
 * Mirrors the dynamic protection that the system-server core applies in
 * {@code AppRecord.protectedReason} for the UI-local freeze path.
 *
 * <p>Why this exists: the freeze executed through {@code LocalFrozenBinder} writes cgroup state
 * directly and never passes the core's eligibility checks. On 2026-10-12 a coverage-install
 * re-broadcast of {@code BOOT_COMPLETED} made {@code freezeBootTargets} locally freeze ETA
 * (an enabled accessibility service) and the current input method; the core never learned about
 * the freeze, so its launch-recovery hook could not thaw them and the apps hung on their splash
 * screen. This policy is the shared, testable judgement both sides must agree on.
 *
 * <p>Kept as a pure function so it is unit-testable without an Android runtime.
 */
public final class LocalFreezeProtectionPolicy {
    public static final String REASON_INPUT_METHOD = "输入法";
    public static final String REASON_ACCESSIBILITY = "无障碍";

    private LocalFreezeProtectionPolicy() {
    }

    /**
     * @param currentInputMethod         the package is the active input method
     * @param accessibilityServiceEnabled the package has an enabled accessibility service
     * @param forceNoExempt               the user explicitly forced freezing despite exemptions
     * @return the core-equivalent protection reason, or {@code null} when a local freeze is allowed
     */
    public static String protectedReason(
            boolean currentInputMethod,
            boolean accessibilityServiceEnabled,
            boolean forceNoExempt
    ) {
        if (forceNoExempt) {
            return null;
        }
        if (currentInputMethod) {
            return REASON_INPUT_METHOD;
        }
        if (accessibilityServiceEnabled) {
            return REASON_ACCESSIBILITY;
        }
        return null;
    }
}

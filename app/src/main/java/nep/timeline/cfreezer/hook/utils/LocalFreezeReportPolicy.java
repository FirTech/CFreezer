package nep.timeline.cfreezer.hook.utils;

/**
 * Decision for converging actual cgroup state onto the core's judgement after a report from the
 * UI-local freeze path has been processed by {@code CFreezerService.freezer}.
 *
 * <p>The 2026-10-12 field test showed that reporting alone is not enough: the local path froze
 * an application, the core evaluated its own exemptions and quietly declined to freeze it
 * (foreground service, visible window, or a silent defer), but nothing undid the local cgroup
 * write. The result was the same orphan freeze as before — the application's splash screen hung
 * because the core's launch-recovery hook only serves freezes the core itself sanctioned.
 *
 * <p>Rule: the core is the authority. After a local freeze report, if the core's book does not
 * mark the application as frozen while the cgroup actually is, the local write is unsanctioned
 * and must be undone. If the core adopted the freeze (book=true), or nothing is frozen, there is
 * nothing to do. Kept pure so it is unit-testable without an Android runtime.
 */
public final class LocalFreezeReportPolicy {
    private LocalFreezeReportPolicy() {
    }

    /**
     * @param coreBookFrozen whether the core's own record says the application is frozen
     * @param actuallyFrozen whether any managed process is actually frozen in the cgroup
     * @return true when the actual freeze must be undone because the core did not sanction it
     */
    public static boolean shouldUndoUnsanctionedFreeze(boolean coreBookFrozen, boolean actuallyFrozen) {
        return !coreBookFrozen && actuallyFrozen;
    }
}

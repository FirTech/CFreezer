package nep.timeline.cfreezer.hook.utils;

public final class FrozenAppRecovery {
    private FrozenAppRecovery() {
    }

    public static boolean isRecoveryConfirmed(boolean actuallyFrozen, boolean thawSucceeded) {
        return actuallyFrozen && thawSucceeded;
    }

    public static boolean shouldScheduleDelayedRefreeze(boolean recovered, boolean currentlyExempt) {
        return recovered && !currentlyExempt;
    }
}

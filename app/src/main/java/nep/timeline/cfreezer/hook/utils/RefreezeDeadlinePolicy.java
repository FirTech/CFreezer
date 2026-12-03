package nep.timeline.cfreezer.hook.utils;

/** Pure deadline rules used by the single freezer Handler queue. */
public final class RefreezeDeadlinePolicy {
    private RefreezeDeadlinePolicy() {
    }

    public static boolean shouldReplace(long currentDeadline, long requestedDeadline) {
        return requestedDeadline > currentDeadline;
    }

    public static boolean shouldKeepScheduled(long deadline, long now) {
        return deadline > now;
    }
}

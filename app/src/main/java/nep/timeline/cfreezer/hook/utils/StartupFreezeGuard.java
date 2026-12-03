package nep.timeline.cfreezer.hook.utils;

public final class StartupFreezeGuard {
    private static volatile Clock clock = () -> System.nanoTime() / 1_000_000L;
    private static volatile long freezeBlockedUntilMs;

    private StartupFreezeGuard() {
    }

    public static void blockFreezingFor(long delayMs) {
        if (delayMs < 1)
            return;

        long untilMs = clock.nowMs() + delayMs;
        if (untilMs > freezeBlockedUntilMs)
            freezeBlockedUntilMs = untilMs;
    }

    public static boolean isFreezeBlocked() {
        return remainingBlockMs() > 0;
    }

    public static long remainingBlockMs() {
        long remaining = freezeBlockedUntilMs - clock.nowMs();
        return Math.max(0L, remaining);
    }

    public static void setClockForTests(Clock testClock) {
        clock = testClock;
    }

    public static void resetForTests() {
        clock = () -> System.nanoTime() / 1_000_000L;
        freezeBlockedUntilMs = 0L;
    }

    public interface Clock {
        long nowMs();
    }
}

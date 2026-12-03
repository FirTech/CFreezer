package nep.timeline.cfreezer.hook.services;

/** Keeps the system-server command receiver off the boot-critical registration path. */
final class CoreCommandRegistrationPolicy {
    private CoreCommandRegistrationPolicy() {
    }

    static boolean shouldRegister(boolean activityManagerReady, boolean registered, boolean retryScheduled) {
        return activityManagerReady && !registered && !retryScheduled;
    }
}

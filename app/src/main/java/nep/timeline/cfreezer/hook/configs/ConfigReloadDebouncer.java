package nep.timeline.cfreezer.hook.configs;

final class ConfigReloadDebouncer {
    interface Scheduler {
        void removeCallbacks(Runnable runnable);

        void postDelayed(Runnable runnable, long delayMs);
    }

    private final Scheduler scheduler;
    private final Runnable reloadTask;

    ConfigReloadDebouncer(Scheduler scheduler, Runnable reloadTask) {
        this.scheduler = scheduler;
        this.reloadTask = reloadTask;
    }

    void schedule(long delayMs) {
        scheduler.removeCallbacks(reloadTask);
        scheduler.postDelayed(reloadTask, delayMs);
    }

    void cancel() {
        scheduler.removeCallbacks(reloadTask);
    }
}

package nep.timeline.cfreezer.hook.configs;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;

public class ConfigReloadDebouncerTest {
    @Test
    public void replacesOnlyItsOwnPendingReload() {
        FakeScheduler scheduler = new FakeScheduler();
        Runnable unrelatedDeferredHookInstall = () -> { };
        scheduler.postDelayed(unrelatedDeferredHookInstall, 45_000L);

        ConfigReloadDebouncer debouncer = new ConfigReloadDebouncer(scheduler, () -> { });
        debouncer.schedule(2_000L);
        debouncer.schedule(2_000L);

        assertEquals(2, scheduler.pending.size());
        assertEquals(unrelatedDeferredHookInstall, scheduler.pending.get(0));
    }

    private static final class FakeScheduler implements ConfigReloadDebouncer.Scheduler {
        private final List<Runnable> pending = new ArrayList<>();

        @Override
        public void removeCallbacks(Runnable runnable) {
            pending.removeIf(candidate -> candidate == runnable);
        }

        @Override
        public void postDelayed(Runnable runnable, long delayMs) {
            pending.add(runnable);
        }
    }
}

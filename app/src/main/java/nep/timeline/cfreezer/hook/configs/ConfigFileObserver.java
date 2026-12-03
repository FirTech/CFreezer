package nep.timeline.cfreezer.hook.configs;

import android.os.FileObserver;
import android.os.Handler;

import java.io.File;

import nep.timeline.cfreezer.hook.GlobalVars;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.shared.util.ConfigFileStore;

public class ConfigFileObserver extends FileObserver {
    private static final int CONFIG_WRITE_EVENTS = MODIFY | CLOSE_WRITE | MOVED_TO | MOVE_SELF;
    private static final int WATCH_EVENTS = DELETE | DELETE_SELF | CONFIG_WRITE_EVENTS;
    private static final long CONFIG_RELOAD_DEBOUNCE_MS = 250L;
    private final ConfigReloadDebouncer reloadConfig;
    private final ConfigReloadDebouncer reloadAndReinitialize;

    public ConfigFileObserver() {
        super(GlobalVars.CONFIG_DIR, WATCH_EVENTS);
        Handler handler = Handlers.config;
        ConfigReloadDebouncer.Scheduler scheduler = new ConfigReloadDebouncer.Scheduler() {
            @Override
            public void removeCallbacks(Runnable runnable) {
                handler.removeCallbacks(runnable);
            }

            @Override
            public void postDelayed(Runnable runnable, long delayMs) {
                handler.postDelayed(runnable, delayMs);
            }
        };
        reloadConfig = new ConfigReloadDebouncer(scheduler, ConfigManager::readConfig);
        reloadAndReinitialize = new ConfigReloadDebouncer(scheduler, () -> {
            ConfigManager.readConfig();
            reInit();
        });
        reInit();
        ConfigManager.readConfig();
    }

    @Override
    public void onEvent(int event, String path) {
        if (!shouldReinitialize(event) && !ConfigFileStore.isSettingsFile(path))
            return;
        reloadConfig.cancel();
        reloadAndReinitialize.cancel();
        if (shouldReinitialize(event)) {
            reloadAndReinitialize.schedule(CONFIG_RELOAD_DEBOUNCE_MS);
        } else if (shouldReload(event)) {
            reloadConfig.schedule(CONFIG_RELOAD_DEBOUNCE_MS);
        }
    }

    static boolean shouldReinitialize(int event) {
        return (event & DELETE_SELF) != 0;
    }

    static boolean shouldReload(int event) {
        return (event & (DELETE | CONFIG_WRITE_EVENTS)) != 0;
    }

    public void reInit() {
        File configDir = new File(GlobalVars.CONFIG_DIR);
        if (!configDir.exists())
            configDir.mkdir();
        File logDir = new File(GlobalVars.LOG_DIR);
        if (!logDir.exists())
            logDir.mkdir();
    }
}

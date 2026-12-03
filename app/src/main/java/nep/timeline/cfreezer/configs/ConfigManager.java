package nep.timeline.cfreezer.configs;

import android.os.Handler;

import nep.timeline.cfreezer.GlobalVars;
import nep.timeline.cfreezer.R;
import nep.timeline.cfreezer.ui.utils.AppContext;
import nep.timeline.cfreezer.utils.EnvUtils;

public class ConfigManager {
    /**
     * Bumped on policy edits and configuration reloads. Screens that cache derived data (the application list) compare it on
     * re-entry instead of re-reading every setting themselves.
     */
    private static final java.util.concurrent.atomic.AtomicLong REVISION =
            new java.util.concurrent.atomic.AtomicLong();
    private static final ConfigManagerJson manager = new ConfigManagerJson();
    /** Merges toggle bursts (sliders, rapid switches) into one binder/su write. */
    private static final long SAVE_COALESCE_MS = 150L;
    private static volatile Handler saveHandler;
    private static final CoalescingConfigSaveQueue SAVE_QUEUE = new CoalescingConfigSaveQueue(
            (task, delayMs) -> saveHandler().postDelayed(task, delayMs),
            ConfigManager::writeSnapshot,
            SAVE_COALESCE_MS
    );

    private static Handler saveHandler() {
        Handler handler = saveHandler;
        if (handler == null) {
            synchronized (ConfigManager.class) {
                handler = saveHandler;
                if (handler == null) {
                    handler = EnvUtils.makeHandler("ConfigSave");
                    saveHandler = handler;
                }
            }
        }
        return handler;
    }

    private static boolean writeSnapshot(String globalJson, String applicationJson, boolean refresh) {
        ConfigManagerJson.WriteResult result = manager.writeSerialized(globalJson, applicationJson, refresh);
        switch (result) {
            case WRITE_FAILED -> AppContext.INSTANCE.showToast(R.string.config_write_failed);
            case REFRESH_FAILED -> AppContext.INSTANCE.showToast(R.string.config_refresh_unconfirmed);
            default -> { }
        }
        return result == ConfigManagerJson.WriteResult.SAVED;
    }

    public static void readConfigWithBinder() {
        // A failed pending save must not silently replace the user's edits with the old file.
        if (SAVE_QUEUE.drain()) {
            manager.readConfigWithBinder();
            REVISION.incrementAndGet();
        }
    }

    public static long revision() {
        return REVISION.get();
    }

    public static boolean saveConfigWithBinder(boolean refresh) {
        REVISION.incrementAndGet();
        ConfigSafetyMigration.migrate(GlobalVars.globalSettings, GlobalVars.applicationSettings);
        SAVE_QUEUE.request(manager.serializeGlobal(), manager.serializeApplication(), refresh, null);
        return SAVE_QUEUE.drain();
    }

    public static boolean restoreConfigWithBinder() {
        REVISION.incrementAndGet();
        ConfigSafetyMigration.migrate(GlobalVars.globalSettings, GlobalVars.applicationSettings);
        return SAVE_QUEUE.replaceAndDrain(manager.serializeGlobal(), manager.serializeApplication(), true);
    }

    public static boolean refreshConfigWithBinder() {
        if (!SAVE_QUEUE.drain() || !manager.refreshCore())
            return false;
        manager.readConfigWithBinder();
        REVISION.incrementAndGet();
        return true;
    }

    /** Save global policy, including the application file only when normalization touched it. */
    public static void saveConfigAsync(String followUpKey, Runnable followUp) {
        saveSettingsAsync(true, followUpKey, followUp);
    }

    public static void saveConfigAsync() {
        saveConfigAsync(null, null);
    }

    public static void saveApplicationConfigAsync(String followUpKey, Runnable followUp) {
        saveSettingsAsync(false, followUpKey, followUp);
    }

    public static void saveApplicationConfigAsync() {
        saveApplicationConfigAsync(null, null);
    }

    /** The config file watcher still sees this write; no extra explicit core refresh is required. */
    public static void savePresentationConfigAsync() {
        SAVE_QUEUE.request(manager.serializeGlobal(), null, false, null);
    }

    private static void saveSettingsAsync(boolean includeGlobal,
                                          String followUpKey, Runnable followUp) {
        REVISION.incrementAndGet();
        boolean migrated = ConfigSafetyMigration.migrate(GlobalVars.globalSettings, GlobalVars.applicationSettings);
        SAVE_QUEUE.request(
                includeGlobal || migrated ? manager.serializeGlobal() : null,
                !includeGlobal || migrated ? manager.serializeApplication() : null,
                true, followUpKey, followUp
        );
    }
}

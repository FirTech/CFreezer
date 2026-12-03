package nep.timeline.cfreezer.configs;

import android.os.RemoteException;
import android.util.Log;

import nep.timeline.cfreezer.GlobalVars;
import nep.timeline.cfreezer.configs.settings.ApplicationSettings;
import nep.timeline.cfreezer.configs.settings.GlobalSettings;
import nep.timeline.cfreezer.shared.binders.DataInterface;
import nep.timeline.cfreezer.shared.binders.FileInterface;
import nep.timeline.cfreezer.shared.provide.DataBinder;
import nep.timeline.cfreezer.shared.provide.FileBinder;
import nep.timeline.cfreezer.shared.util.ConfigFileStore;

public class ConfigManagerJson implements ConfigManagerInterface {
    public synchronized void readConfigWithBinder() {
        FileInterface files = FileBinder.getInstance();
        if (files != null) {
            GlobalVars.globalSettings = ConfigFileStore.load(path(ConfigFileStore.GLOBAL_FILE),
                    GlobalSettings.class, GlobalVars.globalSettings, files::readString, ConfigManagerJson::warn);
            GlobalVars.applicationSettings = ConfigFileStore.load(path(ConfigFileStore.APPLICATION_FILE),
                    ApplicationSettings.class, GlobalVars.applicationSettings, files::readString, ConfigManagerJson::warn);
        }
        if (GlobalVars.globalSettings == null)
            GlobalVars.globalSettings = new GlobalSettings();
        if (GlobalVars.applicationSettings == null)
            GlobalVars.applicationSettings = new ApplicationSettings();
        if (ConfigSafetyMigration.migrate(GlobalVars.globalSettings, GlobalVars.applicationSettings))
            saveConfigWithBinder(false);
    }

    String serializeGlobal() {
        GlobalSettings settings = GlobalVars.globalSettings;
        return settings == null ? null : ConfigFileStore.GSON.toJson(settings);
    }

    String serializeApplication() {
        ApplicationSettings settings = GlobalVars.applicationSettings;
        return settings == null ? null : ConfigFileStore.GSON.toJson(settings);
    }

    enum WriteResult { SAVED, WRITE_FAILED, REFRESH_FAILED }

    /** Writes only the supplied files. Callers run follow-ups after persistence and refresh succeed. */
    synchronized WriteResult writeSerialized(String globalJson, String applicationJson, boolean refresh) {
        FileInterface files = FileBinder.getInstance();
        if (files == null) {
            warn("配置保存失败 -> 文件服务不可用");
            return WriteResult.WRITE_FAILED;
        }
        boolean globalSaved = write(files, ConfigFileStore.GLOBAL_FILE, globalJson);
        boolean applicationSaved = write(files, ConfigFileStore.APPLICATION_FILE, applicationJson);
        if (!globalSaved || !applicationSaved)
            return WriteResult.WRITE_FAILED;
        return refresh && !refreshCore() ? WriteResult.REFRESH_FAILED : WriteResult.SAVED;
    }

    boolean refreshCore() {
        try {
            DataInterface data = DataBinder.getInstance();
            if (data != null && "DONE".equalsIgnoreCase(data.get("Refresh_Config")))
                return true;
            warn("配置刷新失败 -> 核心未确认");
        } catch (RemoteException | RuntimeException failure) {
            warn("配置刷新失败 -> " + failure.getClass().getSimpleName());
        }
        return false;
    }

    public void saveConfigWithBinder(boolean refresh) {
        writeSerialized(serializeGlobal(), serializeApplication(), refresh);
    }

    private static boolean write(FileInterface files, String name, String json) {
        if (json == null)
            return true;
        try {
            if (files.writeString(path(name), json))
                return true;
            warn("配置保存失败 -> " + name);
        } catch (RemoteException | RuntimeException failure) {
            warn("配置保存失败 -> " + name + " " + failure.getClass().getSimpleName());
        }
        return false;
    }

    private static String path(String name) {
        return GlobalVars.CONFIG_DIR + "/" + name;
    }

    private static void warn(String message) {
        Log.w("CFreezerConfig", message);
    }
}

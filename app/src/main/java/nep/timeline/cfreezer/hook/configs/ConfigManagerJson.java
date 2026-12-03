package nep.timeline.cfreezer.hook.configs;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import nep.timeline.cfreezer.hook.GlobalVars;
import nep.timeline.cfreezer.hook.configs.settings.ApplicationSettings;
import nep.timeline.cfreezer.hook.configs.settings.GlobalSettings;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.shared.util.ConfigFileStore;

public class ConfigManagerJson {
    public void readConfig() {
        GlobalSettings global = ConfigFileStore.load(path(ConfigFileStore.GLOBAL_FILE), GlobalSettings.class,
                GlobalVars.globalSettings, ConfigManagerJson::readIfPresent, Log::w);
        ApplicationSettings application = ConfigFileStore.load(path(ConfigFileStore.APPLICATION_FILE),
                ApplicationSettings.class, GlobalVars.applicationSettings, ConfigManagerJson::readIfPresent, Log::w);
        GlobalVars.globalSettings = global == null ? new GlobalSettings() : global;
        GlobalVars.applicationSettings = application == null ? new ApplicationSettings() : application;
        if (ConfigSafetyMigration.migrate(GlobalVars.globalSettings, GlobalVars.applicationSettings))
            saveConfig();
    }

    public void saveConfig() {
        write(ConfigFileStore.GLOBAL_FILE, GlobalVars.globalSettings);
        write(ConfigFileStore.APPLICATION_FILE, GlobalVars.applicationSettings);
    }

    private static String readIfPresent(String path) throws IOException {
        File file = new File(path);
        return file.isFile() ? new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8) : null;
    }

    private static String path(String name) {
        return GlobalVars.CONFIG_DIR + "/" + name;
    }

    private static void write(String name, Object settings) {
        if (settings == null)
            return;
        try {
            ConfigFileStore.writeLocal(new File(path(name)), ConfigFileStore.GSON.toJson(settings), Log::w);
        } catch (Exception failure) {
            Log.e("配置保存失败 -> " + name, failure);
        }
    }
}

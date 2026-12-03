package nep.timeline.cfreezer.hook.configs;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

import nep.timeline.cfreezer.hook.GlobalVars;
import nep.timeline.cfreezer.hook.log.Log;

/**
 * Moves the settings written before the rename into the new directory. Runs once, from the hook
 * process (system uid, the only one that can write under /data/misc before root is granted).
 *
 * <p>The legacy directory is left in place on purpose: if anything here is wrong the user can copy
 * the files back by hand instead of losing their configuration.
 */
public final class ConfigDirectoryMigration {
    private static final String LEGACY_DIR = "/data/misc/Freezer";
    private static final String SETTINGS_FILE = "GlobalSettings.json";

    private ConfigDirectoryMigration() {
    }

    public static void migrateIfNeeded() {
        try {
            File legacy = new File(LEGACY_DIR);
            File current = new File(GlobalVars.CONFIG_DIR);
            if (!legacy.isDirectory() || current.equals(legacy)) {
                return;
            }
            if (!new File(legacy, SETTINGS_FILE).isFile()) {
                return;
            }
            if (new File(current, SETTINGS_FILE).isFile()) {
                return;
            }
            if (!current.mkdirs() && !current.isDirectory()) {
                return;
            }
            copyDirectory(legacy, current);
            Log.i("配置目录迁移 -> " + GlobalVars.CONFIG_DIR);
        } catch (Throwable throwable) {
            Log.e("配置目录迁移失败", throwable);
        }
    }

    private static void copyDirectory(File source, File target) throws Exception {
        File[] entries = source.listFiles();
        if (entries == null) {
            return;
        }
        for (File entry : entries) {
            File destination = new File(target, entry.getName());
            if (entry.isDirectory()) {
                if (!destination.exists() && !destination.mkdirs() && !destination.isDirectory()) {
                    continue;
                }
                copyDirectory(entry, destination);
            } else if (!destination.exists()) {
                copyFile(entry, destination);
            }
        }
    }

    private static void copyFile(File source, File target) throws Exception {
        try (InputStream input = new FileInputStream(source);
             OutputStream output = new FileOutputStream(target)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) > 0) {
                output.write(buffer, 0, read);
            }
        }
    }

    /**
     * The manager process may be the first one to touch the new directory (the user can open the
     * app before the reboot that activates the hook). Run the same copy through root, so a default
     * settings file written by the UI cannot shadow the migrated one.
     */
    public static void migrateWithSu() {
        try {
            String command = "if [ ! -f " + quote(GlobalVars.CONFIG_DIR + "/" + SETTINGS_FILE) + " ]"
                    + " && [ -d " + quote(LEGACY_DIR) + " ]; then "
                    + "mkdir -p " + quote(GlobalVars.CONFIG_DIR)
                    + " && cp -a " + quote(LEGACY_DIR + "/.") + " " + quote(GlobalVars.CONFIG_DIR + "/")
                    + " && echo MIGRATED; fi";
            nep.timeline.cfreezer.shared.local.RootCommandExecutor.Result result =
                    nep.timeline.cfreezer.shared.local.RootCommandExecutor.runQuiet(command);
            if (result.isSuccess() && result.getOut().contains("MIGRATED")) {
                Log.i("配置目录迁移(su) -> " + GlobalVars.CONFIG_DIR);
            }
        } catch (Throwable ignored) {
        }
    }

    private static String quote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }
}

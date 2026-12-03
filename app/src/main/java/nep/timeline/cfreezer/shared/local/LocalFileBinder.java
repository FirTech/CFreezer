package nep.timeline.cfreezer.shared.local;

import android.content.Context;
import android.os.RemoteException;

import com.topjohnwu.superuser.io.SuFile;
import com.topjohnwu.superuser.io.SuFileInputStream;
import com.topjohnwu.superuser.io.SuFileOutputStream;

import org.apache.commons.io.IOUtils;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.UUID;

import nep.timeline.cfreezer.shared.binders.FileInterface;
import nep.timeline.cfreezer.GlobalVars;
import nep.timeline.cfreezer.shared.util.ConfigFileStore;

public class LocalFileBinder extends FileInterface.Stub {
    private final Context context;

    public LocalFileBinder(Context context) {
        this.context = context.getApplicationContext();
    }

    @Override
    public boolean fileIsExists(String path) throws RemoteException {
        if (GlobalVars.CONFIG_DIR.equals(path)) {
            makeDir(path);
        }
        if (RootCommandExecutor.isRootAvailable()) {
            return new SuFile(path).exists();
        }
        return mapRootless(path).exists();
    }

    @Override
    public boolean makeDir(String name) throws RemoteException {
        if (RootCommandExecutor.isRootAvailable()) {
            return RootCommandExecutor.runSuccess("创建目录", "path=" + name, "mkdir -p " + quote(name));
        }
        File dir = mapRootless(name);
        return dir.exists() || dir.mkdirs();
    }

    @Override
    public String readString(String name) throws RemoteException {
        try {
            if (RootCommandExecutor.isRootAvailable()) {
                SuFile file = new SuFile(name);
                if (!file.exists()) {
                    return "";
                }
                return IOUtils.toString(() -> SuFileInputStream.open(file), StandardCharsets.UTF_8);
            }
            File file = mapRootless(name);
            if (!file.exists()) {
                return "";
            }
            return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
            return "";
        }
    }

    @Override
    public boolean writeString(String name, String value) throws RemoteException {
        try {
            if (name.equals(GlobalVars.CONFIG_DIR + "/" + ConfigFileStore.GLOBAL_FILE)
                    || name.equals(GlobalVars.CONFIG_DIR + "/" + ConfigFileStore.APPLICATION_FILE)) {
                return writeSettings(name, value);
            }
            if (RootCommandExecutor.isRootAvailable()) {
                SuFile file = new SuFile(name);
                SuFile parent = new SuFile(file.getParent());
                if (!parent.exists()) {
                    RootCommandExecutor.runSuccess("创建目录", "path=" + parent.getAbsolutePath(), "mkdir -p " + quote(parent.getAbsolutePath()));
                }
                try (OutputStream outputStream = SuFileOutputStream.open(file)) {
                    outputStream.write(value.getBytes(StandardCharsets.UTF_8));
                }
                return true;
            }
            File file = mapRootless(name);
            File parent = file.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                return false;
            }
            try (OutputStream outputStream = new FileOutputStream(file)) {
                outputStream.write(value.getBytes(StandardCharsets.UTF_8));
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private boolean writeSettings(String name, String value) throws Exception {
        if (!RootCommandExecutor.isRootAvailable()) {
            ConfigFileStore.writeLocal(mapRootless(name), value, LocalFileBinder::warnSettings);
            return true;
        }
        ConfigFileStore.validateJson(value);
        if (!makeDir(GlobalVars.CONFIG_DIR) || !writeRootAtomic(name, value))
            return false;
        try {
            if (!writeRootAtomic(ConfigFileStore.backupPath(name), value))
                warnSettings("配置备份更新失败 -> " + name);
        } catch (Exception failure) {
            warnSettings("配置备份更新失败 -> " + name + " " + failure.getClass().getSimpleName());
        }
        return true;
    }

    private static boolean writeRootAtomic(String target, String value) throws Exception {
        String temporary = GlobalVars.CONFIG_DIR + "/.settings-" + UUID.randomUUID() + ".tmp";
        boolean committed = false;
        try {
            try (OutputStream output = SuFileOutputStream.open(new SuFile(temporary))) {
                output.write(value.getBytes(StandardCharsets.UTF_8));
            }
            String quoted = quote(temporary);
            String destination = quote(target);
            String metadata = "if [ -e " + destination + " ]; then "
                    + "mode=$(stat -c %a " + destination + ") && owner=$(stat -c %u:%g " + destination + ")"
                    + " && chown \"$owner\" " + quoted + " && chmod \"$mode\" " + quoted
                    + "; else chmod 0644 " + quoted + "; fi";
            committed = RootCommandExecutor.runQuiet("(sync -d " + quoted + " 2>/dev/null || sync)"
                    + " && (" + metadata + ") && mv -f " + quoted + " " + destination).isSuccess();
            return committed;
        } finally {
            if (!committed)
                RootCommandExecutor.runQuiet("rm -f " + quote(temporary));
        }
    }

    private static void warnSettings(String message) {
        OperationLogger.warn("配置保存", "settings", message);
    }

    private File mapRootless(String path) {
        String relative = path.startsWith(GlobalVars.CONFIG_DIR)
                ? path.substring(GlobalVars.CONFIG_DIR.length())
                : path.replace(':', '_').replace('/', '_');
        if (relative.startsWith(File.separator)) {
            relative = relative.substring(1);
        }
        return new File(new File(context.getFilesDir(), "rootless-Freezer"), relative);
    }

    static String quote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }
}

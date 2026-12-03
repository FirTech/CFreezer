package nep.timeline.cfreezer.hook.utils;

import com.topjohnwu.superuser.io.SuFile;
import com.topjohnwu.superuser.io.SuFileInputStream;
import com.topjohnwu.superuser.io.SuFileOutputStream;

import org.apache.commons.io.FileUtils;
import org.apache.commons.io.IOUtils;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;

import nep.timeline.cfreezer.hook.log.Log;

public class RWUtils {
    public static String readConfig(SuFile file) {
        try {
            return IOUtils.toString(() -> SuFileInputStream.open(file), StandardCharsets.UTF_8);
        } catch (IOException e) {
            Log.e("Read Config", e);
        }

        return null;
    }

    public static String readConfig(String name) {
        try {
            return String.join("\n", FileUtils.readLines(new File(name), StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.e("Read Config", e);
        }

        return "";
    }

    public static void writeStringToFile(File file, String value) throws IOException {
        writeStringToFile(file, value + "\n", false);
    }

    public static void writeStringToFile(File file, String value, boolean append) throws IOException {
        FileUtils.write(file, value + "\n", StandardCharsets.UTF_8, append);
    }

    public static void writeStringToFileSU(SuFile file, String value, boolean append) throws IOException {
        try (PrintWriter writer = new PrintWriter(SuFileOutputStream.open(file), append)) {
            writer.write(value);
        }
    }

    public static boolean writeFrozen(String path, int value) {
        return writeFrozen(path, value, true);
    }

    public static boolean writeFrozen(String path, int value, boolean logMissing) {
        return writeValue(path, Integer.toString(value), logMissing);
    }

    public static boolean writeValue(String path, String value, boolean logMissing) {
        try (FileOutputStream outputStream = new FileOutputStream(path)) {
            outputStream.write(value.getBytes(StandardCharsets.UTF_8));
            outputStream.flush();
            return true;
        } catch (FileNotFoundException ignored) {
            if (logMissing) {
                Log.e(path + " | 文件不存在, 此进程可能已死亡, 或者你的设备不支持cgroup v2");
            }
            return false;
        } catch (IOException | SecurityException e) {
            if (logMissing) {
                Log.e(path + " | 写入失败: " + e.getMessage());
            }
            return false;
        }
    }

    public static String readFirstLine(String path) {
        try {
            return FileUtils.readFileToString(new File(path), StandardCharsets.UTF_8).trim();
        } catch (IOException | SecurityException ignored) {
            return null;
        }
    }
}

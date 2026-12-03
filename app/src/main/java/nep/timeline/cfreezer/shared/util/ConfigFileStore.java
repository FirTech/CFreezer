package nep.timeline.cfreezer.shared.util;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.Strictness;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.function.Consumer;

/** The two settings files commit independently and share the same recovery format. */
public final class ConfigFileStore {
    public static final String GLOBAL_FILE = "GlobalSettings.json";
    public static final String APPLICATION_FILE = "ApplicationSettings.json";
    public static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeNulls()
            .setStrictness(Strictness.STRICT).create();

    private ConfigFileStore() {
    }

    @FunctionalInterface
    public interface TextReader {
        String read(String path) throws Exception;
    }

    public static boolean isSettingsFile(String name) {
        return GLOBAL_FILE.equals(name) || APPLICATION_FILE.equals(name);
    }

    public static String backupPath(String primary) {
        return primary + ".last-good";
    }

    public static <T> T load(String primary, Class<T> type, T fallback,
                             TextReader reader, Consumer<String> warn) {
        T current = read(primary, type, reader, warn);
        if (current != null)
            return current;
        T backup = read(backupPath(primary), type, reader, warn);
        if (backup != null) {
            warn.accept("配置已从备份读取 -> " + primary);
            return backup;
        }
        return fallback;
    }

    private static <T> T read(String path, Class<T> type, TextReader reader, Consumer<String> warn) {
        try {
            String json = reader.read(path);
            return json == null || json.trim().isEmpty() ? null : GSON.fromJson(json, type);
        } catch (Exception exception) {
            warn.accept("配置读取失败 -> " + path + " " + exception.getClass().getSimpleName());
            return null;
        }
    }

    public static void validateJson(String value) {
        if (GSON.fromJson(value, JsonObject.class) == null)
            throw new IllegalArgumentException("Settings must contain a JSON object");
    }

    public static synchronized void writeLocal(File file, String json, Consumer<String> warn) throws IOException {
        validateJson(json);
        Path primary = file.toPath();
        atomicWrite(primary, json);
        try {
            atomicWrite(Paths.get(backupPath(file.getPath())), json);
        } catch (IOException | SecurityException failure) {
            warn.accept("配置备份更新失败 -> " + file.getName() + " " + failure.getClass().getSimpleName());
        }
    }

    private static void atomicWrite(Path path, String json) throws IOException {
        Path parent = path.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        Path temporary = Files.createTempFile(parent, ".settings-", ".tmp");
        try {
            try (FileOutputStream output = new FileOutputStream(temporary.toFile())) {
                output.write(json.getBytes(StandardCharsets.UTF_8));
                output.getFD().sync();
            }
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}

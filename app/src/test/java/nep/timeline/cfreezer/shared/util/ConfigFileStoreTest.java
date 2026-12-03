package nep.timeline.cfreezer.shared.util;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class ConfigFileStoreTest {
    @Rule public final TemporaryFolder directory = new TemporaryFolder();

    private static final class Settings {
        int mode;
    }

    @Test public void damagedApplicationFileRecoversWithoutTouchingGlobalSettings() throws Exception {
        Path global = directory.getRoot().toPath().resolve(ConfigFileStore.GLOBAL_FILE);
        Path applications = directory.getRoot().toPath().resolve(ConfigFileStore.APPLICATION_FILE);
        List<String> diagnostics = new ArrayList<>();
        ConfigFileStore.writeLocal(global.toFile(), "{\"mode\":2}", diagnostics::add);
        ConfigFileStore.writeLocal(applications.toFile(), "{\"mode\":4}", diagnostics::add);
        Files.writeString(applications, "{\"mode\":");

        assertEquals(2, load(global, new Settings(), diagnostics).mode);
        assertEquals(4, load(applications, new Settings(), diagnostics).mode);
        assertEquals("{\"mode\":", Files.readString(applications));
        assertTrue(diagnostics.stream().anyMatch(message -> message.contains("备份读取")));
    }

    @Test public void rejectedWriteLeavesCommittedPrimaryAndBackupIntact() throws Exception {
        Path settings = directory.getRoot().toPath().resolve(ConfigFileStore.GLOBAL_FILE);
        ConfigFileStore.writeLocal(settings.toFile(), "{\"mode\":2}", ignored -> {});
        assertThrows(RuntimeException.class,
                () -> ConfigFileStore.writeLocal(settings.toFile(), "{\"mode\":", ignored -> {}));
        assertEquals("{\"mode\":2}", Files.readString(settings));
        assertEquals("{\"mode\":2}", Files.readString(Path.of(ConfigFileStore.backupPath(settings.toString()))));
    }

    @Test public void unreadableSettingsUseLastInMemoryValue() {
        Path settings = directory.getRoot().toPath().resolve(ConfigFileStore.GLOBAL_FILE);
        Settings existing = new Settings();
        assertSame(existing, load(settings, existing, new ArrayList<>()));
    }

    @Test public void concurrentWritersCommitCompleteJsonFiles() throws Exception {
        Path settings = directory.getRoot().toPath().resolve(ConfigFileStore.GLOBAL_FILE);
        var writers = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try {
            var globalModeOne = writers.submit(() -> {
                start.await();
                ConfigFileStore.writeLocal(settings.toFile(), "{\"mode\":1}", ignored -> {});
                return null;
            });
            var globalModeTwo = writers.submit(() -> {
                start.await();
                ConfigFileStore.writeLocal(settings.toFile(), "{\"mode\":2}", ignored -> {});
                return null;
            });
            start.countDown();
            globalModeOne.get(5, TimeUnit.SECONDS);
            globalModeTwo.get(5, TimeUnit.SECONDS);
            var completeValues = List.of("{\"mode\":1}", "{\"mode\":2}");
            assertTrue(completeValues.contains(Files.readString(settings)));
            assertTrue(completeValues.contains(Files.readString(Path.of(ConfigFileStore.backupPath(settings.toString())))));
        } finally {
            writers.shutdownNow();
        }
    }

    private static Settings load(Path path, Settings fallback, List<String> diagnostics) {
        return ConfigFileStore.load(path.toString(), Settings.class, fallback,
                name -> Files.readString(Path.of(name)), diagnostics::add);
    }
}

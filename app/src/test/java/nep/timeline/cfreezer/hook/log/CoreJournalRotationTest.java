package nep.timeline.cfreezer.hook.log;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

public class CoreJournalRotationTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @Test public void coreRestartOnSameBootKeepsTheJournalAndItsArchive() throws Exception {
        Path dir = temp.newFolder().toPath();
        Path current = Files.writeString(dir.resolve("current.log"), "same boot history");
        Path previous = Files.writeString(dir.resolve("last.log"), "last boot history");
        Path marker = Files.writeString(dir.resolve("xposed_active"), "bootId=boot-1 version=102\n");

        CoreJournalRotation.rotateForBoot(dir, marker, "boot-1");

        assertEquals("same boot history", Files.readString(current));
        assertEquals("last boot history", Files.readString(previous));
    }

    @Test public void newBootSafelyReplacesArchiveOnlyWhenCurrentJournalExists() throws Exception {
        Path dir = temp.newFolder().toPath();
        Path current = dir.resolve("current.log");
        Path previous = Files.writeString(dir.resolve("last.log"), "last existing journal");
        Path marker = Files.writeString(dir.resolve("xposed_active"), "bootId=boot-1 version=102\n");
        CoreJournalRotation.rotateForBoot(dir, marker, "boot-2");
        assertEquals("last existing journal", Files.readString(previous));

        Files.writeString(current, "completed boot journal");
        CoreJournalRotation.rotateForBoot(dir, marker, "boot-2");
        assertFalse(Files.exists(current));
        assertEquals("completed boot journal", Files.readString(previous));
    }

    @Test public void unreadableBootIdentityKeepsExistingJournal() throws Exception {
        Path dir = temp.newFolder().toPath();
        Path current = Files.writeString(dir.resolve("current.log"), "existing history");
        CoreJournalRotation.rotateForBoot(dir, dir.resolve("xposed_active"), "");
        CoreJournalRotation.rotateForBoot(dir, dir.resolve("xposed_active"), "boot-2");
        assertEquals("existing history", Files.readString(current));
    }
}

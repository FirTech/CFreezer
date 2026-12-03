package nep.timeline.cfreezer.hook.log;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Keep the current journal across restarts of the framework within the same kernel boot. */
public final class CoreJournalRotation {
    private CoreJournalRotation() {}

    public static void rotateForBoot(Path logDir, Path activeMarker, String bootId) throws IOException {
        Path current = logDir.resolve("current.log");
        if (bootId.isEmpty() || !Files.isRegularFile(current) || !Files.isRegularFile(activeMarker)) return;
        String marker = new String(Files.readAllBytes(activeMarker), StandardCharsets.UTF_8);
        String prefix = "bootId=";
        int end = marker.indexOf(' ');
        if (!marker.startsWith(prefix) || end <= prefix.length()
                || bootId.equals(marker.substring(prefix.length(), end))) return;
        Files.move(current, logDir.resolve("last.log"), StandardCopyOption.REPLACE_EXISTING);
    }
}

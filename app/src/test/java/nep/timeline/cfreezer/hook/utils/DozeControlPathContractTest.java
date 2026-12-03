package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Test;

/**
 * The Doze force used to be applied by executing {@code cmd deviceidle} through a shell process,
 * from inside system_server. That exec failed with an {@code IOException} every few minutes and the
 * journal only kept the exception class name, so the cause stayed invisible.
 *
 * <p>{@code cmd deviceidle force-idle} is just {@code IBinder.dump(fd, ["force-idle"])}, and the
 * controller is attached in-process (see the Doze attach fix), so the command can be delivered
 * directly. The routing needs a live system_server to run and is pinned here by source inspection.
 */
public class DozeControlPathContractTest {
    @Test
    public void theCommandGoesThroughTheControllerBeforeAnyExec() throws IOException {
        String source = normalize(readSource("app/src/main/java/nep/timeline/cfreezer/hook/utils/DozeController.java"));

        assertTrue("the in-process path must be tried first",
                source.contains("if(runInProcess(args)){returntrue;}"));
        assertTrue("the in-process delivery must reuse the attached controller",
                source.contains("XposedHelpers.callMethod(instance,\"dump\",sink.getFileDescriptor(),writer,(Object)args)"));
        assertFalse("spawning a shell from system_server is what failed; it must not come back",
                source.contains("ProcessBuilder(\"/system/bin/sh\""));
        assertTrue("nothing may be spawned before the controller is attached",
                source.contains("if(controller==null){returnfalse;}"));
    }

    @Test
    public void theForceIsReArmedOnceTheControllerIsAttached() throws IOException {
        String tracker = normalize(readSource("app/src/main/java/nep/timeline/cfreezer/hook/utils/DozeTracker.java"));

        assertTrue("attaching must re-arm the force instead of waiting for a screen event",
                tracker.contains("DozeController.onScreenStateChanged();"));
    }

    @Test
    public void failuresRecordTheMessageNotJustTheExceptionClass() throws IOException {
        String source = normalize(readSource("app/src/main/java/nep/timeline/cfreezer/hook/utils/DozeController.java"));

        assertTrue("failures must keep the exception message",
                source.contains("throwable.getClass().getSimpleName()+\":\"+throwable.getMessage()"));
        assertTrue("a repeated exec failure must only be logged once",
                source.contains("if(execFailureLogged){return;}"));
        assertTrue("a repeated in-process failure must only be logged once",
                source.contains("if(inProcessFailureLogged){return;}"));
    }

    private static String normalize(String source) {
        return source.replaceAll("//[^\\n]*", "")
                .replace(" ", "")
                .replace("\n", "")
                .replace("\r", "")
                .replace("\t", "");
    }

    private static String readSource(String relativePath) throws IOException {
        Path path = Path.of(relativePath);
        if (!Files.exists(path))
            path = Path.of("..").resolve(relativePath);
        return Files.readString(path, StandardCharsets.UTF_8);
    }
}

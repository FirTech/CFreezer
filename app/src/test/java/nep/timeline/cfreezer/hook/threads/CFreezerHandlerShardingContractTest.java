package nep.timeline.cfreezer.hook.threads;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Test;

/**
 * The single Freezer queue serialized every application's work together. The sharded queues
 * only deliver their benefit if each send/remove targets the queue that owns the record's UID;
 * a mix-up (send on shard A, cancel on shard B) would leave stale freeze messages running.
 * These are pinned by source assertion because the routing needs Android Handlers.
 */
public class CFreezerHandlerShardingContractTest {
    private static final String HANDLER_SOURCE =
            "app/src/main/java/nep/timeline/cfreezer/hook/threads/CFreezerHandler.java";

    @Test
    public void everyMessageTargetsTheQueueOwningTheUid() throws IOException {
        String source = normalize(readSource(HANDLER_SOURCE));

        assertTrue("the per-UID queue lookup must go through the sharding table",
                source.contains("returnHANDLERS[CFreezerQueueSharding.shardIndex(uid)]"));
        assertTrue("app records must route by their UID",
                source.contains("handlerFor(AppRecordappRecord){returnhandlerFor(appRecord.getUid())"));
        assertFalse("no message may ride a single shared queue anymore",
                source.contains("static final Handler handler ="));
    }

    @Test
    public void sendsAndRemovalsUseTheSameRouting() throws IOException {
        String source = normalize(readSource(HANDLER_SOURCE));

        assertTrue("freeze removal must target the owning queue",
                source.contains("Handlerhandler=handlerFor(appRecord);"));
        assertTrue("the UID-addressed temporary unfreeze must route by that UID",
                source.contains("Handlerhandler=handlerFor(uid);"));
        assertTrue("the process-scoped thaw must route by the running UID",
                source.contains("Handlerhandler=handlerFor(processRecord.getRunningUid());"));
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
        if (!Files.exists(path)) {
            path = Path.of("..").resolve(relativePath);
        }
        return Files.readString(path, StandardCharsets.UTF_8);
    }
}

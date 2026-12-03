package nep.timeline.cfreezer.hook.services;

import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Test;

/**
 * A SIGSTOP that misses its verification window used to leave the process stopped forever.
 *
 * <p>Observed on 2026-10-22: a two-process app verified 1/2, the rollback only walked the
 * <em>verified</em> list, and {@code com.coolapk.market:xg_vip_service} stayed in {@code T} until a
 * manual SIGCONT. The freeze path and the config reload both need a Runtime/Context, so the routing
 * is pinned by assertion on the source, in the same style as the other wiring contracts here.
 */
public class FreezeStopRollbackContractTest {
    @Test
    public void rollbackResumesProcessesWhoseStopWasOnlyDispatched() throws IOException {
        String source = normalize(readSource("app/src/main/java/nep/timeline/cfreezer/hook/services/CFreezerService.java"));

        assertTrue("the rollback must take the dispatched-STOP list",
                source.contains("rollbackVerifiedProcesses(AppRecordappRecord,List<ProcessRecord>verifiedProcesses,List<ProcessRecord>stopDispatchedPids)"));
        assertTrue("resume only the original process instance",
                source.contains("ProcessIdentity.matches(pid,process.recordedStartTime())"));
        assertTrue("the rollback must resume a STOP that never verified",
                source.contains("rollbackSucceeded&=FrozenRW.resumeStopped(pid);"));
        assertTrue("the failed pid must be recorded when the attempted method was SIGSTOP",
                source.contains("if(result.writeSucceeded()&&result.method()==FrozenRW.Method.SIGSTOP)"));
        assertTrue("the attempted pid must reach the dispatched list",
                source.contains("stopDispatchedPids.add(processRecord);"));
    }

    @Test
    public void sigstopVerificationWaitsInsteadOfReadingOnce() throws IOException {
        String source = normalize(readSource("app/src/main/java/nep/timeline/cfreezer/hook/utils/FrozenRW.java"));

        assertTrue("SIGSTOP verification must poll for the stopped state",
                source.contains("FreezeStopPolicy.awaitStopped(()->isStopped(readProcessState(operation.pid)))"));
    }

    @Test
    public void aFreezeMethodChangeReleasesProcessesWithTheOldMethod() throws IOException {
        String configManager = normalize(readSource("app/src/main/java/nep/timeline/cfreezer/hook/configs/ConfigManager.java"));

        assertTrue("the config reload must compare the freeze method before applying",
                configManager.contains("intpreviousFreezeMethod=configuredFreezeMethod();"));
        assertTrue("a method change must release the freezes applied by the old method",
                configManager.contains("releaseFrozenProcessesAfterFreezeMethodChange(previousFreezeMethod)"));
        assertTrue("the method change must be serialized on UID queues",
                configManager.contains("CFreezerHandler.scheduleFreezeMethodChange(previousFreezeMethod,currentFreezeMethod)"));
    }

    @Test
    public void aFreezeMethodChangeRechecksIdleBackgroundAppsAfterRelease() throws IOException {
        String handler = normalize(readSource("app/src/main/java/nep/timeline/cfreezer/hook/threads/CFreezerHandler.java"));
        String service = normalize(readSource("app/src/main/java/nep/timeline/cfreezer/hook/services/CFreezerService.java"));

        int release = handler.indexOf("CFreezerService.releaseForFreezeMethodChange(record)");
        assertTrue("background checks must follow the old-method release",
                release >= 0
                        && release < handler.indexOf("CFreezerService.completeFreezeMethodChange(group,request)")
                        && handler.contains("if(!allReleased)"));
        int recheckStart = service.indexOf("voidcompleteFreezeMethodChange(");
        int recheckEnd = service.indexOf("privatestaticStringmodeDetail", recheckStart);
        assertTrue("the config reload must reach the background checks", recheckStart >= 0 && recheckEnd > recheckStart);
        String recheck = service.substring(recheckStart, recheckEnd);
        assertTrue("foreground apps must be excluded", recheck.contains("&&!isForegroundNow(appRecord)"));
        assertTrue("the normal queue preserves existing deadlines",
                recheck.contains("CFreezerHandler.sendFreezeMessage(appRecord,0L)"));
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

package nep.timeline.cfreezer.hook.hooks;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Test;

public class BroadcastSkipHookThawGateContractTest {
    private static String read(String name) throws IOException {
        Path path = Path.of("src/main/java/nep/timeline/cfreezer/hook/hooks/android/broadcast", name + ".java");
        return Files.readString(Files.exists(path) ? path : Path.of("app").resolve(path));
    }

    @Test public void onlyThePlatformSkipDecisionMayRejectAReceiverBeforeDelivery() throws IOException {
        String skip = read("BroadcastSkipHook");
        assertTrue(skip.contains("method.getReturnType() != String.class"));
        assertTrue(skip.contains("FrozenBroadcastDeferralHook.queueSkipReason("));
        assertTrue(skip.indexOf("if (reason == null)") < skip.indexOf("param.setResult("));
        assertFalse(read("BroadcastDeliveryHook").contains("setResult("));
    }

    @Test public void deferralUsesTheNativeQueueAndRespectsExistingThawGates() throws IOException {
        String source = read("FrozenBroadcastDeferralHook");
        assertTrue(source.contains("DEFERRAL_POLICY_UNTIL_ACTIVE"));
        assertTrue(source.contains("GlobalConfigs.shouldTemporaryUnfreezeBroadcast("));
        assertTrue(source.contains("intent.getPackage() != null || intent.getComponent() != null"));
        assertTrue(source.contains("receivers.size() > MAX_RECEIVERS_TO_REVIEW"));
        assertTrue(source.contains("filter.isInstance(receiver) ? receiverTarget(receiver) : null"));
        assertTrue(source.contains("FrozenWakePolicy.canSkipBackgroundWake(target)"));
        assertTrue(source.contains("含非动态接收器或未确认可保持冻结的目标"));
        assertTrue(source.contains("if (platformDeferred)"));
        assertTrue(source.contains("com.android.server.am.BroadcastQueueModernImpl"));
        assertTrue(source.contains("com.android.server.am.BroadcastQueueImpl"));
        assertFalse(source.contains("setResult("));
    }

    @Test public void earlyQueueGateReadsActiveReceiverOnlyAfterPromotion() throws IOException {
        String source = read("BroadcastWakeGate");
        int activeCheck = source.indexOf("if (Boolean.TRUE.equals(access.isActive().invoke(queue)))");
        int activeRead = source.indexOf("access.active().invoke(queue)");
        int pendingRead = source.indexOf("access.peek().invoke(queue)");
        assertTrue(activeCheck >= 0 && activeCheck < activeRead && activeRead < pendingRead);
    }
}

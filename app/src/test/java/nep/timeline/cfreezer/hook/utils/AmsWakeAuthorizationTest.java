package nep.timeline.cfreezer.hook.utils;

import org.junit.Test;

import static nep.timeline.cfreezer.hook.utils.AmsWakeAuthorization.Decision.*;
import static org.junit.Assert.*;

public class AmsWakeAuthorizationTest {
    @Test public void oldFullPassRecognizesOnlyConfirmedReevaluationReasons() {
        assertEquals("PROCESS_END", AmsWakeAuthorization.legacyFullPassSource("updateOomAdj_processEnd", false));
        assertEquals("UI_VISIBILITY", AmsWakeAuthorization.legacyFullPassSource("updateOomAdj_uiVisibility", false));
        assertEquals("ACTIVITY", AmsWakeAuthorization.legacyFullPassSource("updateOomAdj_meh", true));
        assertEquals("ACTIVITY", AmsWakeAuthorization.legacyFullPassSource("updateOomAdj_activityChange", false));
        assertNull(AmsWakeAuthorization.legacyFullPassSource("updateOomAdj_meh", false));
        for (String reason : new String[]{null, "updateOomAdj_getProvider", "updateOomAdj_startService",
                "updateOomAdj_startReceiver"})
            assertNull(reason, AmsWakeAuthorization.legacyFullPassSource(reason, true));
    }

    @Test public void unknownProcessExitDoesNotThawEachUidVisitedByTheSamePass() {
        assertEquals(-1, ProcessExitAttribution.exitingUid());
        boolean reevaluation = AmsWakeAuthorization.matchesReevaluation("PROCESS_END", "PROCESS_END", true);
        assertTrue(reevaluation);
        // RMX5071 oomPass 3115 covered Via, Netdisk and the QA host. None had an active receiver.
        assertEquals(KEEP_FROZEN, AmsWakeAuthorization.decide(reevaluation, true, true, false, 0, false, false));
        // A different UID with real work can complete without granting the rest of the pass access.
        assertEquals(RECOVER_TARGET, AmsWakeAuthorization.decide(reevaluation, true, true, false, 1, false, false));
        assertEquals(KEEP_FROZEN, AmsWakeAuthorization.decide(reevaluation, true, true, false, 0, false, false));
    }

    @Test public void unmappedOptimizerReasonUsesTheIdentifiedProcessExitPass() {
        for (String source : new String[]{null, "UNKNOWN"}) {
            boolean reevaluation = AmsWakeAuthorization.matchesReevaluation(source, "PROCESS_END", true);
            assertTrue(reevaluation);
            assertFalse(AmsWakeAuthorization.matchesReevaluation(source, "PROCESS_END", false));
            assertFalse(AmsWakeAuthorization.matchesReevaluation(source, "ACTIVITY", true));
            assertEquals(KEEP_FROZEN, AmsWakeAuthorization.decide(reevaluation, true, true, false, 0, false, false));
            assertEquals(RECOVER_TARGET, AmsWakeAuthorization.decide(reevaluation, true, true, true, 0, false, false));
            assertEquals(RECOVER_TARGET, AmsWakeAuthorization.decide(reevaluation, true, true, false, 0, false, true));
        }
        assertFalse(AmsWakeAuthorization.matchesReevaluation("GET_PROVIDER", "PROCESS_END", true));
    }

    @Test public void unknownAllowlistReasonUsesTheIdentifiedPassWithoutGrantingAuthorization() {
        for (String source : new String[]{null, "UNKNOWN"}) {
            boolean matched = AmsWakeAuthorization.matchesReevaluation(source, "ALLOWLIST", true);
            assertTrue(matched);
            assertEquals(KEEP_FROZEN, AmsWakeAuthorization.decide(matched, true, true, false, 0, false, false));
            assertEquals(RECOVER_TARGET, AmsWakeAuthorization.decide(matched, true, true, true, 0, false, false));
            assertFalse(AmsWakeAuthorization.matchesReevaluation(source, "ALLOWLIST", false));
        }
        assertFalse(AmsWakeAuthorization.matchesReevaluation("START_RECEIVER", "ALLOWLIST", true));
    }

    @Test public void autostartOnlyExtendsUnmappedReasonsInExactPassiveVisibilityPasses() {
        for (String pass : new String[]{"ACTIVITY", "UI_VISIBILITY", "OOM_ADJ_FOLLOW_UP"}) {
            for (String reason : new String[]{null, "UNKNOWN"}) {
                assertTrue(AmsWakeAuthorization.isAutostartVisibilityReevaluation(reason, pass, true));
                assertFalse(AmsWakeAuthorization.isAutostartVisibilityReevaluation(reason, pass, false));
            }
            for (String reason : new String[]{"START_RECEIVER", "GET_PROVIDER", "BIND_SERVICE", "PROCESS_END"})
                assertFalse(AmsWakeAuthorization.isAutostartVisibilityReevaluation(reason, pass, true));
        }
        assertFalse(AmsWakeAuthorization.isAutostartVisibilityReevaluation("UNKNOWN", "REMOVE_PROVIDER", true));
        assertFalse(AmsWakeAuthorization.isAutostartVisibilityReevaluation("UNKNOWN", null, true));
    }

    @Test public void otherReevaluationReasonsUseTheSameAuthorization() {
        for (String source : new String[]{"ACTIVITY", "UI_VISIBILITY", "START_RECEIVER",
                "REMOVE_PROVIDER", "ALLOWLIST", "OOM_ADJ_RECONFIGURATION"}) {
            boolean matched = AmsWakeAuthorization.matchesReevaluation(source, source, true);
            assertTrue(source, matched);
            assertEquals(source, KEEP_FROZEN,
                    AmsWakeAuthorization.decide(matched, true, true, false, 0, false, false));
            assertEquals(source, RECOVER_TARGET,
                    AmsWakeAuthorization.decide(matched, true, true, true, -1, false, false));
        }
    }

    @Test public void directDispatchAndUnsupportedNativeContractsStayDistinct() {
        assertFalse(AmsWakeAuthorization.matchesReevaluation("START_RECEIVER", "START_RECEIVER", false));
        assertFalse(AmsWakeAuthorization.matchesReevaluation("GET_PROVIDER", "GET_PROVIDER", true));
        assertFalse(AmsWakeAuthorization.matchesReevaluation("ACTIVITY", "PROCESS_END", true));
        assertEquals(OUTSIDE_REEVALUATION, AmsWakeAuthorization.decide(false, true, true, false, 0, false, false));
        assertEquals(PLATFORM_ONLY, AmsWakeAuthorization.decide(true, false, true, false, 0, false, false));
        assertEquals(PLATFORM_ONLY, AmsWakeAuthorization.decide(true, true, false, false, 0, false, false));
        assertEquals(PLATFORM_ONLY, AmsWakeAuthorization.decide(true, true, true, false, -1, false, false));
        assertEquals(RECOVER_TARGET, AmsWakeAuthorization.decide(true, true, true, false, 0, true, false));
        assertEquals(RECOVER_TARGET, AmsWakeAuthorization.decide(true, true, true, false, 0, false, true));
    }

    @Test public void directBroadcastAuthorizationIsLimitedToTheReceiverUid() {
        assertTrue(AmsWakeAuthorization.isDirectReceiverTarget("START_RECEIVER", 10348, 10348));
        assertFalse(AmsWakeAuthorization.isDirectReceiverTarget("START_RECEIVER", 10348, 10334));
        assertFalse(AmsWakeAuthorization.isDirectReceiverTarget("PROCESS_END", 10348, 10348));
    }
}

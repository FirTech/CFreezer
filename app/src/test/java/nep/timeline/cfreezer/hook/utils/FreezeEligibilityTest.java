package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import nep.timeline.cfreezer.hook.GlobalVars;
import nep.timeline.cfreezer.hook.configs.settings.ApplicationSettings;
import nep.timeline.cfreezer.hook.entity.AppRecord;

public class FreezeEligibilityTest {
    @Before
    public void setUp() {
        GlobalVars.applicationSettings = new ApplicationSettings();
    }

    @Test
    public void controlPackageAndSharedUidAreNeverEligible() {
        FreezeEligibility.Decision decision = FreezeEligibility.evaluate(
                "nep.timeline.cfreezer", 0, 10377, true, false, null,
                new String[]{"nep.timeline.cfreezer", "com.example.shared"});

        assertFalse(decision.eligible());
        assertEquals(FreezeEligibility.Reason.CONTROL_APPLICATION, decision.reason());
    }

    @Test
    public void sharedUidWithControlPackageIsNeverEligible() {
        FreezeEligibility.Decision decision = FreezeEligibility.evaluate(
                "com.example.shared", 0, 10377, false, false, null,
                new String[]{"nep.timeline.cfreezer", "com.example.shared"});

        assertFalse(decision.eligible());
        assertEquals(FreezeEligibility.Reason.CONTROL_APPLICATION, decision.reason());
    }

    @Test
    public void blacklistedOrdinarySystemApplicationIsEligible() {
        FreezeEligibility.Decision decision = FreezeEligibility.evaluate(
                "com.example.system", 0, 10123, true, true, null,
                new String[]{"com.example.system"});

        assertTrue(decision.eligible());
        assertEquals(FreezeEligibility.Reason.ELIGIBLE, decision.reason());
    }

    @Test
    public void hardProtectedSystemUiStaysIneligibleEvenWhenBlacklisted() {
        FreezeEligibility.Decision decision = FreezeEligibility.evaluate(
                "com.android.systemui", 0, 10088, true, true, null,
                new String[]{"com.android.systemui"});

        assertFalse(decision.eligible());
        assertEquals(FreezeEligibility.Reason.HARD_SYSTEM_TARGET, decision.reason());
    }

    @Test
    public void hardProtectedTelephonyStaysIneligibleEvenWhenBlacklisted() {
        FreezeEligibility.Decision decision = FreezeEligibility.evaluate(
                "com.android.phone", 0, 1001, true, true, null,
                new String[]{"com.android.phone"});

        assertFalse(decision.eligible());
        assertEquals(FreezeEligibility.Reason.HARD_SYSTEM_TARGET, decision.reason());
    }

    @Test
    public void blacklistedSharedUidComponentIsEligibleWhenItsOwnPackageIsNotCritical() {
        FreezeEligibility.Decision decision = FreezeEligibility.evaluate(
                "com.android.settings", 0, 1000, true, true, null,
                new String[]{"android", "com.android.settings"});

        assertTrue(decision.eligible());
        assertEquals(FreezeEligibility.Reason.ELIGIBLE, decision.reason());
    }

    @Test
    public void ordinaryPolicyProtectionRemainsIneligible() {
        FreezeEligibility.Decision decision = FreezeEligibility.evaluate(
                "com.example.player", 0, 10123, false, false, "音频", null);

        assertFalse(decision.eligible());
        assertEquals(FreezeEligibility.Reason.POLICY_PROTECTED, decision.reason());
    }

    @Test
    public void blacklistOverridesBuiltInCompatibilityProtectionForMagiskPackage() {
        GlobalVars.applicationSettings.blackSystemApps.add("com.topjohnwu.magisk#0");

        assertEquals(null, AppRecord.protectedReason(
                "com.topjohnwu.magisk", 0, false, false, null));
    }
}

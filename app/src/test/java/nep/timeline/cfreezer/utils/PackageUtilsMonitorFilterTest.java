package nep.timeline.cfreezer.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import nep.timeline.cfreezer.shared.local.AdvancedRuntimePolicy;
import nep.timeline.cfreezer.constant.CommonConstants;

public class PackageUtilsMonitorFilterTest {
    @Test
    public void systemMonitorKeepsActualReasonsAheadOfWaitingAndUntaggedApps() {
        String broadcast = PackageUtils.monitorDisplayReason("BROADCASTING", true, true);
        String accessibility = PackageUtils.monitorDisplayReason("ACCESSIBILITY", true, true);
        String untagged = PackageUtils.monitorDisplayReason("RUNNING", true, true);
        assertEquals("BROADCASTING", broadcast);
        assertEquals("ACCESSIBILITY", accessibility);
        assertNull(untagged);
        assertNull(PackageUtils.monitorDisplayReason("SYSTEM_PROTECTED", true, true));
        assertNull(PackageUtils.monitorDisplayReason("WAITING_FROZEN", true, true));
        assertEquals("RUNNING", PackageUtils.monitorDisplayReason("RUNNING", false, false));
        assertEquals("WAITING_FROZEN", PackageUtils.monitorDisplayReason("WAITING_FROZEN", true, false));
        assertEquals(1, PackageUtils.monitorStateOrder(false, broadcast));
        assertEquals(1, PackageUtils.monitorStateOrder(false, accessibility));
        assertEquals(2, PackageUtils.monitorStateOrder(false, "WAITING_FROZEN"));
        assertEquals(3, PackageUtils.monitorStateOrder(false, untagged));
    }

    @Test
    public void monitorFilterHidesUnmanagedSystemApps() {
        assertTrue(PackageUtils.shouldHideFromMonitorFilter("com.android.providers.calendar", true, false, false, false));
    }

    @Test
    public void monitorFilterAlwaysHidesTheFreezerApplication() {
        assertTrue(PackageUtils.shouldHideFromMonitorFilter(
                CommonConstants.NATIVE_PACKAGE_NAME,
                false,
                true,
                false,
                false
        ));
    }

    @Test
    public void monitorFilterKeepsBlackAndWhiteListedAppsVisible() {
        assertFalse(PackageUtils.shouldHideFromMonitorFilter("com.android.settings", true, false, true, false));
        assertFalse(PackageUtils.shouldHideFromMonitorFilter("com.example.chat", false, true, false, false));
    }

    @Test
    public void monitorFilterKeepsFreezableUserAppsVisible() {
        assertFalse(PackageUtils.shouldHideFromMonitorFilter("com.example.video", false, false, false, false));
    }

    @Test
    public void monitorFilterHidesProtectedAppsUnlessUserConfigured() {
        assertTrue(PackageUtils.shouldHideFromMonitorFilter("android", true, false, false, false));
        assertFalse(PackageUtils.shouldHideFromMonitorFilter("android", true, true, false, false));
    }

    @Test
    public void monitorFilterHidesIgnoredXposedModulesUnlessUserConfigured() {
        // The ignore-xposed switch text promises to hide xposed modules from the application
        // list; the monitor list must match it. Whitelist/blacklist entries stay visible.
        assertTrue(PackageUtils.shouldHideFromMonitorFilter("com.example.module", false, false, false, true));
        assertFalse(PackageUtils.shouldHideFromMonitorFilter("com.example.module", false, true, false, true));
    }

    @Test
    public void monitorFrozenTypeFollowsSelectedFreezeMethod() {
        assertEquals("AUTO", PackageUtils.monitorFrozenType(AdvancedRuntimePolicy.FREEZE_METHOD_AUTO));
        assertEquals("V2", PackageUtils.monitorFrozenType(AdvancedRuntimePolicy.FREEZE_METHOD_V2));
        assertEquals("V1", PackageUtils.monitorFrozenType(AdvancedRuntimePolicy.FREEZE_METHOD_V1));
        assertEquals("SIGSTOP", PackageUtils.monitorFrozenType(AdvancedRuntimePolicy.FREEZE_METHOD_SIGSTOP));
    }

    @Test
    public void monitorFrozenTypeNormalizesUnsupportedFreezeMethod() {
        assertEquals("AUTO", PackageUtils.monitorFrozenType(AdvancedRuntimePolicy.FREEZE_METHOD_API));
        assertEquals("AUTO", PackageUtils.monitorFrozenType(AdvancedRuntimePolicy.FREEZE_METHOD_SIGTSTP));
    }
}

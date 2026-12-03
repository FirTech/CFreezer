package nep.timeline.cfreezer.shared.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.List;
import java.util.Set;

import org.junit.Test;

public class DozeWhitelistRestorePolicyTest {
    @Test
    public void networkWakeApplicationsAreAlwaysRestored() {
        List<String> packages = DozeWhitelistRestorePolicy.plan(Set.of("com.tencent.mm#0"));

        assertEquals(List.of("com.tencent.mm"), packages);
    }

    @Test
    public void nothingConfiguredProducesNothingToRun() {
        assertTrue(DozeWhitelistRestorePolicy.plan(Set.of()).isEmpty());
        assertTrue(DozeWhitelistRestorePolicy.plan(null).isEmpty());
    }

    @Test
    public void mergesDiscoveredClocksWithNetworkWakeApps() {
        assertEquals(List.of("com.clock.app", "com.oem.timer"),
                DozeWhitelistRestorePolicy.plan(Set.of("com.clock.app#10"),
                        List.of("com.clock.app", "com.oem.timer", "bad;name")));
        assertTrue(HardProtectionPolicy.isHardProtectedPackage("com.android.deskclock"));
    }

    @Test
    public void unsafeNamesNeverReachTheShell() {
        List<String> packages = DozeWhitelistRestorePolicy.plan(
                Set.of("com.ok.app#0", "com.ok.app; rm -rf /#0", "1bad.name#0", "nodots#0", " padding#0"));

        assertEquals(List.of("com.ok.app"), packages);
    }

    @Test
    public void userScopedKeysAreReducedToThePackage() {
        assertEquals(Set.of("com.tencent.mm", "com.example.app"),
                DozeWhitelistRestorePolicy.packagesFromKeys(
                        Set.of("com.tencent.mm#0", "com.example.app#10", "#0", "")));
    }

    @Test
    public void packageValidationMatchesTheShellBoundary() {
        assertTrue(DozeWhitelistRestorePolicy.isSafePackageName("com.example.app"));
        assertTrue(DozeWhitelistRestorePolicy.isSafePackageName("com.example_app2"));
        assertFalse(DozeWhitelistRestorePolicy.isSafePackageName("com.example.app -o x"));
        assertFalse(DozeWhitelistRestorePolicy.isSafePackageName(null));
        assertFalse(DozeWhitelistRestorePolicy.isSafePackageName("com."));
        assertFalse(DozeWhitelistRestorePolicy.isSafePackageName(".com"));
    }
}

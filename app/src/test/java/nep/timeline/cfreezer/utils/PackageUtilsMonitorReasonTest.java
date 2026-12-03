package nep.timeline.cfreezer.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.Manifest;
import android.content.pm.PackageInfo;
import android.content.pm.ServiceInfo;

import org.junit.Test;
import org.junit.After;

import java.util.Set;
import java.util.Map;

import nep.timeline.cfreezer.GlobalVars;
import nep.timeline.cfreezer.configs.settings.ApplicationSettings;

public class PackageUtilsMonitorReasonTest {
    @After
    public void tearDown() {
        GlobalVars.applicationSettings = null;
    }

    @Test
    public void forceNoExemptSuppressesMonitorExemptionReason() {
        PackageInfo packageInfo = packageWithService("com.example.accessibility", Manifest.permission.BIND_ACCESSIBILITY_SERVICE);

        assertEquals("ACCESSIBILITY", PackageUtils.monitorNotFrozenReason(packageInfo, Set.of("com.example.accessibility"), null, false));
        assertEquals("RUNNING", PackageUtils.monitorNotFrozenReason(packageInfo, Set.of("com.example.accessibility"), null, true));
    }

    @Test
    public void inputReasonRequiresCurrentInputMethodPackage() {
        PackageInfo packageInfo = packageWithService("com.example.ime", Manifest.permission.BIND_INPUT_METHOD);

        assertEquals("RUNNING", PackageUtils.monitorNotFrozenReason(packageInfo, Set.of(), "com.other.ime", false));
        assertEquals("INPUT", PackageUtils.monitorNotFrozenReason(packageInfo, Set.of(), "com.example.ime", false));
    }

    @Test
    public void vpnDeclarationAloneDoesNotCreateMonitorReason() {
        PackageInfo packageInfo = packageWithService("com.example.vpn", Manifest.permission.BIND_VPN_SERVICE);

        assertEquals("RUNNING", PackageUtils.monitorNotFrozenReason(packageInfo, Set.of("com.example.vpn"), null, false));
    }

    @Test
    public void dynamicCoreReasonIsShownOnlyWhenExemptionsAreAllowed() {
        PackageInfo packageInfo = packageWithService("com.example.music", null);
        Map<String, String> reasons = Map.of("com.example.music#0", "AUDIO");

        assertEquals("AUDIO", PackageUtils.monitorNotFrozenReason(packageInfo, Set.of(), null, false, 0, reasons));
        assertEquals("RUNNING", PackageUtils.monitorNotFrozenReason(packageInfo, Set.of(), null, true, 0, reasons));
    }

    @Test
    public void staleAudioSnapshotCanBeSuppressedByDisabledBackgroundPlaybackPolicy() {
        PackageInfo packageInfo = packageWithService("com.example.music", null);
        Map<String, String> reasons = Map.of("com.example.music#0", "AUDIO");

        String reason = PackageUtils.monitorNotFrozenReason(packageInfo, Set.of(), null, false, 0, reasons);
        assertEquals("AUDIO", reason);
        assertEquals("RUNNING", PackageUtils.suppressDisabledDynamicReason(reason, true, false, false));
        assertEquals("AUDIO", PackageUtils.suppressDisabledDynamicReason(reason, false, false, false));
    }

    @Test
    public void disabledPoliciesSuppressOnlyTheirOwnStaleDynamicReason() {
        assertEquals("RUNNING", PackageUtils.suppressDisabledDynamicReason("LOCATION", false, true, false));
        assertEquals("RUNNING", PackageUtils.suppressDisabledDynamicReason("RECORDING", false, false, true));
        // The freeze path defers on the live foreground-service state alone
        // (CFreezerService.shouldDeferForegroundServiceForFreeze consults the per-application
        // background level only), so a service exemption the hook actually applied must
        // never be rewritten into RUNNING here.
        assertEquals("FORE_GROUND", PackageUtils.suppressDisabledDynamicReason("FORE_GROUND", false, false, false));
        assertEquals("BROADCASTING", PackageUtils.suppressDisabledDynamicReason("BROADCASTING", true, true, true));
        assertEquals("VPN", PackageUtils.suppressDisabledDynamicReason("VPN", true, true, true));
    }

    @Test
    public void forceFreezeStrategyIsAlsoTreatedAsNoExemptPolicy() {
        GlobalVars.applicationSettings = new ApplicationSettings();
        GlobalVars.applicationSettings.backgroundLevelApps.put("com.example.force#0", 1);

        assertTrue(PackageUtils.isForceNoExemptPolicy("com.example.force#0"));
    }

    private static PackageInfo packageWithService(String packageName, String permission) {
        PackageInfo packageInfo = new PackageInfo();
        packageInfo.packageName = packageName;
        ServiceInfo serviceInfo = new ServiceInfo();
        serviceInfo.packageName = packageName;
        serviceInfo.permission = permission;
        packageInfo.services = new ServiceInfo[]{serviceInfo};
        return packageInfo;
    }
}

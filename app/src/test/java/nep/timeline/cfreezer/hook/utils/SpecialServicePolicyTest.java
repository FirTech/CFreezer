package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.Manifest;
import android.content.pm.PackageInfo;
import android.content.pm.ServiceInfo;

import org.junit.Test;

import java.util.Set;

public class SpecialServicePolicyTest {
    @Test
    public void protectionCacheExpiresAfterItsTtl() {
        assertTrue(SpecialServicePolicy.isCacheFresh(10_000L, 14_999L));
        assertFalse(SpecialServicePolicy.isCacheFresh(10_000L, 15_000L));
    }

    @Test
    public void declaredVpnServiceAloneDoesNotCreateProtectionReason() {
        assertNull(SpecialServicePolicy.protectionReason(
                packageWithService("com.example.vpn", Manifest.permission.BIND_VPN_SERVICE),
                Set.of("com.example.vpn")
        ));
    }

    @Test
    public void declaredInputMethodServiceAloneDoesNotCreateProtectionReason() {
        assertNull(SpecialServicePolicy.protectionReason(
                packageWithService("com.example.ime", Manifest.permission.BIND_INPUT_METHOD),
                Set.of("com.example.ime")
        ));
    }

    @Test
    public void accessibilityServiceRequiresEnabledPackage() {
        PackageInfo packageInfo = packageWithService("com.example.accessibility", Manifest.permission.BIND_ACCESSIBILITY_SERVICE);

        assertNull(SpecialServicePolicy.protectionReason(packageInfo, Set.of()));
        assertEquals("无障碍", SpecialServicePolicy.protectionReason(packageInfo, Set.of("com.example.accessibility")));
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

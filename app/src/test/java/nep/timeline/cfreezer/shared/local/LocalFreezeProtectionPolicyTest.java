package nep.timeline.cfreezer.shared.local;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/**
 * The 2026-10-12 stuck-splash incident: the local freeze path froze ETA (enabled accessibility
 * service) and the active input method because it never applied the core's dynamic protection.
 * These cases pin the parity rules, including the forceNoExempt override the core also honours.
 */
public class LocalFreezeProtectionPolicyTest {
    @Test
    public void activeInputMethodIsProtected() {
        assertEquals("输入法", LocalFreezeProtectionPolicy.protectedReason(true, false, false));
    }

    @Test
    public void enabledAccessibilityServiceIsProtected() {
        assertEquals("无障碍", LocalFreezeProtectionPolicy.protectedReason(false, true, false));
    }

    @Test
    public void inputMethodReasonWinsWhenBothApply() {
        assertEquals("输入法", LocalFreezeProtectionPolicy.protectedReason(true, true, false));
    }

    @Test
    public void ordinaryApplicationIsNotProtected() {
        assertNull(LocalFreezeProtectionPolicy.protectedReason(false, false, false));
    }

    @Test
    public void forceNoExemptBypassesDynamicProtection() {
        assertNull(LocalFreezeProtectionPolicy.protectedReason(true, false, true));
        assertNull(LocalFreezeProtectionPolicy.protectedReason(false, true, true));
        assertNull(LocalFreezeProtectionPolicy.protectedReason(true, true, true));
    }
}

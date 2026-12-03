package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

public class ScreenOffForegroundPolicyTest {
    @Before
    public void setUp() {
        ScreenOffForegroundPolicy.resetForTests();
    }

    @Test
    public void keepsLastForegroundAppWhileScreenIsOff() {
        ScreenOffForegroundPolicy.recordForegroundApp("com.example.last", 0);

        ScreenOffForegroundPolicy.AppKey kept = ScreenOffForegroundPolicy.update(false, false, true, 1_000L);

        assertEquals("com.example.last", kept.packageName);
        assertTrue(ScreenOffForegroundPolicy.shouldKeepForeground("com.example.last", 0));
        assertFalse(ScreenOffForegroundPolicy.shouldKeepForeground("com.example.other", 0));
    }

    @Test
    public void releasesKeptAppWhenScreenTurnsOn() {
        ScreenOffForegroundPolicy.recordForegroundApp("com.example.last", 10);
        ScreenOffForegroundPolicy.update(false, false, true, 1_000L);

        ScreenOffForegroundPolicy.AppKey released = ScreenOffForegroundPolicy.update(true, false, true, 2_000L);

        assertEquals("com.example.last", released.packageName);
        assertEquals(10, released.userId);
        assertFalse(ScreenOffForegroundPolicy.shouldKeepForeground("com.example.last", 10));
    }

    @Test
    public void screenOffIsRecordedWithRetentionDisabledAndDuplicatesDoNotExtendGrace() {
        ScreenOffForegroundPolicy.recordForegroundApp("com.example.last", 0);
        ScreenOffForegroundPolicy.update(false, false, false, 1_000L);
        ScreenOffForegroundPolicy.update(false, false, false, 5_000L);
        assertFalse(ScreenOffForegroundPolicy.isScreenOn());
        assertFalse(ScreenOffForegroundPolicy.shouldKeepForeground("com.example.last", 0));
        assertEquals(4_000L, ScreenOffForegroundPolicy.remainingGraceMs(5_000L));
        ScreenOffForegroundPolicy.update(true, false, false, 6_000L);
        assertEquals(0L, ScreenOffForegroundPolicy.remainingGraceMs(6_000L));
    }

    @Test
    public void visibleExternalDisplayKeepsTheWindowPathAvailable() {
        ScreenOffForegroundPolicy.update(false, true, false, 1_000L);
        assertTrue(ScreenOffForegroundPolicy.isScreenOn());
        assertEquals(0L, ScreenOffForegroundPolicy.remainingGraceMs(1_000L));
    }

    @Test
    public void ignoresMissingForegroundApp() {
        assertNull(ScreenOffForegroundPolicy.update(false, false, true, 1_000L));
        assertFalse(ScreenOffForegroundPolicy.shouldKeepForeground("com.example.last", 0));
    }
}

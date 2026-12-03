package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class AutofillSessionRegistryTest {
    @Before
    @After
    public void clear() {
        AutofillSessionRegistry.clear();
    }

    @Test
    public void firstSessionReportsThatTheProviderMustBeThawed() {
        assertTrue(AutofillSessionRegistry.start(0, 7, "com.example.autofill"));
        assertTrue(AutofillSessionRegistry.hasActiveSession("com.example.autofill", 0));
    }

    @Test
    public void secondConcurrentSessionDoesNotReportAgain() {
        AutofillSessionRegistry.start(0, 7, "com.example.autofill");
        assertFalse(AutofillSessionRegistry.start(0, 8, "com.example.autofill"));
        assertEquals(2, AutofillSessionRegistry.sessionCount());
    }

    @Test
    public void endingOneOfTwoSessionsKeepsTheProviderExempt() {
        AutofillSessionRegistry.start(0, 7, "com.example.autofill");
        AutofillSessionRegistry.start(0, 8, "com.example.autofill");

        assertNull(AutofillSessionRegistry.end(0, 7));
        assertTrue(AutofillSessionRegistry.hasActiveSession("com.example.autofill", 0));
    }

    @Test
    public void endingTheLastSessionReleasesTheProvider() {
        AutofillSessionRegistry.start(0, 7, "com.example.autofill");

        assertEquals("com.example.autofill", AutofillSessionRegistry.end(0, 7));
        assertFalse(AutofillSessionRegistry.hasActiveSession("com.example.autofill", 0));
    }

    @Test
    public void endingAnUnknownSessionIsIgnored() {
        assertNull(AutofillSessionRegistry.end(0, 99));
    }

    @Test
    public void sessionsAreScopedToTheirUser() {
        AutofillSessionRegistry.start(0, 7, "com.example.autofill");

        assertFalse(AutofillSessionRegistry.hasActiveSession("com.example.autofill", 10));
    }

    @Test
    public void providerSwitchReplacesTheSessionOwner() {
        AutofillSessionRegistry.start(0, 7, "com.example.old");

        AutofillSessionRegistry.start(0, 7, "com.example.new");

        assertFalse(AutofillSessionRegistry.hasActiveSession("com.example.old", 0));
        assertTrue(AutofillSessionRegistry.hasActiveSession("com.example.new", 0));
    }

    @Test
    public void removeAllForPackageDropsEverySessionOfThatProvider() {
        AutofillSessionRegistry.start(0, 7, "com.example.autofill");
        AutofillSessionRegistry.start(0, 8, "com.example.autofill");
        AutofillSessionRegistry.start(0, 9, "com.example.other");

        AutofillSessionRegistry.removeAllForPackage("com.example.autofill", 0);

        assertFalse(AutofillSessionRegistry.hasActiveSession("com.example.autofill", 0));
        assertTrue(AutofillSessionRegistry.hasActiveSession("com.example.other", 0));
    }

    @Test
    public void blankPackageIsNotTracked() {
        assertFalse(AutofillSessionRegistry.start(0, 7, ""));
        assertEquals(0, AutofillSessionRegistry.sessionCount());
    }
}

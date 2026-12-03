package nep.timeline.cfreezer.ui.page;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class HomeAppIdentityResolverTest {
    @Test
    public void displayLabelStripsTheUserIdSuffix() {
        assertEquals("com.tencent.mm", HomeAppIdentityResolver.displayLabel("com.tencent.mm#0"));
        assertEquals("com.tencent.mm", HomeAppIdentityResolver.displayLabel("com.tencent.mm#10"));
        assertEquals("com.tencent.mm", HomeAppIdentityResolver.displayLabel("com.tencent.mm"));
        assertEquals("", HomeAppIdentityResolver.displayLabel(""));
        assertEquals("", HomeAppIdentityResolver.displayLabel(null));
    }

    @Test
    public void displayLabelKeepsPackageNamesThatContainAHash() {
        // The separator is the LAST hash, so a package name that legitimately contains one survives.
        assertEquals("com.a#b", HomeAppIdentityResolver.displayLabel("com.a#b#0"));
    }

    @Test
    public void parseUserIdReadsTheSuffix() {
        assertEquals(0, HomeAppIdentityResolver.parseUserId("com.a#0"));
        assertEquals(10, HomeAppIdentityResolver.parseUserId("com.a#10"));
        assertEquals(999, HomeAppIdentityResolver.parseUserId("com.a#999"));
    }

    @Test
    public void parseUserIdFallsBackToZeroForMalformedKeys() {
        assertEquals(0, HomeAppIdentityResolver.parseUserId("com.a"));
        assertEquals(0, HomeAppIdentityResolver.parseUserId("com.a#"));
        assertEquals(0, HomeAppIdentityResolver.parseUserId("com.a#abc"));
        assertEquals(0, HomeAppIdentityResolver.parseUserId(null));
    }

    @Test
    public void resolveWithoutAContextIsSafe() {
        HomeAppIdentityResolver.Resolved resolved = HomeAppIdentityResolver.resolve(null, "com.a#0");

        assertEquals("", resolved.label);
        assertEquals(false, resolved.hasIcon());
    }

    @Test
    public void resolveWithoutAKeyIsSafe() {
        assertEquals("", HomeAppIdentityResolver.resolve(null, null).label);
        assertEquals("", HomeAppIdentityResolver.resolve(null, "").label);
    }
}

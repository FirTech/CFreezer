package nep.timeline.cfreezer.utils;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class VersionUtilsTest {
    @Test
    public void mapsTheSupportedAndroid10Through17Range() {
        assertEquals("10", VersionUtils.getAndroidVersion(29, "10"));
        assertEquals("12.1", VersionUtils.getAndroidVersion(32, "12L"));
        assertEquals("16", VersionUtils.getAndroidVersion(36, "16"));
        assertEquals("17", VersionUtils.getAndroidVersion(37, "17"));
    }

    @Test
    public void keepsUnknownFutureVersionsExplicit() {
        assertEquals("18 (unsupported)", VersionUtils.getAndroidVersion(38, "18"));
    }
}

package nep.timeline.cfreezer.shared.util;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AppLabelFallbackPolicyTest {
    @Test
    public void realLabelIsUsable() {
        assertTrue(AppLabelFallbackPolicy.isUsable("微信", "com.tencent.mm", "com.tencent.mm.App"));
    }

    @Test
    public void packageNameFallbackIsRejected() {
        assertFalse(AppLabelFallbackPolicy.isUsable(
                "com.tencent.mm", "com.tencent.mm", "com.tencent.mm.App"));
    }

    @Test
    public void applicationClassNameFallbackIsRejected() {
        // ApplicationInfo.loadLabel() returns ApplicationInfo.name when the APK declares no label.
        assertFalse(AppLabelFallbackPolicy.isUsable(
                "org.chenglan.browser.BrowserApplication",
                "org.chenglan.browser",
                "org.chenglan.browser.BrowserApplication"));
    }

    @Test
    public void blankLabelIsRejected() {
        assertFalse(AppLabelFallbackPolicy.isUsable("   ", "com.example.app", null));
    }

    @Test
    public void nullLabelIsRejected() {
        assertFalse(AppLabelFallbackPolicy.isUsable(null, "com.example.app", null));
    }

    @Test
    public void labelIsTrimmedBeforeComparison() {
        assertFalse(AppLabelFallbackPolicy.isUsable(
                " com.example.app ", "com.example.app", null));
        assertTrue(AppLabelFallbackPolicy.isUsable(" 微信 ", "com.tencent.mm", null));
    }

    @Test
    public void missingClassOrPackageNameDoesNotRejectARealLabel() {
        assertTrue(AppLabelFallbackPolicy.isUsable("相机", null, null));
        assertTrue(AppLabelFallbackPolicy.isUsable("相机", "com.example.camera", null));
    }
}

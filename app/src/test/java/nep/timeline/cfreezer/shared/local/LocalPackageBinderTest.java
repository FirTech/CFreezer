package nep.timeline.cfreezer.shared.local;

import static org.junit.Assert.assertEquals;

import java.util.List;
import java.util.Set;

import org.junit.Test;

public class LocalPackageBinderTest {
    @Test
    public void xspaceCatalogListsOnlyActualLauncherPackages() {
        assertEquals(Set.of("com.tencent.mobileqq"), LocalPackageBinder.parseProfilePackages(List.of(
                "1 activities found:",
                "com.tencent.mobileqq/.activity.SplashActivity",
                "com.tencent.mobileqq/com.tencent.mobileqq.HomeActivity",
                "package:com.scene.permanent"), true));
    }

    @Test
    public void otherProfilesKeepInstalledPackagesWithoutLaunchers() {
        assertEquals(Set.of("com.example.service", "com.example.launcher"),
                LocalPackageBinder.parseProfilePackages(List.of("package:com.example.service",
                        "package:com.example.launcher", "2 activities found:"), false));
    }
}

package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class ActivityLaunchTargetResolverTest {
    @Test
    public void directAppThreadUsesLiveBinderUidWhenRequestUidsAreUnresolved() {
        assertEquals(10386, ActivityLaunchTargetResolver.directCallerUid(-1, -1, 10386, true));
        assertEquals(10386, ActivityLaunchTargetResolver.directCallerUid(-1, 10386, 10386, true));
        assertEquals(-1, ActivityLaunchTargetResolver.directCallerUid(-1, 10386, 1000, true));
        assertEquals(-1, ActivityLaunchTargetResolver.directCallerUid(-1, -1, 10386, false));
        assertEquals(-1, ActivityLaunchTargetResolver.directCallerUid(10386, 1000, 1000, true));
    }

    @Test
    public void prefersResolvedActivityPackage() {
        assertEquals(
                "com.example.resolved",
                ActivityLaunchTargetResolver.packageName(
                        "com.example.component",
                        "com.example.intent",
                        "com.example.resolved"
                )
        );
    }

    @Test
    public void fallsBackToExplicitComponentThenIntentPackage() {
        assertEquals("com.example.component", ActivityLaunchTargetResolver.packageName("com.example.component", "com.example.intent", null));
        assertEquals("com.example.intent", ActivityLaunchTargetResolver.packageName(null, "com.example.intent", null));
        assertNull(ActivityLaunchTargetResolver.packageName(null, null, null));
    }

    @Test
    public void usesCurrentUserOnlyWhenTheLaunchRequestHasNoUser() {
        assertEquals(10, ActivityLaunchTargetResolver.userId(10, 0));
        assertEquals(0, ActivityLaunchTargetResolver.userId(-1, 0));
    }
}

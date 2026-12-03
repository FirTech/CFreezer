package nep.timeline.cfreezer.utils;

import static org.junit.Assert.assertEquals;

import org.junit.Before;
import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;

public class PackageUtilsMonitorStateTest {
    @Before
    public void clearCache() {
        PackageUtils.clearMonitorStateCacheForTests();
    }

    @Test
    public void preservesLastKnownRssForTransientZeroSnapshot() {
        Map<String, PackageUtils.RunningAppState> initial = new LinkedHashMap<>();
        initial.put("com.example.player:0", new PackageUtils.RunningAppState(
                "com.example.player", 0, 2, 1, 131_072L
        ));
        PackageUtils.stabilizeMonitorStates(initial);

        Map<String, PackageUtils.RunningAppState> transientSnapshot = new LinkedHashMap<>();
        transientSnapshot.put("com.example.player:0", new PackageUtils.RunningAppState(
                "com.example.player", 0, 2, 1, 0L
        ));

        Map<String, PackageUtils.RunningAppState> stabilized = PackageUtils.stabilizeMonitorStates(transientSnapshot);

        assertEquals(131_072L, stabilized.get("com.example.player:0").rssKb);
    }

    @Test
    public void doesNotKeepProcessesThatAreAbsentFromNewSnapshot() {
        Map<String, PackageUtils.RunningAppState> initial = new LinkedHashMap<>();
        initial.put("com.example.player:0", new PackageUtils.RunningAppState(
                "com.example.player", 0, 1, 0, 65_536L
        ));
        PackageUtils.stabilizeMonitorStates(initial);

        assertEquals(0, PackageUtils.stabilizeMonitorStates(new LinkedHashMap<>()).size());
    }

    @Test
    public void parsesTheVerifiedFreezeMethodFromTheExtendedSnapshot() {
        PackageUtils.RunningAppState state = PackageUtils.RunningAppState.parse(
                "com.example.player:0:10123:2:2:131072:SIGSTOP"
        );

        assertEquals("SIGSTOP", state.frozenType);
    }
}

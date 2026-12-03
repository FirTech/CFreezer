package nep.timeline.cfreezer.ui.page;

import org.junit.Test;
import org.junit.After;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

import nep.timeline.cfreezer.shared.binders.DataInterface;

import static org.junit.Assert.assertEquals;

public class InfoPageDataLoaderTest {
    @After
    public void tearDown() {
        InfoPageDataLoader.resetCacheForTests();
    }

    @Test
    public void loadsHomeStatusAsOneSafeSnapshot() {
        Map<String, String> values = new HashMap<>();
        values.put("Version", "3.1-test");
        values.put("Re_Kernel_Status", "Available");
        values.put("Nk_Binder_Status", "IDLE");
        values.put("WARNING_COUNT", "2");
        values.put("ERROR_COUNT", "1");
        values.put("Tombstone_Xposed_Status", "Active");
        values.put("Tombstone_Root_Status", "Available");
        values.put("Tombstone_Config_Status", "Ready: /data/misc/CFreezer");
        values.put("Tombstone_ReKernel_Status", "Unavailable");
        values.put("Tombstone_Cgroup_Freeze_Status", "Available");
        values.put("Tombstone_Last_Error", "None");

        InfoPageDataLoader.Snapshot snapshot = InfoPageDataLoader.load(fakeBinder(values));

        assertEquals("3.1-test", snapshot.getVersion());
        assertEquals(2, snapshot.getWarningCount());
        assertEquals(1, snapshot.getErrorCount());
        assertEquals("Available", snapshot.getTombstone().getRootStatus());
    }

    @Test
    public void convertsRemoteFailuresToFallbackValues() {
        InfoPageDataLoader.Snapshot snapshot = InfoPageDataLoader.load(fakeBinder(null));

        assertEquals("Unknown", snapshot.getVersion());
        assertEquals(0, snapshot.getWarningCount());
        assertEquals(0, snapshot.getErrorCount());
        assertEquals("Unavailable", snapshot.getTombstone().getRootStatus());
    }

    @Test
    public void retainsLastSuccessfulSnapshotAcrossTransientBinderFailure() {
        Map<String, String> values = new HashMap<>();
        values.put("Version", "3.1-test");
        values.put("Tombstone_Xposed_Status", "Active");
        values.put("Tombstone_Root_Status", "Available");

        InfoPageDataLoader.load(fakeBinder(values));
        InfoPageDataLoader.load(fakeBinder(null));

        InfoPageDataLoader.Snapshot cached = InfoPageDataLoader.cached();

        assertEquals("3.1-test", cached.getVersion());
        assertEquals("Active", cached.getTombstone().getXposedStatus());
        assertEquals("Available", cached.getTombstone().getRootStatus());
    }

    private static DataInterface fakeBinder(Map<String, String> values) {
        return (DataInterface) Proxy.newProxyInstance(
                DataInterface.class.getClassLoader(),
                new Class<?>[]{DataInterface.class},
                (proxy, method, args) -> {
                    if ("get".equals(method.getName())) {
                        if (values == null) {
                            throw new RuntimeException("binder unavailable");
                        }
                        return values.get(args[0]);
                    }
                    if ("asBinder".equals(method.getName())) {
                        return null;
                    }
                    return null;
                }
        );
    }
}

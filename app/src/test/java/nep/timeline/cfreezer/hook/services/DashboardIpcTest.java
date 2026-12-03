package nep.timeline.cfreezer.hook.services;

import org.junit.Test;
import java.lang.reflect.*;
import java.util.*;
import nep.timeline.cfreezer.shared.util.DashboardSnapshot;
import nep.timeline.cfreezer.shared.binders.ApplicationInterface;
import static org.junit.Assert.*;

public class DashboardIpcTest {
    private Object summary(Map<String, String> reasons) throws Exception {
        Method method = SystemMonitorSnapshot.class.getDeclaredMethod("dashboardSummary", Map.class);
        method.setAccessible(true);
        return method.invoke(null, reasons);
    }

    private void process(int pid, String pkg, int user, boolean frozen) throws Exception {
        Class<?> entry = Class.forName(SystemMonitorSnapshot.class.getName() + "$Entry");
        Constructor<?> ctor = entry.getDeclaredConstructor(int.class, int.class, int.class,
                String.class, boolean.class, String.class, int.class, long.class, entry);
        ctor.setAccessible(true);
        Field field = SystemMonitorSnapshot.class.getDeclaredField("PROCESSES");
        field.setAccessible(true);
        ((Map<Integer, Object>) field.get(null)).put(pid, ctor.newInstance(pid, 10001 + user * 100000,
                user, pkg, frozen, "V2", pid,
                nep.timeline.cfreezer.hook.utils.ProcessIdentity.UNKNOWN, null));
    }

    private void clear() throws Exception {
        Field field = SystemMonitorSnapshot.class.getDeclaredField("PROCESSES");
        field.setAccessible(true);
        ((Map<?, ?>) field.get(null)).clear();
    }

    private long count(Object value, String name) throws Exception {
        return ((Number) value.getClass().getField(name).get(value)).longValue();
    }

    @Test public void partialFreezeAndUsersAreProjectedWithoutProbingFakePids() throws Exception {
        clear();
        try {
            process(2000000001, "com.example.app", 0, true);
            process(2000000002, "com.example.app", 0, false);
            process(2000000003, "com.example.app", 10, true);
            process(2000000004, "com.other.app", 0, false);
            Object result = summary(Map.of("com.example.app#0", "AUDIO", "com.example.app#10", "VISIBLE"));
            assertEquals(3, count(result, "applications"));
            assertEquals(1, count(result, "frozenApplications"));
            assertEquals(4, count(result, "processes"));
            assertEquals(2, count(result, "frozenProcesses"));
            Map<?, ?> reasons = (Map<?, ?>) result.getClass().getField("activeReasons").get(result);
            assertEquals(Map.of("com.example.app#0", "AUDIO", "com.other.app#0", "UNKNOWN"), reasons);
            for (Field f : result.getClass().getFields()) assertFalse(f.getName().toLowerCase().contains("rss"));
            DashboardSnapshot.Snapshot base = new DashboardSnapshot.Ledger("boot", "session", new DashboardSnapshot.Clock() {
                public long wallTimeMs() { return 1000; }
                public long elapsedRealtimeMs() { return 10; }
            }).snapshot();
            Method attach = base.getClass().getMethod("withRuntime", result.getClass());
            DashboardSnapshot.Snapshot decoded = DashboardSnapshot.decode(DashboardSnapshot.encode(
                    (DashboardSnapshot.Snapshot) attach.invoke(base, result)));
            assertNotNull(decoded);
            assertEquals(4, count(decoded.getClass().getField("runtime").get(decoded), "processes"));
            assertNotNull(DashboardSnapshot.decode(DashboardSnapshot.encode(base)));
        } finally { clear(); }
    }

    @Test public void whitelistIsUserScopedAndBoundedReasonsDoNotBoundTotals() throws Exception {
        clear();
        nep.timeline.cfreezer.hook.configs.settings.ApplicationSettings previous = nep.timeline.cfreezer.hook.GlobalVars.applicationSettings;
        try {
            nep.timeline.cfreezer.hook.GlobalVars.applicationSettings = new nep.timeline.cfreezer.hook.configs.settings.ApplicationSettings();
            nep.timeline.cfreezer.hook.GlobalVars.applicationSettings.whiteApps = Set.of("com.example.app#10");
            process(101, "com.example.app", 0, false);
            process(102, "com.example.app", 10, false);
            for (int i = 0; i < 40; i++) process(103 + i, "com.other.app" + i, 0, false);
            DashboardSnapshot.RuntimeSummary value = (DashboardSnapshot.RuntimeSummary) summary(Map.of());
            assertEquals(42, value.applications);
            assertEquals(42, value.processes);
            assertEquals(32, value.activeReasons.size());
            assertEquals("UNKNOWN", value.activeReasons.get("com.example.app#0"));
            assertEquals("WHITELIST", value.activeReasons.get("com.example.app#10"));
        } finally {
            nep.timeline.cfreezer.hook.GlobalVars.applicationSettings = previous;
            clear();
        }
    }

    @Test public void emptySummaryAndAppendedTransaction() throws Exception {
        clear();
        assertEquals(0, count(summary(Collections.emptyMap()), "applications"));
        assertEquals(String.class, ApplicationInterface.class.getMethod("getDashboardSnapshot").getReturnType());
        Class<?> stub = ApplicationInterface.Stub.class;
        for (int i = 0; i < 3; i++) {
            Field f = stub.getDeclaredField(new String[] {"TRANSACTION_getRunningApplication", "TRANSACTION_getRunningApplicationState", "TRANSACTION_getDashboardSnapshot"}[i]);
            f.setAccessible(true);
            assertEquals(i + 1, f.getInt(null));
        }
    }
}

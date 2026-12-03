package nep.timeline.cfreezer.shared.local;

import android.content.SharedPreferences;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.After;
import org.junit.Test;
import static org.junit.Assert.*;

public class StandbyTakeoverTest {
    private final Map<String, String> journal = new HashMap<>();
    private final StandbyTakeover.Entry entry = new StandbyTakeover.Entry(
            "com.test.music", 10, StandbyTakeover.Field.RUN_IN_BACKGROUND);
    private String mode = "allow";
    private boolean ignoreRestore;
    private int writes;

    // Only the disk-like commit boundary matters to this test. Re-open preferences on each pass.
    private SharedPreferences preferences() {
        return (SharedPreferences) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{SharedPreferences.class}, (obj, method, args) -> switch (method.getName()) {
                    case "getAll" -> new HashMap<>(journal);
                    case "getString" -> journal.getOrDefault(args[0], (String) args[1]);
                    case "edit" -> editor();
                    default -> throw new AssertionError(method);
                });
    }

    private SharedPreferences.Editor editor() {
        Map<String, String> pending = new HashMap<>();
        return (SharedPreferences.Editor) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{SharedPreferences.Editor.class}, (obj, method, args) -> switch (method.getName()) {
                    case "putString" -> { pending.put((String) args[0], (String) args[1]); yield obj; }
                    case "remove" -> { pending.put((String) args[0], null); yield obj; }
                    case "commit" -> {
                        pending.forEach((k, v) -> { if (v == null) journal.remove(k); else journal.put(k, v); });
                        yield true;
                    }
                    default -> throw new AssertionError(method);
                });
    }

    private void connect() {
        OperationLogger.setSinkForTests((level, message) -> {});
        RootCommandExecutor.setBackendForTests(new RootCommandExecutor.Backend() {
            public boolean isRoot() { return true; }
            public long elapsedRealtime() { return 1000; }
            public RootCommandExecutor.Result run(String... commands) {
                String cmd = commands[0];
                String line = "";
                if (cmd.equals("cmd deviceidle whitelist")) line = "system,android,1000";
                else if (cmd.equals(entry.command(null))) line = "RUN_IN_BACKGROUND: " + mode;
                else {
                    assertTrue("baseline committed before first mutation", journal.containsKey(entry.key()));
                    assertTrue(cmd.startsWith("cmd appops set --user 10 com.test.music RUN_IN_BACKGROUND "));
                    writes++;
                    if (!ignoreRestore) mode = cmd.substring(cmd.lastIndexOf(' ') + 1);
                }
                return new RootCommandExecutor.Result(true, List.of(line), List.of());
            }
        });
    }

    @After public void reset() {
        RootCommandExecutor.setBackendForTests(null);
        OperationLogger.setSinkForTests(null);
    }

    @Test public void restartAndRetryRestoreOnlyAfterReadback() {
        connect();
        StandbyTakeover.reconcile(preferences(), Set.of(entry));
        StandbyTakeover.reconcile(preferences(), Set.of(entry));
        assertEquals(1, writes);
        assertEquals("allow", journal.get(entry.key()));
        ignoreRestore = true;
        StandbyTakeover.reconcile(preferences(), Set.of());
        assertEquals("allow", journal.get(entry.key()));
        ignoreRestore = false;
        StandbyTakeover.reconcile(preferences(), Set.of());
        assertEquals("allow", mode);
        assertTrue(journal.isEmpty());
    }

    @Test public void preexistingRestrictionAndExternalChangeBelongToTheirOwner() {
        connect();
        mode = "ignore";
        StandbyTakeover.reconcile(preferences(), Set.of(entry));
        assertTrue(journal.isEmpty());
        mode = "foreground";
        StandbyTakeover.reconcile(preferences(), Set.of(entry));
        assertEquals("foreground", journal.get(entry.key()));
        mode = "deny";
        StandbyTakeover.reconcile(preferences(), Set.of());
        assertEquals("deny", mode);
        assertEquals(1, writes);
        assertTrue(journal.isEmpty());
    }

    @Test public void unreadableAppOpsAndUnsafeKeysAreSkipped() {
        assertNull(StandbyTakeover.parseValue(entry.field(), List.of("Error: unknown operation")));
        assertNull(StandbyTakeover.parseValue(entry.field(), List.of("Uid mode: RUN_IN_BACKGROUND: ignore")));
        assertNull(StandbyTakeover.parseValue(entry.field(), List.of("No operations.")));
        assertEquals("allow", StandbyTakeover.parseValue(entry.field(), List.of("No operations.", "Default mode: allow")));
        assertNull(StandbyTakeover.Entry.parse("com.test#-1#BUCKET"));
        assertNull(StandbyTakeover.Entry.parse("com.test;id#0#BUCKET"));
    }
}

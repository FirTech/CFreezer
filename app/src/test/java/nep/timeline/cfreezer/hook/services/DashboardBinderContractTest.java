package nep.timeline.cfreezer.hook.services;

import org.junit.Test;
import java.net.URLClassLoader;
import java.nio.file.*;
import java.util.*;
import static org.junit.Assert.*;

public class DashboardBinderContractTest {
    @Test public void actualProxyDispatchAndManagerGateWithPureJavaParcelBoundary() throws Exception {
        Path root = Files.createTempDirectory("dashboard-binder-test");
        try {
            Map<String, String> sources = new LinkedHashMap<>();
            sources.put("android/os/IInterface.java", "package android.os; public interface IInterface { IBinder asBinder(); }");
            sources.put("android/os/RemoteException.java", "package android.os; public class RemoteException extends Exception { }");
            sources.put("android/os/IBinder.java", """
                package android.os;
                public interface IBinder {
                    int FIRST_CALL_TRANSACTION=1, LAST_CALL_TRANSACTION=16777215, INTERFACE_TRANSACTION=1598968902;
                    IInterface queryLocalInterface(String name);
                    boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException;
                }
                """);
            sources.put("android/os/Binder.java", """
                package android.os;
                public class Binder implements IBinder {
                    public static int getCallingUid() { return 10001; }
                    public void attachInterface(IInterface i, String name) { }
                    public IInterface queryLocalInterface(String name) { return null; }
                    public IBinder asBinder() { return this; }
                    public boolean transact(int c, Parcel d, Parcel r, int f) throws RemoteException { return onTransact(c,d,r,f); }
                    public boolean onTransact(int c, Parcel d, Parcel r, int f) throws RemoteException { return false; }
                }
                """);
            sources.put("android/os/Parcel.java", """
                package android.os;
                public class Parcel {
                    java.util.List<Object> values = new java.util.ArrayList<>(); int pos;
                    public static int recycled;
                    public static Parcel obtain() { return new Parcel(); }
                    public void writeInterfaceToken(String s) { values.add(s); }
                    public void enforceInterface(String s) { if (!s.equals(values.get(pos++))) throw new SecurityException(); }
                    public void writeNoException() { values.add(0); }
                    public void readException() { if (!Integer.valueOf(0).equals(values.get(pos++))) throw new SecurityException(); }
                    public void writeString(String s) { values.add(s); }
                    public String readString() { return (String) values.get(pos++); }
                    public void writeStringList(java.util.List<String> list) { values.add(list); }
                    public java.util.ArrayList<String> createStringArrayList() { return new java.util.ArrayList<>((java.util.List<String>)values.get(pos++)); }
                    public void recycle() { recycled++; }
                }
                """);
            sources.put("android/net/Uri.java", "package android.net; public class Uri { public static Uri parse(String s) { return new Uri(); } }");
            sources.put("android/os/Bundle.java", "package android.os; public class Bundle { public void putBinder(String s, IBinder b) { } }");
            sources.put("android/content/Context.java", "package android.content; public class Context { public Context getContentResolver() {return this;} public void call(android.net.Uri u,String a,String b,android.os.Bundle e) {} }");
            sources.put("nep/timeline/cfreezer/hook/log/Log.java", "package nep.timeline.cfreezer.hook.log; public class Log { public static void w(String m) { } }");
            sources.put("nep/timeline/cfreezer/hook/threads/Handlers.java", """
                package nep.timeline.cfreezer.hook.threads;
                public class Handlers {
                    public static final Scheduler binder = new Scheduler();
                    public static class Scheduler {
                        public boolean post(Runnable r) { return true; }
                        public boolean postDelayed(Runnable r, long delay) { return true; }
                    }
                }
                """);
            sources.put("nep/timeline/cfreezer/hook/services/ActivityManagerService.java", """
                package nep.timeline.cfreezer.hook.services;
                public class ActivityManagerService {
                    public static String[] packages;
                    public static String[] getPackagesForUid(int uid) { return packages; }
                    public static android.content.Context getContext() { return null; }
                }
                """);
            sources.put("nep/timeline/cfreezer/hook/services/SystemMonitorSnapshot.java", """
                package nep.timeline.cfreezer.hook.services;
                public class SystemMonitorSnapshot {
                    public static int calls;
                    public static Object dashboardSummary(java.util.Map<String,String> reasons) { calls++; return null; }
                    public static java.util.List<String> runningApplications() { return java.util.List.of("old1"); }
                    public static java.util.List<String> runningApplicationStates() { return java.util.List.of("old2"); }
                }
                """);
            sources.put("nep/timeline/cfreezer/hook/utils/CoreMonitorNotifier.java", "package nep.timeline.cfreezer.hook.utils; public class CoreMonitorNotifier { public static java.util.Map<String,String> activeReasonsSnapshot() { return java.util.Map.of(); } }");
            sources.put("nep/timeline/cfreezer/hook/utils/FreezeObservability.java", "package nep.timeline.cfreezer.hook.utils; public class FreezeObservability { public static FreezeObservability dashboardSnapshotInMemory() { return new FreezeObservability(); } public Object withRuntime(Object runtime) { return runtime; } }");
            sources.put("nep/timeline/cfreezer/shared/util/DashboardSnapshot.java", "package nep.timeline.cfreezer.shared.util; public class DashboardSnapshot { public static String encode(Object value) { return \"snapshot\"; } }");
            sources.put("Harness.java", """
                import android.os.*;
                import nep.timeline.cfreezer.shared.binders.ApplicationInterface;
                import nep.timeline.cfreezer.hook.services.*;
                public class Harness {
                    static void check(boolean b) { if (!b) throw new AssertionError(); }
                    public static void run() throws Exception {
                        IBinder old = new Binder();
                        int before = Parcel.recycled;
                        check(ApplicationInterface.Stub.asInterface(old).getDashboardSnapshot() == null);
                        check(Parcel.recycled == before + 2);
                        java.lang.reflect.Field field = SystemMonitorBinder.class.getDeclaredField("SERVICE");
                        field.setAccessible(true);
                        ApplicationInterface api = ApplicationInterface.Stub.asInterface((IBinder)field.get(null));
                        for (String[] packages : new String[][] {null, {}, {"other"}, {"nep.timeline.cfreezer.fake"}}) {
                            ActivityManagerService.packages = packages;
                            try { api.getDashboardSnapshot(); throw new AssertionError("accepted unauthorized"); }
                            catch (SecurityException expected) { }
                        }
                        check(SystemMonitorSnapshot.calls == 0);
                        ActivityManagerService.packages = new String[] {"other", "nep.timeline.cfreezer"};
                        check("snapshot".equals(api.getDashboardSnapshot()));
                        check(SystemMonitorSnapshot.calls == 1);
                        check(api.getRunningApplication().equals(java.util.List.of("old1")));
                        check(api.getRunningApplicationState().equals(java.util.List.of("old2")));
                        Parcel data = Parcel.obtain(); data.writeInterfaceToken("wrong");
                        try { ((ApplicationInterface.Stub)field.get(null)).onTransact(3,data,Parcel.obtain(),0); throw new AssertionError(); }
                        catch (SecurityException expected) { }
                    }
                }
                """);
            List<String> args = new ArrayList<>(List.of("-d", root.toString()));
            for (Map.Entry<String, String> entry : sources.entrySet()) {
                Path file = root.resolve(entry.getKey());
                Files.createDirectories(file.getParent());
                Files.writeString(file, entry.getValue());
                args.add(file.toString());
            }
            Path main = Paths.get("src/main/java");
            if (!Files.exists(main)) main = Paths.get("app/src/main/java");
            args.add(main.resolve("nep/timeline/cfreezer/shared/binders/ApplicationInterface.java").toString());
            Path endpoint = main.resolve("nep/timeline/cfreezer/hook/services/SystemMonitorBinder.java");
            if (Boolean.getBoolean("dashboard.test.mutateManagerGate")) {
                Path mutant = root.resolve("SystemMonitorBinder.java");
                Files.writeString(mutant, Files.readString(endpoint).replace(
                        "static String dashboardSnapshot() {\n        enforceManagerCaller();",
                        "static String dashboardSnapshot() {"));
                endpoint = mutant;
            }
            args.add(endpoint.toString());
            args.add(0, Paths.get(System.getProperty("java.home"), "bin", "javac").toString());
            Process compiler = new ProcessBuilder(args).redirectErrorStream(true).start();
            String output = new String(compiler.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            assertEquals(output, 0, compiler.waitFor());
            try (URLClassLoader loader = new URLClassLoader(new java.net.URL[] {root.toUri().toURL()}, null)) {
                loader.loadClass("Harness").getMethod("run").invoke(null);
            }
        } finally {
            try (java.util.stream.Stream<Path> paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }
}

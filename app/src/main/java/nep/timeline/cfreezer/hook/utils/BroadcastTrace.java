package nep.timeline.cfreezer.hook.utils;

import android.os.SystemClock;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReferenceArray;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;

/** Bounded diagnostic state. All timestamps use elapsedRealtime. */
public final class BroadcastTrace {
    private static final int CAPACITY = 128;
    private static final long THAW_WINDOW_MS = 15_000;
    private record Thaw(int uid, long time) {}
    // A missing finish callback must not retain the broadcast Intent or its payload.
    private static final class Key extends java.lang.ref.WeakReference<Object> {
        final int index, hash;
        Key(Object record, int index) {
            super(record);
            this.index = index;
            hash = 31 * System.identityHashCode(record) + index;
        }
        @Override public int hashCode() { return hash; }
        @Override public boolean equals(Object other) {
            if (this == other) return true;
            Object record = get();
            return record != null && other instanceof Key k && index == k.index && record == k.get();
        }
    }
    private record Delivery(String pkg, int uid, int pid, String action, long start, long thaw, String id,
                            boolean expectsAck, String endpoints, WakeLogContext wake) {}
    private static final AtomicReferenceArray<Thaw> recent = new AtomicReferenceArray<>(CAPACITY);
    private static final ConcurrentHashMap<Key, Delivery> active = new ConcurrentHashMap<>();
    private static volatile long lastThaw;

    public static void thawed(int uid) {
        long now = SystemClock.elapsedRealtime();
        recent.set(uid & (CAPACITY - 1), new Thaw(uid, now));
        lastThaw = now;
    }

    private static volatile long lastBatchActivity;
    public static void batchActivity() { lastBatchActivity = SystemClock.elapsedRealtime(); }

    public static boolean interested() {
        return !active.isEmpty() || !FrozenUidIndex.isEmpty()
                || (lastBatchActivity != 0 && SystemClock.elapsedRealtime() - lastBatchActivity <= THAW_WINDOW_MS)
                || (lastThaw != 0 && SystemClock.elapsedRealtime() - lastThaw <= THAW_WINDOW_MS);
    }

    private static long thawTime(int uid) {
        Thaw t = recent.get(uid & (CAPACITY - 1));
        return t != null && t.uid == uid ? t.time : 0;
    }

    public static String deliveryId(Object record, int index) {
        return Integer.toHexString(System.identityHashCode(record)) + "/" + index;
    }

    public static boolean dispatch(Object record, int index, BroadcastReceiverTarget.Identity target, int pid,
                                   String action, boolean expectsAck, boolean inBatch, Object receiver, String endpoints,
                                   WakeLogContext wake) {
        if (target == null || index < 0)
            return false;
        long now = SystemClock.elapsedRealtime();
        long thaw = thawTime(target.uid);
        boolean frozen = FrozenUidIndex.contains(target.uid);
        if (!frozen && !inBatch && (thaw == 0 || now - thaw > THAW_WINDOW_MS))
            return false;
        if (endpoints == null) endpoints = endpoints(record, receiver);
        Key key = new Key(record, index);
        if (active.size() >= CAPACITY) {
            // Old platforms sometimes never report a receiver completion. Never retain an
            // unbounded number of BroadcastRecords or start a cleanup timer for diagnostics.
            var it = active.keySet().iterator();
            if (it.hasNext()) active.remove(it.next());
        }
        String label = action == null ? "?" : action.substring(0, Math.min(160, action.length()))
                .replace('\r', ' ').replace('\n', ' ');
        Delivery d = new Delivery(target.packageName, target.uid, pid, label, now, frozen ? 0 : thaw,
                deliveryId(record, index), expectsAck, endpoints, wake);
        if (active.putIfAbsent(key, d) == null)
            Log.i(line(d, pid, "广播派发") + " 派发=" + now + " 冻结=" + frozen + " thawMs=" + stamp(d.thaw)
                    + (wake == null ? "" : wake.correlationFields("dispatch"))
                    + " 派发方式=" + (expectsAck ? "系统等待接收端回执" : "系统正常派发"));
        return true;
    }

    public static String endpoints(Object record, Object receiver) {
        Object sender = BroadcastReceiverTarget.readField(record, "callerPackage");
        Object senderUid = BroadcastReceiverTarget.readField(record, "callingUid");
        Object senderPid = BroadcastReceiverTarget.readField(record, "callingPid");
        String target = receiver instanceof android.content.pm.ResolveInfo ri && ri.activityInfo != null
                ? ri.activityInfo.name : null;
        return WakeLogContext.token("senderPkg", sender instanceof String name ? name : null)
                + " senderUid=" + (senderUid instanceof Number uid && uid.intValue() >= 0 ? uid : "?")
                + " senderPid=" + (senderPid instanceof Number pid ? pid : "?")
                + WakeLogContext.token("receiver", target)
                + " receiverType=" + (receiver instanceof android.content.pm.ResolveInfo ? "manifest" : "registered");
    }

    public static void finish(Object record, int index, int pid, String outcome) {
        if (active.isEmpty()) return;
        Delivery d = active.remove(new Key(record, index));
        if (d == null) return;
        long end = SystemClock.elapsedRealtime();
        if (d.expectsAck) {
            var app = nep.timeline.cfreezer.hook.services.AppService.getCached(d.pkg, PKGUtils.getUserId(d.uid));
            if (app != null && app.getUid() == d.uid) {
                int recordId = System.identityHashCode(record);
                var window = app.getAppState().getBroadcastWindow();
                if (window.progress(recordId, end))
                    batchActivity();
                if (("接收端完成".equals(outcome) || "系统结束接收".equals(outcome))
                        && window.acknowledge(recordId, d.start)) {
                    int generation = app.freezeGeneration();
                    CFreezerHandler.postOnAppQueue(app, () -> {
                        if (app.freezeGeneration() != generation || !window.active())
                            return;
                        long delay = window.remaining(SystemClock.elapsedRealtime());
                        CFreezerHandler.scheduleBackgroundCheck(app, delay);
                        Log.i(line(d, pid > 0 ? pid : d.pid, "广播完成后检查补冻")
                                + (d.wake == null ? "" : d.wake.correlationFields("schedule_refreeze")) + " delayMs=" + delay);
                    });
                }
            }
        }
        long thaw = thawTime(d.uid);
        if (thaw < d.start || thaw > end) thaw = d.thaw;
        Log.i(line(d, pid > 0 ? pid : d.pid, "广播" + outcome) + " 派发=" + d.start
                + " 结束=" + end + " 耗时=" + (end - d.start) + "ms thawMs=" + stamp(thaw)
                + (d.wake == null ? "" : d.wake.correlationFields("delivery_result")));
    }

    private static String stamp(long time) { return time > 0 ? Long.toString(time) : "?"; }

    public static boolean tracking(Object record, int index) {
        return !active.isEmpty() && active.containsKey(new Key(record, index));
    }

    private static String line(Delivery d, int pid, String event) {
        return d.pkg + " -> " + event + " -> uid=" + d.uid + " pid=" + (pid > 0 ? pid : "?")
                + " id=" + d.id + " action=" + d.action + d.endpoints;
    }

    private BroadcastTrace() {}
}

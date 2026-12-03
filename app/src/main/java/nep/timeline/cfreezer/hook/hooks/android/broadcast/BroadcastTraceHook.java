package nep.timeline.cfreezer.hook.hooks.android.broadcast;

import android.content.Intent;
import android.os.Build;
import java.lang.reflect.Method;
import java.util.List;
import java.util.function.BooleanSupplier;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.services.CFreezerService;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.hook.utils.FrozenUidIndex;
import nep.timeline.cfreezer.hook.utils.FrozenWakePolicy;
import nep.timeline.cfreezer.hook.utils.PKGUtils;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.utils.BroadcastReceiverTarget;
import nep.timeline.cfreezer.hook.utils.BroadcastTrace;
import nep.timeline.cfreezer.hook.utils.WakeLogContext;

import static nep.timeline.cfreezer.hook.utils.BroadcastReceiverTarget.readField;

/** Observe platform delivery and wake a frozen target when the queue expects a receiver acknowledgment. */
public final class BroadcastTraceHook {
    private static final String AM = "com.android.server.am.";

    public static void install(ClassLoader loader) {
        int installed = 0;
        for (String name : new String[]{"BroadcastQueueModernImpl", "BroadcastQueueImpl", "BroadcastQueue"}) {
            try {
                Class<?> queue = XposedHelpers.findClassIfExists(AM + name, loader);
                if (queue == null) continue;
                for (Method m : queue.getDeclaredMethods()) {
                    Class<?>[] t = m.getParameterTypes();
                    if (m.getName().equals("setDeliveryState") && (t.length == 6 || t.length == 7)
                            && t[0].getName().equals(AM + "BroadcastProcessQueue")
                            && t[1].getName().equals(AM + "ProcessRecord")
                            && t[2].getName().equals(AM + "BroadcastRecord") && t[3] == int.class
                            && t[4] == Object.class && t[5] == int.class && (t.length == 6 || t[6] == String.class)) {
                        XposedBridge.hookMethod(m, modern(t[2]));
                        installed++;
                    } else if (t.length > 1 && t[0].getName().equals(AM + "BroadcastRecord")) {
                        String method = m.getName();
                        boolean registered = method.equals("deliverToRegisteredReceiverLocked") && t.length >= 4
                                && t[1].getName().equals(AM + "BroadcastFilter") && t[2] == boolean.class && t[3] == int.class;
                        boolean manifest = method.equals("processCurBroadcastLocked") && t[1].getName().equals(AM + "ProcessRecord");
                        if (registered || manifest || method.equals("finishReceiverLocked")) {
                            boolean canSkip = registered && t.length == 4 && m.getReturnType() == void.class
                                    && Build.VERSION.SDK_INT <= Build.VERSION_CODES.TIRAMISU;
                            XposedBridge.hookMethod(m, legacy(registered, manifest, constant(t[0], "DELIVERY_TIMEOUT"),
                                    canSkip ? constant(t[0], "DELIVERY_SKIPPED") : -1));
                            installed++;
                        }
                    }
                }
            } catch (Throwable unavailable) {
                Log.w("广播诊断降级 → " + name + " " + unavailable.getClass().getSimpleName());
            }
        }
        Log.i("广播诊断 → 已匹配入口=" + installed);
    }

    private static int constant(Class<?> record, String name) {
        try { return XposedHelpers.getStaticIntField(record, name); }
        catch (Throwable unavailable) { return Integer.MIN_VALUE; }
    }

    private static AbstractMethodHook modern(Class<?> type) {
        int scheduled = constant(type, "DELIVERY_SCHEDULED"), delivered = constant(type, "DELIVERY_DELIVERED");
        int timeout = constant(type, "DELIVERY_TIMEOUT"), failure = constant(type, "DELIVERY_FAILURE");
        int skipped = constant(type, "DELIVERY_SKIPPED"), pending = constant(type, "DELIVERY_PENDING");
        if (scheduled < 0 || delivered < 0)
            throw new IllegalArgumentException("delivery state constants unavailable");
        return new AbstractMethodHook() {
            @Override protected void afterMethod(MethodHookParam p) {
                if (p.hasThrowable() || !BroadcastTrace.interested()) return;
                Object[] a = p.args;
                int index = (int) a[3], state = (int) a[5];
                if (state != scheduled && !BroadcastTrace.tracking(a[2], index)) return;
                if (stateAt(a[2], index) != state) return;
                if (state == scheduled) {
                    Object record = a[2], receiver = a[4];
                    boolean ack = receiver instanceof android.content.pm.ResolveInfo
                            || Boolean.TRUE.equals(readField(record, "ordered")) || readField(record, "resultTo") != null;
                    start(record, index, receiver, a[1], ack, () -> stateAt(record, index) == scheduled);
                }
                else if (state == delivered || state == timeout || state == failure || state == skipped || state == pending) {
                    boolean ack = a.length == 7 && "remote app".equals(a[6]);
                    String result = state == delivered ? (ack ? "接收端完成" : "系统标记已送达")
                            : state == timeout ? "超时" : state == skipped ? "跳过" : state == pending ? "重新入队" : "失败";
                    BroadcastTrace.finish(a[2], index, pid(a[1]), result);
                }
            }
        };
    }

    private static AbstractMethodHook legacy(boolean registered, boolean manifest, int timeout, int skipped) {
        return new AbstractMethodHook() {
            @Override protected void beforeMethod(MethodHookParam p) {
                if (skipped >= 0 && skipLegacyOrderedReceiver(p, skipped)) return;
                if (!BroadcastTrace.interested()) return;
                Object r = p.args[0];
                int index = registered ? (int) p.args[3] : number(readField(r, "nextReceiver")) - 1;
                if (index < 0) return;
                boolean observed;
                if (registered) observed = start(r, index, p.args[1], BroadcastReceiverTarget.registeredReceiverApp(p.args[1]), Boolean.TRUE.equals(p.args[2]), null);
                else if (manifest && readField(r, "receivers") instanceof List<?> receivers && index < receivers.size())
                    observed = start(r, index, receivers.get(index), p.args[1], true, null);
                else observed = BroadcastTrace.tracking(r, index);
                if (observed) p.setObjectExtra("cfrIndex", index);
            }

            @Override protected void afterMethod(MethodHookParam p) {
                if (!BroadcastTrace.interested()) return;
                if (!(p.getObjectExtra("cfrIndex") instanceof Integer index)) return;
                Object r = p.args[0];
                if (p.hasThrowable()) BroadcastTrace.finish(r, index, -1, "调用异常");
                else if (!registered && !manifest)
                    BroadcastTrace.finish(r, index, -1, stateAt(r, index) == timeout && timeout >= 0 ? "超时" : "系统结束接收");
                else if (registered && Boolean.FALSE.equals(p.args[2]))
                    BroadcastTrace.finish(r, index, -1, "派发返回（无完成回执）");
            }
        };
    }

    private static boolean skipLegacyOrderedReceiver(XC_MethodHook.MethodHookParam p, int skipped) {
        if (!Boolean.TRUE.equals(p.args[2]) || FrozenUidIndex.isEmpty()) return false;
        Object record = p.args[0];
        if (!(readField(record, "intent") instanceof Intent intent)
                || !FrozenWakePolicy.isLegacyOrderedStateAction(intent.getAction())
                || readField(record, "receiver") != null || !(readField(record, "delivery") instanceof int[] states))
            return false;
        int index = (int) p.args[3];
        if (index < 0 || index >= states.length || states[index] != 0) return false;
        var identity = BroadcastReceiverTarget.registeredReceiverIdentity(p.args[1]);
        if (identity == null || !FrozenUidIndex.contains(identity.uid)) return false;
        var app = AppService.getCached(identity.packageName, PKGUtils.getUserId(identity.uid));
        if (app == null || app.getUid() != identity.uid) return false;
        String reason = FrozenBroadcastDeferralHook.queueSkipReason(record, identity, true, app);
        if (reason == null) return false;

        // No receiver has been installed yet. The queue advances and sends the original final result.
        states[index] = skipped;
        p.setResult(null);
        int generation = app.freezeGeneration();
        String action = intent.getAction();
        Handlers.log.post(() -> Log.i("后台唤醒 -> " + app.getPackageNameWithUser()
                + " 来源=旧版有序广播 action=" + action + " 处理=跳过接收者 原因=" + reason
                + " wakeId=" + identity.uid + "/" + generation));
        return true;
    }

    private static int stateAt(Object record, int index) {
        Object states = readField(record, "delivery");
        return states instanceof int[] a && index >= 0 && index < a.length ? a[index] : -1;
    }

    private static boolean start(Object r, int index, Object receiver, Object process,
                                 boolean expectsAck, BooleanSupplier stillScheduled) {
        var target = receiver instanceof android.content.pm.ResolveInfo
                ? BroadcastReceiverTarget.manifestReceiverIdentity(receiver)
                : BroadcastReceiverTarget.registeredReceiverIdentity(receiver);
        if (target == null) return false;
        boolean inBatch = false;
        Object intent = readField(r, "intent");
        String action = intent instanceof Intent i ? i.getAction() : null;
        String endpoints = null;
        int targetPid = pid(process);
        WakeLogContext detail = null;
        if (expectsAck) {
            var app = AppService.getCached(target.packageName, PKGUtils.getUserId(target.uid));
            if (app != null && app.getUid() == target.uid) {
                inBatch = app.getAppState().getBroadcastWindow().progress(System.identityHashCode(r), android.os.SystemClock.elapsedRealtime());
                if (inBatch)
                    BroadcastTrace.batchActivity();
            }
            if (app != null && app.getUid() == target.uid && app.isFrozen() && FrozenUidIndex.contains(target.uid)) {
                int generation = app.freezeGeneration();
                endpoints = BroadcastTrace.endpoints(r, receiver);
                WakeLogContext wake = new WakeLogContext(target.uid, generation,
                        WakeLogContext.token("broadcastAction", action)
                                + " broadcastId=" + BroadcastTrace.deliveryId(r, index) + endpoints);
                detail = wake;
                var authorization = FrozenBroadcastDeferralHook.deliveryAuthorization(r, app);
                CFreezerHandler.postOnAppQueue(app, () -> {
                    if (app.freezeGeneration() == generation && app.isFrozen()
                            && (stillScheduled != null ? stillScheduled.getAsBoolean()
                                    : CFreezerService.hasActiveBroadcastReceivers(app))) {
                        Log.i(app.getLogTarget() + " -> 广播解冻请求 -> uid=" + target.uid
                                + " pid=" + (targetPid > 0 ? targetPid : "?") + wake.fields("request"));
                        CFreezerService.recoverWithAuthorization(app, "广播派发解冻", wake, authorization);
                    }
                });
            }
        }
        return BroadcastTrace.dispatch(r, index, target, targetPid, action, expectsAck, inBatch,
                receiver, endpoints, detail);
    }

    private static int pid(Object process) {
        Object value = readField(process, "mPid");
        return number(value != null ? value : readField(process, "pid"));
    }

    private static int number(Object value) { return value instanceof Integer i ? i : -1; }
    private BroadcastTraceHook() {}
}

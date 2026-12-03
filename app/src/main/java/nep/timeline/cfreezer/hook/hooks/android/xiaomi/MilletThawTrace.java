package nep.timeline.cfreezer.hook.hooks.android.xiaomi;

import java.lang.reflect.Method;

import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.backend.MilletBackendDiagnostics;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.hook.utils.FrozenUidIndex;
import nep.timeline.cfreezer.hook.utils.FrozenUidIndex.WakeSource;
import nep.timeline.cfreezer.hook.utils.WakeLogContext;
import nep.timeline.cfreezer.hook.utils.FrozenWakePolicy;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.utils.PKGUtils;

/** Scope vendor batch requests to UIDs that are not held by CFreezer's background policy. */
public final class MilletThawTrace {
    private static final ThreadLocal<Boolean> GLOBAL_THAW = new ThreadLocal<>();
    private MilletThawTrace() {}

    public static void install(ClassLoader loader) {
        Class<?> service = XposedHelpers.findClassIfExists(MilletBackendDiagnostics.SERVICE, loader);
        if (service == null) return;
        int count = 0;
        count += install(service, "thawUid", WakeSource.GREEZE_UID, boolean.class, int.class, int.class, String.class);
        count += install(service, "thawUids", WakeSource.GREEZE_BATCH, java.util.List.class,
                int[].class, int.class, String.class);
        count += install(service, "thawUidAsync", WakeSource.GREEZE_ASYNC, void.class,
                int.class, int.class, String.class);
        count += install(service, "dispatchThawEvent", WakeSource.GREEZE_DISPATCH, void.class, int.class, String.class);
        Log.i("Greeze 解冻归因 -> 已接入 " + count + "/4 个已知入口");
        int thawAll = installGlobal(service, "thawAll", boolean.class, String.class)
                + installGlobal(service, "thawAll", java.util.List.class, int.class, int.class, String.class);
        int broadcast = installPolicy(service, "isAllowBroadcast", boolean.class,
                int.class, String.class, int.class, String.class, String.class);
        int deferral = installGlobal(service, "deferBroadcastForMiui", boolean.class, String.class);
        int execution = installPolicy(service, "notifyExcuteServices", void.class, int.class)
                + installPolicy(service, "notifyExcuteServices", void.class, int.class, boolean.class, String.class);
        Log.i("Greeze 唤醒策略 -> 全量内层限定=" + thawAll + " 广播许可观察=" + broadcast
                + " 广播延期=" + deferral + " 服务派发=" + execution);
    }

    private static int installGlobal(Class<?> service, String name, Class<?> returnType, Class<?>... parameters) {
        return installObserver(service, name, returnType, new AbstractMethodHook() {
            @Override protected void beforeMethod(MethodHookParam param) {
                if (!FrozenUidIndex.isEmpty()) param.setObjectExtra("cfrMilletObserveGlobal", Boolean.TRUE);
                if ("thawAll".equals(name)) {
                    param.setObjectExtra("cfrMilletPreviousGlobal", GLOBAL_THAW.get());
                    GLOBAL_THAW.set(Boolean.TRUE);
                }
            }

            @Override protected void afterMethod(MethodHookParam param) {
                if ("thawAll".equals(name)) {
                    if (Boolean.TRUE.equals(param.getObjectExtra("cfrMilletPreviousGlobal"))) GLOBAL_THAW.set(Boolean.TRUE);
                    else GLOBAL_THAW.remove();
                }
                if (param.hasThrowable() || param.getObjectExtra("cfrMilletObserveGlobal") != Boolean.TRUE) return;
                Object result = param.getResult();
                if ("deferBroadcastForMiui".equals(name) && !Boolean.TRUE.equals(result)) return;
                String reason = (String) param.args[param.args.length - 1];
                String outcome = result instanceof java.util.List<?> uids ? " 送回UID数=" + uids.size()
                        : " 厂商返回=" + result;
                Handlers.log.post(() -> Log.d("Greeze 观察 -> " + name
                        + WakeLogContext.token("detail", reason) + outcome));
            }
        }, parameters);
    }

    private static int installPolicy(Class<?> service, String name, Class<?> returnType, Class<?>... parameters) {
        return installObserver(service, name, returnType, new AbstractMethodHook() {
            @Override protected void afterMethod(MethodHookParam param) {
                if (param.hasThrowable() || FrozenUidIndex.isEmpty()) return;
                if ("isAllowBroadcast".equals(name)) {
                    int target = (int) param.args[2];
                    if (!FrozenUidIndex.contains(target)) return;
                    observe(target, WakeSource.GREEZE_BROADCAST_POLICY,
                            "senderUid=" + param.args[0] + WakeLogContext.token("action", (String) param.args[4])
                                    + " 厂商放行=" + param.getResult());
                } else {
                    int uid = (int) param.args[0];
                    if (FrozenUidIndex.contains(uid))
                        observe(uid, WakeSource.GREEZE_SERVICE, param.args.length == 3
                                ? WakeLogContext.token("servicePhase", (String) param.args[2]).trim()
                                : "旧版服务回调");
                }
            }
        }, parameters);
    }

    private static int installObserver(Class<?> service, String name, Class<?> returnType,
                                       AbstractMethodHook observer, Class<?>... parameters) {
        try {
            Method method = XposedHelpers.findMethodExactIfExists(service, name, (Object[]) parameters);
            if (method == null || method.getReturnType() != returnType) return 0;
            XposedBridge.hookMethod(method, observer);
            return 1;
        } catch (Throwable failure) {
            Log.w("Greeze 观察入口降级 -> " + name, failure);
            return 0;
        }
    }

    private static int install(Class<?> service, String name, WakeSource source, Class<?> returnType,
                               Class<?>... parameters) {
        return installObserver(service, name, returnType, new AbstractMethodHook() {
                @Override protected void beforeMethod(MethodHookParam param) {
                    if (source == WakeSource.GREEZE_DISPATCH || FrozenUidIndex.isEmpty()) return;
                    String reason = (String) param.args[2];
                    if (param.args[0] instanceof int[] uids) {
                        for (int uid : uids) observe(uid, source, reason);
                        int[] retained = filterBatch(uids);
                        if (retained != uids) {
                            int skipped = uids.length - retained.length;
                            Handlers.log.post(() -> Log.i("后台唤醒 -> Greeze thawUids 处理=拦截批量解冻"
                                    + " 跳过UID数=" + skipped + " 保留UID数=" + retained.length
                                    + WakeLogContext.token("detail", reason)));
                            if (retained.length == 0) param.setResult(java.util.Collections.emptyList());
                            else param.args[0] = retained;
                        }
                    } else {
                        int uid = (int) param.args[0];
                        observe(uid, source, reason);
                        if (Boolean.TRUE.equals(GLOBAL_THAW.get()) && isUnrelatedFrozenTarget(uid)) {
                            Handlers.log.post(() -> Log.i("后台唤醒 -> Greeze thawAll 处理=拦截内层批量解冻 uid=" + uid
                                    + WakeLogContext.token("detail", reason)));
                            param.setResult(returnType == boolean.class ? Boolean.FALSE : null);
                        }
                    }
                }

                @Override protected void afterMethod(MethodHookParam param) {
                    if (source == WakeSource.GREEZE_DISPATCH && !param.hasThrowable() && !FrozenUidIndex.isEmpty())
                        observe((int) param.args[0], source, (String) param.args[1]);
                }
            }, parameters);
    }

    private static int[] filterBatch(int[] uids) {
        int[] retained = null;
        int count = 0;
        for (int index = 0; index < uids.length; index++) {
            int uid = uids[index];
            if (isUnrelatedFrozenTarget(uid)) {
                if (retained == null) {
                    retained = new int[uids.length - 1];
                    System.arraycopy(uids, 0, retained, 0, index);
                    count = index;
                }
            } else if (retained != null) {
                retained[count++] = uid;
            }
        }
        return retained == null ? uids : java.util.Arrays.copyOf(retained, count);
    }

    private static boolean isUnrelatedFrozenTarget(int uid) {
        String owner = FrozenUidIndex.exclusivePackage(uid);
        return owner != null && FrozenWakePolicy.canSkipBackgroundWake(AppService.getCached(owner, PKGUtils.getUserId(uid)));
    }

    private static void observe(int uid, WakeSource source, String reason) {
        String observation = FrozenUidIndex.noteWake(uid, null, 0, source, reason);
        if (observation != null) {
            String label = switch (source) {
                case GREEZE_DISPATCH -> "解冻通知观察";
                case GREEZE_BROADCAST_POLICY -> "厂商广播许可观察";
                case GREEZE_SERVICE -> "厂商服务派发观察";
                default -> "解冻请求观察";
            };
            Handlers.log.post(() -> Log.d(label + " -> " + observation));
        }
    }
}

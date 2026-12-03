package nep.timeline.cfreezer.hook.utils;

import android.net.LocalSocket;
import android.os.SystemClock;

import java.io.IOException;

import java.lang.reflect.Field;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.StringJoiner;
import java.util.concurrent.atomic.AtomicLong;

import de.robv.android.xposed.XC_MethodHook.MethodHookParam;
import de.robv.android.xposed.XC_MethodHook.Unhook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.backend.MilletBackendDiagnostics;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.threads.Handlers;

/** Observes exact native requests. Kernel completion is checked independently during validation. */
public final class NativeThawShadow {
    private static final String EXTRA = "cf.nativeThaw";
    private static final AtomicLong NEXT_ID = new AtomicLong();
    private static final String ID_PREFIX = Long.toHexString(System.currentTimeMillis()) + "-";
    private static final ThreadLocal<QuickRequest> QUICK_REQUEST = new ThreadLocal<>();
    private static final ThreadLocal<HansRequest> HANS_REQUEST = new ThreadLocal<>();
    private static final ThreadLocal<Attempt> GREEZE_PID_REQUEST = new ThreadLocal<>();
    private static final String OPTIMIZER = "com.android.server.am.CachedAppOptimizer";
    private static final String HANS_PROCESS = "com.android.server.am.OplusHansProcessFreeze";
    private static final String HANS_SOCKET = "com.android.server.hans.freeze.HansLocalSocketServer";
    private static final ThreadLocal<HansKernelEvent> HANS_KERNEL_EVENT = new ThreadLocal<>();

    private NativeThawShadow() {}

    private record QuickRequest(int pid, int reason) {}
    private record HansRequest(int uid, String reason, String component) {}

    private record HansKernelEvent(String id, int type, int sourcePid, int sourceUid, int targetPid,
                                   int targetUid, String rpc, int code) {
        String fields() {
            return " kernelEventId=" + id + " kernelType=" + type + " kernelKind=" + kernelKind(type)
                    + " sourcePid=" + sourcePid + " sourceUid=" + sourceUid
                    + " kernelTargetPid=" + targetPid + " kernelCode=" + code
                    + WakeLogContext.token("kernelRpc", rpc);
        }
    }

    static final class Attempt {
        private final String id = ID_PREFIX + NEXT_ID.incrementAndGet();
        private final long startedMs = SystemClock.elapsedRealtime();
        private final long wallMs = System.currentTimeMillis();
        private final String entry;
        private final int uid;
        private final int pid;
        private final int generation;
        private final boolean ledger;
        private final String reason;
        private final String nativeBefore;
        private StackTraceElement[] stack;
        private String component;
        private boolean write;
        private boolean greezePidRequest;
        private int greezeModule;
        private String greezeWriterReceipt;
        private final HansKernelEvent kernelEvent;
        private final UnfreezeTicket scopedAuthorization;
        UnfreezeTicket handoff;
        boolean existingSkip;
        private String handoffObservation;

        void noteMirrorGenerationAdvanced(int mirrorGeneration, int currentGeneration) {
            handoffObservation = " handoff=mirror_generation_advanced mirrorGeneration=" + mirrorGeneration
                    + " appGeneration=" + currentGeneration;
        }

        private Attempt(String entry, int uid, int pid, int generation, boolean ledger,
                         String reason, String nativeBefore) {
            this.entry = entry;
            this.uid = uid;
            this.pid = pid;
            this.generation = generation;
            this.ledger = ledger;
            this.reason = reason;
            this.nativeBefore = nativeBefore;
            scopedAuthorization = UnfreezeTicket.scoped(uid, generation);
            HansKernelEvent event = HANS_KERNEL_EVENT.get();
            kernelEvent = event != null && event.targetUid() == uid
                    && (pid == 0 || event.targetPid() == pid) ? event : null;
        }

        void finish(MethodHookParam param, String nativeAfter) {
            long finishedMs = SystemClock.elapsedRealtime();
            String result = param.hasThrowable() ? "exception"
                    : param.getResult() instanceof Boolean value ? value.toString()
                    : param.getResult() instanceof Enum<?> value ? value.name() : "void";
            UnfreezeTicket ticket = handoff;
            UnfreezeTicket authorization = ticket != null && ticket.authorization() != null ? ticket : scopedAuthorization;
            String authorizationCheck = authorization == null ? "none_at_call" : authorization.authorizationCheck(uid, generation);
            boolean skipped = existingSkip;
            String handoffContext = handoffObservation;
            Handlers.log.post(() -> Log.i("NATIVE_THAW_SHADOW mode=shadow nativeRequestId=" + id
                    + " entry=" + entry + " targetUid=" + uid + " pid=" + pid
                    + (greezePidRequest ? " requestId=" + id + " nativeStage=receipt module=" + greezeModule
                    + (greezeWriterReceipt == null ? " writeReceipt=not_observed" : greezeWriterReceipt) : "")
                    + " freezeGeneration=" + generation
                    + " owner=" + (generation >= 0 ? "cfreezer" : ledger ? "ledger_only" : "untracked")
                    + (generation >= 0 ? " wakeId=" + uid + "/" + generation : "")
                    + " nativeBefore=" + nativeBefore + " nativeAfter=" + nativeAfter
                    + " nativeResult=" + result + " existingSkip=" + skipped
                    + " ticket=" + ticketState(ticket, uid, generation)
                    + " ticketRequestId=" + (ticket == null ? "-" : ticket.requestId())
                    + " authorizationCheck=" + authorizationCheck
                    + " authorizationRequestId=" + (authorization == null ? "-" : authorization.requestId())
                    + " authorization=" + (authorization == null ? "none" : authorization.authorization())
                    + (handoffContext == null ? "" : handoffContext)
                    + " startWallMs=" + wallMs + " startElapsedMs=" + startedMs
                    + " endElapsedMs=" + finishedMs + WakeLogContext.token("reason", reason)
                    + (kernelEvent == null ? "" : kernelEvent.fields())
                    + (write ? " writeReceipt=" + (result.equals("exception") ? "exception" : "native_returned") : "")
                    + (stack == null ? "" : " trigger=" + trigger(stack)
                    + WakeLogContext.token("component", component)
                    + WakeLogContext.token("caller", upstream(stack, 0))
                    + WakeLogContext.token("callerOuter", upstream(stack, 6)))));
        }
    }

    static Attempt optimizerAttempt(int uid, int pid, int reason, boolean force, boolean frameworkFrozen,
                                    boolean platformOwned) {
        int generation = FrozenUidIndex.exclusiveGeneration(uid);
        boolean ledger = generation >= 0 || FrozenUidIndex.contains(uid);
        if (pid <= 0 || !isApplicationUid(uid) || (!frameworkFrozen && !ledger && !platformOwned))
            return null;
        String state = (frameworkFrozen ? "frozen" : "unfrozen") + (platformOwned ? "_platform" : "");
        return new Attempt("optimizer_internal", uid, pid, generation, ledger,
                reason + (force ? "_force" : ""), state);
    }

    static String ticketState(UnfreezeTicket ticket, int uid, int generation) {
        if (ticket == null) return "none_at_call";
        if (uid != ticket.uid()) return "uid_mismatch";
        if (generation < 0) return "generation_unknown";
        return ticket.verification(uid, generation);
    }

    private static boolean isApplicationUid(int uid) {
        return uid > 0 && uid % 100_000 >= android.os.Process.FIRST_APPLICATION_UID;
    }

    private static Attempt directAttempt(String entry, int uid, int pid, String reason, String nativeBefore) {
        if (!isApplicationUid(uid)) return null;
        return new Attempt(entry, uid, pid, FrozenUidIndex.exclusiveGeneration(uid),
                FrozenUidIndex.contains(uid), reason, nativeBefore);
    }

    public static void installDirectObservers(ClassLoader loader) {
        try {
            installHans(loader);
        } catch (RuntimeException | LinkageError failure) {
            Log.w("NATIVE_THAW_SHADOW entry=hans status=probe_unavailable", failure);
        }
        try {
            installHansSocket(loader);
        } catch (RuntimeException | LinkageError failure) {
            Log.w("NATIVE_THAW_SHADOW entry=hans_socket status=probe_unavailable", failure);
        }
        try {
            installOptimizerQuick(loader, XposedHelpers.findClassIfExists(
                    "com.android.server.am.CachedAppOptimizer", loader));
        } catch (RuntimeException | LinkageError failure) {
            Log.w("NATIVE_THAW_SHADOW entry=optimizer_quick status=probe_unavailable", failure);
        }
        try {
            installGreezePid(loader);
        } catch (RuntimeException | LinkageError failure) {
            Log.w("NATIVE_THAW_SHADOW entry=greezer_pid status=probe_unavailable", failure);
        }
    }

    private static void installGreezePid(ClassLoader loader) {
        Class<?> service = XposedHelpers.findClassIfExists(MilletBackendDiagnostics.SERVICE, loader);
        if (service == null) return;
        Class<?> freezer = XposedHelpers.findClassIfExists("com.miui.server.greeze.FreezeUtils", loader);
        Method thaw = exact(service, boolean.class, "thawProcess", int.class, int.class, String.class);
        Method uidForPid = staticExact(android.os.Process.class, int.class, "getUidForPid", int.class);
        Method writerPid = staticExact(freezer, boolean.class, "thawPid", int.class);
        Method writerUid = staticExact(freezer, boolean.class, "thawPid", int.class, int.class);
        if (thaw == null || uidForPid == null || (writerPid == null && writerUid == null)) {
            Log.i("NATIVE_THAW_SHADOW entry=greezer_pid status=signature_missing");
            return;
        }
        var marker = install(thaw, "greezer_pid", new AbstractMethodHook() {
            @Override protected void beforeMethod(MethodHookParam param) throws ReflectiveOperationException {
                param.setObjectExtra(EXTRA, GREEZE_PID_REQUEST.get());
                GREEZE_PID_REQUEST.remove();
                int pid = (int) param.args[0];
                if (pid <= 0) return;
                int uid = (int) uidForPid.invoke(null, pid);
                Attempt attempt = directAttempt("greezer_pid", uid, pid, (String) param.args[2], "unknown");
                if (attempt == null) return;
                attempt.greezePidRequest = true;
                attempt.greezeModule = (int) param.args[1];
                attempt.stack = new Throwable().getStackTrace();
                GREEZE_PID_REQUEST.set(attempt);
                Handlers.log.post(() -> Log.i("NATIVE_THAW_SHADOW mode=shadow entry=greezer_pid nativeStage=request"
                        + " nativeRequestId=" + attempt.id + " requestId=" + attempt.id
                        + " targetUid=" + uid + " pid=" + pid + " freezeGeneration=" + attempt.generation
                        + " startWallMs=" + attempt.wallMs + " startElapsedMs=" + attempt.startedMs
                        + " module=" + attempt.greezeModule + WakeLogContext.token("reason", attempt.reason)));
            }

            @Override protected void afterMethod(MethodHookParam param) {
                Attempt attempt = GREEZE_PID_REQUEST.get();
                if (param.getObjectExtra(EXTRA) instanceof Attempt previous) GREEZE_PID_REQUEST.set(previous);
                else GREEZE_PID_REQUEST.remove();
                if (attempt != null) attempt.finish(param, "unknown");
            }
        });
        if (marker == null) return;
        var pid = installGreezeWriter(writerPid, "greezer_pid_write_pid");
        var uid = installGreezeWriter(writerUid, "greezer_pid_write_uid");
        if (pid == null && uid == null) {
            marker.unhook();
            return;
        }
        deoptimizeCaller(thaw, "greezer_pid");
        Method batch = exact(service, java.util.List.class, "thawPids", int[].class, int.class, String.class);
        if (batch != null) deoptimizeCaller(batch, "greezer_pid");
    }

    private static Unhook installGreezeWriter(Method writer, String entry) {
        if (writer == null) return null;
        return install(writer, entry, new AbstractMethodHook() {
            @Override protected void afterMethod(MethodHookParam param) {
                Attempt request = GREEZE_PID_REQUEST.get();
                if (request == null || request.pid != (int) param.args[0]
                        || (param.args.length == 2 && request.uid != (int) param.args[1])
                        || request.greezeWriterReceipt != null) return;
                String result = param.hasThrowable() ? "exception" : Boolean.TRUE.equals(param.getResult())
                        ? "success" : "failure";
                request.greezeWriterReceipt = " writeEntry=" + entry + " writeReceipt=" + result
                        + " writeElapsedMs=" + SystemClock.elapsedRealtime();
            }
        });
    }

    private static Method staticExact(Class<?> owner, Class<?> result, String name, Class<?>... parameters) {
        if (owner == null) return null;
        try {
            Method method = owner.getDeclaredMethod(name, parameters);
            if (method.getReturnType() != result || !Modifier.isStatic(method.getModifiers())) return null;
            method.setAccessible(true);
            return method;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError mismatch) {
            return null;
        }
    }

    private static void installHansSocket(ClassLoader loader) {
        Class<?> socketServer = XposedHelpers.findClassIfExists(HANS_SOCKET, loader);
        Class<?> manager = XposedHelpers.findClassIfExists("com.android.server.am.OplusHansManager", loader);
        Field serverField = optionalField(manager, "mLocalSocketServer", socketServer);
        Field socketField = optionalField(socketServer, "mClientSocket", LocalSocket.class);
        install(exact(manager, void.class, "unfreezeForKernel", int.class, int.class, int.class,
                        int.class, int.class, String.class, int.class),
                "hans_socket_dispatch", new AbstractMethodHook() {
                    @Override protected void beforeMethod(MethodHookParam param) {
                        param.setObjectExtra(EXTRA, HANS_KERNEL_EVENT.get());
                        int uid = (int) param.args[4];
                        if (!FrozenUidIndex.contains(uid)) return;
                        var stack = new Throwable().getStackTrace();
                        if (!hasFrame(stack, HANS_SOCKET, "lambda$readFromSocket$0")
                                && !hasFrame(stack, HANS_SOCKET + "$$ExternalSyntheticLambda0", "run")) return;
                        LocalSocket socket = currentHansSocket(serverField, socketField, param.thisObject);
                        var event = new HansKernelEvent(ID_PREFIX + NEXT_ID.incrementAndGet(),
                                (int) param.args[0], (int) param.args[1], (int) param.args[2],
                                (int) param.args[3], uid, (String) param.args[5], (int) param.args[6]);
                        HANS_KERNEL_EVENT.set(event);
                        long wallMs = System.currentTimeMillis();
                        Handlers.log.post(() -> Log.i("NATIVE_THAW_SOCKET mode=shadow stage=dispatch"
                                + " targetUid=" + uid + " startWallMs=" + wallMs + event.fields()
                                + peerSnapshot(socket)));
                    }

                    @Override protected void afterMethod(MethodHookParam param) {
                        if (param.getObjectExtra(EXTRA) instanceof HansKernelEvent previous)
                            HANS_KERNEL_EVENT.set(previous);
                        else HANS_KERNEL_EVENT.remove();
                    }
                });
    }

    private static Field optionalField(Class<?> owner, String name, Class<?> type) {
        if (owner == null || type == null) return null;
        try {
            Field field = owner.getDeclaredField(name);
            if (field.getType() != type) return null;
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            return null;
        }
    }

    private static LocalSocket currentHansSocket(Field serverField, Field socketField, Object manager) {
        if (serverField == null || socketField == null) return null;
        try {
            Object server = serverField.get(manager);
            return server == null ? null : (LocalSocket) socketField.get(server);
        } catch (IllegalAccessException | RuntimeException unavailable) {
            return null;
        }
    }

    private static String peerSnapshot(LocalSocket socket) {
        if (socket == null) return " peerSnapshot=unavailable";
        try {
            var peer = socket.getPeerCredentials();
            return " peerSnapshot=connected peerPid=" + peer.getPid() + " peerUid=" + peer.getUid();
        } catch (IOException | RuntimeException unavailable) {
            return " peerSnapshot=unavailable";
        }
    }

    static String kernelKind(int type) {
        return switch (type) {
            case 0 -> "async_binder";
            case 1 -> "sync_binder";
            case 2 -> "trans_binder";
            case 3 -> "signal";
            case 4 -> "packet";
            default -> "unknown";
        };
    }

    private static void installHans(ClassLoader loader) {
        Class<?> group = XposedHelpers.findClassIfExists("com.android.server.hans.freeze.HansCGroup", loader);
        Class<?> result = XposedHelpers.findClassIfExists("com.android.server.hans.freeze.HansCGroup$UFV2", loader);
        Method writer = exact(group, result, "writeUidToCgroupFile", int.class, int.class);
        install(writer, "hans_uid_write", new AbstractMethodHook() {
            @Override protected void beforeMethod(MethodHookParam param) {
                if ((int) param.args[1] != 0) return;
                int uid = (int) param.args[0];
                HansRequest request = HANS_REQUEST.get();
                if (request != null && request.uid() != uid) request = null;
                Attempt attempt = directAttempt("hans_uid_write", uid, 0,
                        request == null ? "cgroup_freeze_0" : request.reason(), "unknown");
                if (attempt != null && attempt.ledger) {
                    attempt.stack = new Throwable().getStackTrace();
                    attempt.component = request == null ? null : request.component();
                }
                param.setObjectExtra(EXTRA, attempt);
            }

            @Override protected void afterMethod(MethodHookParam param) {
                finishDirect(param);
            }
        });

        Class<?> hansPackage = XposedHelpers.findClassIfExists("com.android.server.hans.OplusHansPackage", loader);
        if (hansPackage != null) {
            Method uidGetter = exact(hansPackage, int.class, "getUid");
            if (uidGetter != null) {
                install(exact(group, boolean.class, "hansUnfreezeLocked", hansPackage, String.class, String.class),
                        "hans_uid_context", new AbstractMethodHook() {
                            @Override protected void beforeMethod(MethodHookParam param)
                                    throws ReflectiveOperationException {
                                param.setObjectExtra(EXTRA, HANS_REQUEST.get());
                                Object target = param.args[0];
                                if (target != null) {
                                    int uid = (int) uidGetter.invoke(target);
                                    HANS_REQUEST.set(new HansRequest(uid, (String) param.args[1], (String) param.args[2]));
                                }
                            }

                            @Override protected void afterMethod(MethodHookParam param) {
                                if (param.getObjectExtra(EXTRA) instanceof HansRequest old) HANS_REQUEST.set(old);
                                else HANS_REQUEST.remove();
                            }
                        });
            }
        }
        Class<?> process = XposedHelpers.findClassIfExists(HANS_PROCESS, loader);
        install(exact(process, void.class, "unfreezeProcess", int.class, int.class, String.class),
                "hans_process", new AbstractMethodHook() {
                    @Override protected void beforeMethod(MethodHookParam param) {
                        Attempt attempt = directAttempt("hans_process", (int) param.args[0],
                                (int) param.args[1], (String) param.args[2], "unknown");
                        if (attempt != null) attempt.stack = new Throwable().getStackTrace();
                        param.setObjectExtra(EXTRA, attempt);
                    }

                    @Override protected void afterMethod(MethodHookParam param) {
                        finishDirect(param);
                    }
                });
    }

    static void installOptimizerQuick(ClassLoader loader, Class<?> optimizer) {
        Method quick = exact(optimizer, void.class, "unfreezeProcess", int.class, int.class);
        Class<?> freezer = XposedHelpers.findClassIfExists("com.android.server.am.Freezer", loader);
        Method writer = exact(freezer, void.class, "setProcessFrozen", int.class, int.class, boolean.class);
        Method platformWriter = platformWriter();
        if (quick == null || writer == null || platformWriter == null) {
            Log.i("NATIVE_THAW_SHADOW entry=optimizer_quick status=signature_missing");
            return;
        }
        var marker = install(quick, "optimizer_quick_scope", new AbstractMethodHook() {
            @Override protected void beforeMethod(MethodHookParam param) {
                param.setObjectExtra(EXTRA, QUICK_REQUEST.get());
                QUICK_REQUEST.set(new QuickRequest((int) param.args[0], (int) param.args[1]));
            }

            @Override protected void afterMethod(MethodHookParam param) {
                if (param.getObjectExtra(EXTRA) instanceof QuickRequest previous)
                    QUICK_REQUEST.set(previous);
                else
                    QUICK_REQUEST.remove();
            }
        });
        if (marker == null) return;
        if (install(platformWriter, "optimizer_quick_write", new AbstractMethodHook() {
            @Override protected void beforeMethod(MethodHookParam param) {
                int uid = (int) param.args[1];
                if (!isApplicationUid(uid) || Boolean.TRUE.equals(param.args[2])) return;
                int pid = (int) param.args[0];
                QuickRequest request = QUICK_REQUEST.get();
                var stack = new Throwable().getStackTrace();
                String entry;
                String reason = null;
                if (request != null && request.pid() == pid) {
                    entry = "optimizer_quick_write";
                    reason = Integer.toString(request.reason());
                } else if (hasFrame(stack, OPTIMIZER, "unfreezeProcess")) {
                    entry = "optimizer_quick_write";
                } else if (hasFrame(stack, HANS_PROCESS, "unfreezeProcess")) {
                    entry = "hans_process_write";
                } else {
                    return;
                }
                Attempt attempt = directAttempt(entry, uid, pid, reason, "unknown");
                if (attempt != null) {
                    attempt.stack = stack;
                    attempt.write = true;
                    param.setObjectExtra(EXTRA, attempt);
                }
            }

            @Override protected void afterMethod(MethodHookParam param) {
                finishDirect(param);
            }
        }) == null) {
            marker.unhook();
            return;
        }
        deoptimizeCaller(quick, "optimizer_quick");
        if (!Modifier.isNative(platformWriter.getModifiers())) deoptimizeCaller(writer, "optimizer_quick");
    }

    private static Method platformWriter() {
        try {
            Method method = android.os.Process.class.getDeclaredMethod(
                    "setProcessFrozen", int.class, int.class, boolean.class);
            return method.getReturnType() == void.class && Modifier.isStatic(method.getModifiers()) ? method : null;
        } catch (NoSuchMethodException | RuntimeException | LinkageError mismatch) {
            return null;
        }
    }

    private static void deoptimizeCaller(Method caller, String entry) {
        try {
            XposedBridge.class.getMethod("deoptimizeMethod", Member.class).invoke(null, caller);
            Log.i("NATIVE_THAW_SHADOW entry=" + entry + " deopt=" + caller.getName());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            Log.i("NATIVE_THAW_SHADOW entry=" + entry + " deopt_unavailable=" + caller.getName());
        }
    }

    static boolean hasFrame(StackTraceElement[] stack, String owner, String method) {
        for (StackTraceElement frame : stack) {
            if (owner.equals(frame.getClassName()) && method.equals(frame.getMethodName())) return true;
        }
        return false;
    }

    static String trigger(StackTraceElement[] stack) {
        boolean nextTop = false;
        for (StackTraceElement frame : stack) {
            String owner = frame.getClassName();
            String method = frame.getMethodName();
            if (owner.equals(MilletBackendDiagnostics.SERVICE + "$GreezeMangaerShellCommand")
                    && method.equals("onCommand")) return "greezer_shell";
            if (owner.equals("com.android.server.am.OplusHansManager") && method.equals("dumpHans"))
                return "hans_diagnostics";
            if (owner.startsWith("com.android.server.wm.") && method.equals("startActivityFromRecents"))
                return "recents_restore";
            if (owner.equals("com.android.server.wm.ActivityStarter") && method.equals("execute"))
                return "activity_start";
            if (owner.equals("com.android.server.am.ActivityManagerService$LocalService")
                    && method.equals("addPendingTopUid")) nextTop = true;
            if (owner.startsWith("com.android.server.am.BroadcastQueue") || owner.equals("com.android.server.am.BroadcastController"))
                return "broadcast_dispatch";
            if (owner.equals("com.android.server.am.ActiveServices"))
                return "service_dispatch";
        }
        return nextTop ? "next_top" : "unknown";
    }

    private static String upstream(StackTraceElement[] stack, int offset) {
        var frames = new StringJoiner(">");
        int count = 0;
        for (StackTraceElement frame : stack) {
            String owner = frame.getClassName();
            if (!owner.startsWith("com.android.server.") && !owner.startsWith("android.os.Handler")) continue;
            if (count >= offset)
                frames.add(owner.substring(owner.lastIndexOf('.') + 1) + "." + frame.getMethodName());
            if (++count == offset + 6) break;
        }
        return frames.toString();
    }

    private static void finishDirect(MethodHookParam param) {
        if (param.getObjectExtra(EXTRA) instanceof Attempt attempt)
            attempt.finish(param, "unknown");
    }

    private static Unhook install(Method method, String entry, AbstractMethodHook hook) {
        if (method == null) {
            Log.i("NATIVE_THAW_SHADOW entry=" + entry + " status=signature_missing");
            return null;
        }
        try {
            var installed = XposedBridge.hookMethod(method, hook);
            Log.i("NATIVE_THAW_SHADOW entry=" + entry + " status=installed "
                    + method.getDeclaringClass().getSimpleName() + "#" + method.getName());
            return installed;
        } catch (RuntimeException | LinkageError failure) {
            Log.w("NATIVE_THAW_SHADOW entry=" + entry + " status=hook_unavailable", failure);
            return null;
        }
    }

    static Field optimizerUidField(Method selected, Class<?> process) {
        if (!selected.equals(exact(selected.getDeclaringClass(), boolean.class, "unfreezeAppInternalLSP",
                process, int.class, boolean.class))) return null;
        try {
            Field uid = XposedHelpers.findFieldIfExists(process, "uid");
            return uid != null && uid.getType() == int.class && !Modifier.isStatic(uid.getModifiers()) ? uid : null;
        } catch (RuntimeException | LinkageError unavailable) {
            return null;
        }
    }

    static Method exact(Class<?> owner, Class<?> result, String name, Class<?>... parameters) {
        if (owner == null || result == null) return null;
        try {
            Method method = owner.getDeclaredMethod(name, parameters);
            return method.getReturnType() == result && !Modifier.isStatic(method.getModifiers()) ? method : null;
        } catch (NoSuchMethodException | RuntimeException | LinkageError mismatch) {
            return null;
        }
    }
}

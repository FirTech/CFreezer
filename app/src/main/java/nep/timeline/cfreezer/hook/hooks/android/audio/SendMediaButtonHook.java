package nep.timeline.cfreezer.hook.hooks.android.audio;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.os.Handler;
import android.os.Process;
import android.os.ResultReceiver;
import android.view.KeyEvent;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import de.robv.android.xposed.XC_MethodHook.MethodHookParam;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.utils.FrozenUidIndex;
import nep.timeline.cfreezer.hook.utils.PKGUtils;
import nep.timeline.cfreezer.hook.utils.UnfreezeTicket;
import nep.timeline.cfreezer.shared.util.CFreezerLogFormatter;

public class SendMediaButtonHook {
    private static final long HARDWARE_KEY_WINDOW_MS = 2_500L;
    private static final String BLUETOOTH = "com.android.bluetooth";
    private static final ThreadLocal<KeyEvent> SELECTING_MEDIA_KEY = new ThreadLocal<>();

    public SendMediaButtonHook(ClassLoader classLoader) {
        Class<?> targetClass = XposedHelpers.findClassIfExists(
                "com.android.server.media.MediaSessionRecord$SessionCb", classLoader);
        if (targetClass == null) {
            Log.w("MediaSessionRecord$SessionCb 不存在");
            return;
        }

        String fieldName = null;
        for (Field field : targetClass.getDeclaredFields()) {
            if (field.getType().getName().equals("com.android.server.media.MediaSessionRecord")) {
                fieldName = field.getName();
                break;
            }
        }
        if (fieldName == null) {
            Log.e("\u65e0\u6cd5\u76d1\u542c\u5a92\u4f53\u6309\u952e!");
            return;
        }

        List<Method> methods = new ArrayList<>();
        for (Method method : targetClass.getDeclaredMethods()) {
            String methodName = method.getName();
            if (methodName.equals("sendMediaButton") || methodName.equals("play")
                    || methodName.equals("playFromMediaId") || methodName.equals("playFromSearch")
                    || methodName.equals("playFromUri") || methodName.equals("next")
                    || methodName.equals("previous") || methodName.equals("seekTo")) {
                methods.add(method);
            }
        }

        for (Method method : methods) {
            try {
                String finalFieldName = fieldName;
                boolean systemMediaDispatch = method.equals(XposedHelpers.findMethodExactIfExists(
                        targetClass, "sendMediaButton", String.class, int.class, int.class,
                        boolean.class, KeyEvent.class, int.class, ResultReceiver.class))
                        && method.getReturnType() == boolean.class;
                XposedBridge.hookMethod(method, new AbstractMethodHook() {
                    @Override
                    protected void beforeMethod(MethodHookParam param) {
                        Object record = XposedHelpers.getObjectField(param.thisObject, finalFieldName);
                        if (record == null) {
                            return;
                        }
                        int uid = XposedHelpers.getIntField(record, "mOwnerUid");
                        if (systemMediaDispatch && param.args[4] instanceof KeyEvent key
                                && isPlaybackKey(key.getKeyCode()) && trustedInput(param.args)) {
                            String owner = (String) XposedHelpers.callMethod(record, "getPackageName");
                            var target = AppService.getCached(owner, PKGUtils.getUserId(uid));
                            if (target != null && target.getUid() == uid && FrozenUidIndex.matchesExclusiveOwner(
                                    uid, owner, target.freezeGeneration())) {
                                var ticket = UnfreezeTicket.authorize(target, UnfreezeTicket.Authorization.HARDWARE_MEDIA_KEY);
                                if (ticket != null) {
                                    dispatch(param, target, key, ticket, "session");
                                    return;
                                }
                            }
                        }
                        CFreezerHandler.sendTemporaryUnfreezeMessage(uid,
                                method.getName().equals("sendMediaButton") ? "媒体按键兼容恢复" : "媒体会话控制",
                                GlobalConfigs.temporaryInterval());
                    }

                    @Override protected void afterMethod(MethodHookParam param) {
                        if (param.getObjectExtra("cf.mediaKey") instanceof UnfreezeTicket ticket) {
                            ticket.log("dispatch_return", " sent="
                                    + (!param.hasThrowable() && Boolean.TRUE.equals(param.getResult())));
                        }
                    }
                });
                String message = CFreezerLogFormatter.formatHookSuccess(method.getName());
                if (!message.isEmpty()) {
                    Log.i(message);
                }
            } catch (Throwable throwable) {
                Log.e(method.getName(), throwable);
            }
        }
        installExplicitReceiver(classLoader);
    }

    private static boolean trustedInput(Object[] args) {
        int uid = (int) args[2];
        int pid = (int) args[1];
        if (Boolean.TRUE.equals(args[3]) && uid == Process.SYSTEM_UID && pid == Process.myPid()) return true;
        if (!BLUETOOTH.equals(args[0])) return false;
        var app = AppService.getCached(BLUETOOTH, PKGUtils.getUserId(uid));
        return pid > 0 && app != null && app.getUid() == uid && PKGUtils.isSystemApp(app.getApplicationInfo())
                && app.getProcessRecords().stream().anyMatch(process -> process.getPid() == pid
                && process.getRunningUid() == uid && BLUETOOTH.equals(process.getProcessName()));
    }

    private static void installExplicitReceiver(ClassLoader loader) {
        try {
            var manager = XposedHelpers.findClass("com.android.server.media.MediaSessionService$SessionManagerImpl", loader);
            var holder = XposedHelpers.findClass("com.android.server.media.MediaButtonReceiverHolder", loader);
            var dispatch = XposedHelpers.findMethodExact(manager, "dispatchMediaKeyEventLocked",
                    String.class, int.class, int.class, boolean.class, KeyEvent.class, boolean.class);
            var send = XposedHelpers.findMethodExact(holder, "send", Context.class, KeyEvent.class, String.class,
                    int.class, PendingIntent.OnFinished.class, Handler.class, long.class);
            var component = XposedHelpers.findField(holder, "mComponentName");
            var pendingIntent = XposedHelpers.findField(holder, "mPendingIntent");
            var userId = XposedHelpers.findField(holder, "mUserId");
            if (dispatch.getReturnType() != void.class || send.getReturnType() != boolean.class
                    || component.getType() != ComponentName.class || pendingIntent.getType() != PendingIntent.class
                    || userId.getType() != int.class) return;
            XposedBridge.hookMethod(send, new AbstractMethodHook() {
                @Override protected void beforeMethod(MethodHookParam param) throws IllegalAccessException {
                    KeyEvent key = SELECTING_MEDIA_KEY.get();
                    if (key == null || key != param.args[1] || pendingIntent.get(param.thisObject) != null
                            || !(component.get(param.thisObject) instanceof ComponentName selected)) return;
                    String pkg = selected.getPackageName();
                    int user = userId.getInt(param.thisObject);
                    var target = AppService.getCached(pkg, user);
                    if (target == null || target.getUserId() != user || !FrozenUidIndex.matchesExclusiveOwner(
                            target.getUid(), pkg, target.freezeGeneration())) return;
                    var ticket = UnfreezeTicket.authorize(target, UnfreezeTicket.Authorization.HARDWARE_MEDIA_KEY);
                    if (ticket != null) {
                        param.setObjectExtra("cf.mediaScope", UnfreezeTicket.enter(ticket));
                        dispatch(param, target, key, ticket, selected.flattenToShortString());
                    }
                }

                @Override protected void afterMethod(MethodHookParam param) {
                    if (param.getObjectExtra("cf.mediaScope") instanceof UnfreezeTicket.Scope scope) scope.close();
                    if (param.getObjectExtra("cf.mediaKey") instanceof UnfreezeTicket ticket)
                        ticket.log("dispatch_return", " sent="
                                + (!param.hasThrowable() && Boolean.TRUE.equals(param.getResult())));
                }
            });
            XposedBridge.hookMethod(dispatch, new AbstractMethodHook() {
                @Override protected void beforeMethod(MethodHookParam param) {
                    param.setObjectExtra("cf.mediaSelection", new MediaSelection(SELECTING_MEDIA_KEY.get()));
                    if (param.args[4] instanceof KeyEvent key && isPlaybackKey(key.getKeyCode())
                            && trustedInput(param.args)) SELECTING_MEDIA_KEY.set(key);
                    else SELECTING_MEDIA_KEY.remove();
                }

                @Override protected void afterMethod(MethodHookParam param) {
                    if (!(param.getObjectExtra("cf.mediaSelection") instanceof MediaSelection selection)) return;
                    if (selection.previous() == null) SELECTING_MEDIA_KEY.remove();
                    else SELECTING_MEDIA_KEY.set(selection.previous());
                }
            });
        } catch (RuntimeException | LinkageError unavailable) {
            Log.i("硬件媒体按键 -> 无会话回退入口不可用，沿用系统派发");
        }
    }

    private static void dispatch(MethodHookParam param, AppRecord target, KeyEvent key,
                                 UnfreezeTicket ticket, String endpoint) {
        param.setObjectExtra("cf.mediaKey", ticket);
        ticket.log("dispatch", " keyCode=" + key.getKeyCode() + " keyAction=" + key.getAction()
                + " endpoint=" + endpoint);
        CFreezerHandler.postAuthorizedComponentWake(target, "硬件媒体按键", HARDWARE_KEY_WINDOW_MS, ticket);
    }

    static boolean isPlaybackKey(int keyCode) {
        return switch (keyCode) {
            case KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                    KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_STOP, KeyEvent.KEYCODE_MEDIA_NEXT,
                    KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_REWIND,
                    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> true;
            default -> false;
        };
    }

    private record MediaSelection(KeyEvent previous) {}
}

package nep.timeline.cfreezer.hook.threads;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;

import nep.timeline.cfreezer.hook.GlobalVars;
import nep.timeline.cfreezer.hook.log.Log;

public class Handlers {
    public static final Handler network = makeHandler("Network");
    public static final Handler audio = makeHandler("Audio");
    public static final Handler location = makeHandler("Location");
    public static final Handler rekernel = makeHandler("ReKernel");
    /** Window/overlay bookkeeping: separate from the freeze queues so WMS calls never wait on them. */
    public static final Handler overlay = makeHandler("Overlay");
    public static final Handler activity = makeHandler("ActivityState");
    public static final Handler audioProbe = makeHandlerBackground("AudioProbe");
    public static final Handler jobDeferral = makeHandler("JobDeferral");
    public static final Handler log = makeHandlerBackground("Log");
    public static final Handler config = makeHandlerBackground("Config");
    /** Own thread: Doze sampling must not queue behind config reloads or root commands. */
    public static final Handler doze = makeHandlerBackground("Doze");
    /** Own thread: a ContentResolver call into the manager process can block for seconds. */
    public static final Handler binder = makeHandlerBackground("Binder");

    public static Handler makeHandlerForeground(String str) {
        return makeHandlerForeground(str, false);
    }

    public static Handler makeHandlerForeground(String str, boolean async) {
        if (async)
            return Handler.createAsync(makeLooperForeground(str));
        else
            return new Handler(makeLooperForeground(str));
    }

    public static Handler makeHandler(String str) {
        return makeHandler(str, false);
    }

    public static Handler makeHandler(String str, boolean async) {
        if (async)
            return Handler.createAsync(makeLooper(str));
        else
            return new Handler(makeLooper(str));
    }

    public static Handler makeHandlerBackground(String str) {
        return makeHandlerBackground(str, false);
    }

    public static Handler makeHandlerBackground(String str, boolean async) {
        if (async)
            return Handler.createAsync(makeLooperBackground(str));
        else return new Handler(makeLooperBackground(str));
    }

    public static Looper makeLooperForeground(String str) {
        HandlerThread handlerThread = new HandlerThread(GlobalVars.TAG + "-" + str, Process.THREAD_PRIORITY_FOREGROUND);
        handlerThread.setUncaughtExceptionHandler((t, e) -> Log.e("线程 " + t.getName() + " 出现异常: " + e));
        handlerThread.start();
        return handlerThread.getLooper();
    }

    public static Looper makeLooperBackground(String str) {
        HandlerThread handlerThread = new HandlerThread(GlobalVars.TAG + "-" + str, Process.THREAD_PRIORITY_BACKGROUND);
        handlerThread.setUncaughtExceptionHandler((t, e) -> Log.e("线程 " + t.getName() + " 出现异常: " + e));
        handlerThread.start();
        return handlerThread.getLooper();
    }

    public static Looper makeLooper(String str) {
        HandlerThread handlerThread = new HandlerThread(GlobalVars.TAG + "-" + str);
        handlerThread.setUncaughtExceptionHandler((t, e) -> Log.e("线程 " + t.getName() + " 出现异常: " + e));
        handlerThread.start();
        return handlerThread.getLooper();
    }
}

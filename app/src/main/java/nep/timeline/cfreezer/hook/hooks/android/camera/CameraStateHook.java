package nep.timeline.cfreezer.hook.hooks.android.camera;

import android.app.AppOpsManager;
import android.os.UserHandle;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.framework.MethodHook;
import nep.timeline.cfreezer.hook.handlers.CameraHandler;
import nep.timeline.cfreezer.hook.services.AppService;

public class CameraStateHook extends MethodHook {
    private static final int OP_CAMERA_FALLBACK = 26;
    private static volatile int cachedCameraOp = Integer.MIN_VALUE;

    public CameraStateHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    public String getTargetClass() {
        return "com.android.server.appop.AppOpsService";
    }

    @Override
    public String getTargetMethod() {
        return "startOperation";
    }

    @Override
    public Object[] getTargetParam() {
        return new Object[] {};
    }

    @Override
    public boolean shouldHookAllMethods() {
        return true;
    }

    @Override
    public XC_MethodHook getTargetHook() {
        return new AbstractMethodHook() {
            @Override
            protected void afterMethod(MethodHookParam param) {
                CameraOp op = CameraOp.from(param.args);
                if (op != null && !param.hasThrowable() && operationStarted(param.getResult()))
                    CameraHandler.started(op.appRecord, op.cameraId);
            }
        };
    }

    private static boolean operationStarted(Object result) {
        if (result != null && "android.app.SyncNotedAppOp".equals(result.getClass().getName()))
            result = XposedHelpers.callMethod(result, "getOpMode");
        return result instanceof Integer mode && mode == AppOpsManager.MODE_ALLOWED;
    }

    public static class Finish extends MethodHook {
        public Finish(ClassLoader classLoader) {
            super(classLoader);
        }

        @Override
        public String getTargetClass() {
            return "com.android.server.appop.AppOpsService";
        }

        @Override
        public String getTargetMethod() {
            return "finishOperation";
        }

        @Override
        public Object[] getTargetParam() {
            return new Object[] {};
        }

        @Override
        public boolean shouldHookAllMethods() {
            return true;
        }

        @Override
        public XC_MethodHook getTargetHook() {
            return new AbstractMethodHook() {
                @Override
                protected void beforeMethod(MethodHookParam param) {
                    CameraOp op = CameraOp.from(param.args);
                    if (op != null)
                        CameraHandler.stopped(op.appRecord, op.cameraId);
                }
            };
        }
    }

    private static final class CameraOp {
        private final AppRecord appRecord;
        private final String cameraId;

        private CameraOp(AppRecord appRecord, String cameraId) {
            this.appRecord = appRecord;
            this.cameraId = cameraId;
        }

        static CameraOp from(Object[] args) {
            if (args == null || args.length == 0)
                return null;

            int cameraOp = cameraOp();
            int opIndex = -1;
            for (int i = 0; i < args.length; i++) {
                if (args[i] instanceof Integer && ((Integer) args[i]) == cameraOp) {
                    opIndex = i;
                    break;
                }
            }
            if (opIndex < 0)
                return null;

            int uid = -1;
            String packageName = null;
            for (int i = opIndex + 1; i < args.length; i++) {
                Object arg = args[i];
                if (uid < 0 && arg instanceof Integer && ((Integer) arg) > 0)
                    uid = (Integer) arg;
                else if (packageName == null && arg instanceof String && ((String) arg).contains("."))
                    packageName = (String) arg;
            }

            if (uid <= 0 || packageName == null)
                return null;

            AppRecord appRecord = AppService.get(packageName, UserHandle.getUserHandleForUid(uid).hashCode());
            if (appRecord == null)
                return null;

            return new CameraOp(appRecord, packageName + "#" + uid);
        }

        private static int cameraOp() {
            int cached = cachedCameraOp;
            if (cached != Integer.MIN_VALUE)
                return cached;
            synchronized (CameraStateHook.class) {
                cached = cachedCameraOp;
                if (cached != Integer.MIN_VALUE)
                    return cached;
                try {
                    Class<?> appOpsManager = Class.forName("android.app.AppOpsManager");
                    cached = XposedHelpers.getStaticIntField(appOpsManager, "OP_CAMERA");
                } catch (Throwable ignored) {
                    cached = OP_CAMERA_FALLBACK;
                }
                cachedCameraOp = cached;
                return cached;
            }
        }
    }
}

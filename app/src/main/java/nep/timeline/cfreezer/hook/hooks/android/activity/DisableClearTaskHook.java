package nep.timeline.cfreezer.hook.hooks.android.activity;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.framework.MethodHook;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.hook.utils.TaskRemovalPolicy;

public class DisableClearTaskHook extends MethodHook {
    public DisableClearTaskHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    public String getTargetClass() {
        return "com.android.server.wm.ActivityTaskManagerService";
    }

    @Override
    public String getTargetMethod() {
        return "removeTask";
    }

    @Override
    public Object[] getTargetParam() {
        return new Object[] { int.class };
    }

    @Override
    public XC_MethodHook getTargetHook() {
        return new AbstractMethodHook() {
            @Override
            protected void beforeMethod(MethodHookParam param) {
                Object task = findTask(param.thisObject, (int) param.args[0]);
                if (!TaskRemovalPolicy.shouldBlockTaskRemoval(task)) {
                    return;
                }
                Log.d("Block clear task card: " + TaskRemovalPolicy.packageNameFromTask(task));
                param.setResult(false);
            }
        };
    }

    private static Object findTask(Object activityTaskManagerService, int taskId) {
        try {
            Object root = XposedHelpers.getObjectField(activityTaskManagerService, "mRootWindowContainer");
            if (root == null) {
                return null;
            }
            try {
                return XposedHelpers.callMethod(root, "anyTaskForId", taskId);
            } catch (Throwable ignored) {
                return XposedHelpers.callMethod(root, "anyTaskForId", taskId, 0);
            }
        } catch (Throwable ignored) {
            return null;
        }
    }
}

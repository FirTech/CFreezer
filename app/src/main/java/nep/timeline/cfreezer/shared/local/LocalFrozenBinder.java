package nep.timeline.cfreezer.shared.local;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.RemoteException;
import android.os.UserHandle;
import android.provider.Settings;

import java.util.List;
import java.util.StringJoiner;

import nep.timeline.cfreezer.shared.binders.FrozenInterface;
import nep.timeline.cfreezer.shared.util.CFreezerLogFormatter;
import nep.timeline.cfreezer.GlobalVars;
import nep.timeline.cfreezer.constant.CommonConstants;
import nep.timeline.cfreezer.utils.PackageUtils;

public class LocalFrozenBinder extends FrozenInterface.Stub {
    private final Context context;

    public LocalFrozenBinder(Context context) {
        this.context = context.getApplicationContext();
    }

    @Override
    public void temporaryUnfreezeWithUID(int uid, String reason) throws RemoteException {
        setFrozen(uid, false, "临时解冻", "原因=" + reason, true);
    }

    @Override
    public void temporaryUnfreeze(String packageName, int userId, String reason) throws RemoteException {
        int uid = resolveUid(packageName, userId);
        setFrozen(uid, false, "临时解冻", "原因=" + reason, true);
    }

    @Override
    public void temporaryUnfreezeWithUIDAndInterval(int uid, String reason, long interval) throws RemoteException {
        setFrozen(uid, false, "临时解冻", "原因=" + reason + " 保持=" + interval + "ms", true);
        AdvancedRuntimeController.scheduleFreezeUid(context, uid, interval);
    }

    @Override
    public void temporaryUnfreezeWithInterval(String packageName, int userId, String reason, long interval) throws RemoteException {
        int uid = resolveUid(packageName, userId);
        setFrozen(uid, false, "临时解冻", "原因=" + reason + " 保持=" + interval + "ms", true);
        AdvancedRuntimeController.scheduleFreezeUid(context, uid, interval);
    }

    @Override
    public void freezerWithUID(int uid) throws RemoteException {
        if (!CoreActivation.isActive(context) || !shouldFreezeUid(context, uid))
            return;
        String[] packages = context.getPackageManager().getPackagesForUid(uid);
        if (packages == null)
            return;
        int userId = UserHandle.getUserHandleForUid(uid).hashCode();
        for (String packageName : packages)
            CoreFreezeCommand.request(context, packageName, userId, true);
    }

    @Override
    public void freezer(String packageName, int userId) throws RemoteException {
        if (CoreActivation.isActive(context) && shouldFreezePackage(context, packageName, userId))
            CoreFreezeCommand.request(context, packageName, userId, true);
    }

    @Override
    public void thawWithUID(int uid) throws RemoteException {
        setFrozen(uid, false, "解冻", "", true);
    }

    @Override
    public void thaw(String packageName, int userId) throws RemoteException {
        int uid = resolveUid(packageName, userId);
        if (!setFrozen(uid, false, "解冻", "原因=手动", true) && CoreActivation.isActive(context))
            CoreFreezeCommand.request(context, packageName, userId, false);
    }

    private boolean setFrozen(int uid, boolean frozen, String action, String extraDetail, boolean useFreshProcessSnapshot) {
        if (!CoreActivation.isActive(context))
            return false;
        if (uid <= 0) {
            OperationLogger.warn(action, "uid=" + uid, "result=invalid_uid");
            return false;
        }
        if (!frozen) {
            AdvancedRuntimeController.cancelUidTasks(uid);
        }
        if (frozen && LocalProcessTools.isSystemSharedUid(uid)) {
            OperationLogger.warn(action, targetForUid(uid), "result=skip reason=system_shared_uid uid=" + uid);
            return false;
        }
        List<LocalProcessTools.ProcessInfo> processes = useFreshProcessSnapshot
                ? LocalProcessTools.listProcessesFresh()
                : LocalProcessTools.listProcesses();
        if (processes.isEmpty()) {
            OperationLogger.warn(action, targetForUid(uid), "result=no_process uid=" + uid);
            return false;
        }

        StringJoiner pids = new StringJoiner(" ");
        boolean success = false;
        boolean uidScopedOperation = usesUidScopedOperation();
        boolean attempted = false;
        for (LocalProcessTools.ProcessInfo process : processes) {
            if (process.uid != uid) {
                continue;
            }
            if (uidScopedOperation && attempted) {
                pids.add(String.valueOf(process.pid));
                continue;
            }
            attempted = true;
            if (LocalProcessTools.setFrozenQuiet(uid, process.pid, frozen)) {
                pids.add(String.valueOf(process.pid));
                success = true;
            }
        }
        if (success) {
            String detail = appendDetail(extraDetail, "uid=" + uid + " pid=" + pids);
            if (frozen) {
                detail += " mode=" + CFreezerLogFormatter.modeDetail(currentFreezeMethod(), currentPreferV2Mode());
            }
            OperationLogger.info(successAction(action, frozen), targetForUid(uid), detail);
            // The core ledger only knows about freezes it performed itself. A successful local
            // write must be reported, otherwise the core's launch-recovery hook never thaws this
            // application and it hangs on its splash screen (orphan freeze, 2026-10-12).
            reportStateToCore(uid, frozen);
        } else {
            OperationLogger.warn(frozen ? "冻结失败" : "解冻失败", targetForUid(uid), "uid=" + uid);
        }

        return success;
    }

    /**
     * Mirrors a successful local cgroup write into the core ledger through the existing
     * broadcast command channel, so the system_server side can keep the application's
     * frozen flag and launch-recovery decisions coherent with the real state.
     */
    private void reportStateToCore(int uid, boolean frozen) {
        try {
            String[] packages = context.getPackageManager().getPackagesForUid(uid);
            if (packages == null || packages.length == 0) {
                return;
            }
            int userId = UserHandle.getUserHandleForUid(uid).hashCode();
            CoreFreezeCommand.request(context, packages[0], userId, frozen);
        } catch (Throwable ignored) {
            // The core remains the safe fallback; a missed report only leaves the old behaviour
            // for this one transition.
        }
    }

    private static boolean usesUidScopedOperation() {
        if (GlobalVars.globalSettings == null) {
            return false;
        }
        int method = AdvancedRuntimePolicy.normalizeFreezeMethod(GlobalVars.globalSettings.freezeMethod);
        return method == AdvancedRuntimePolicy.FREEZE_METHOD_V1
                || (method == AdvancedRuntimePolicy.FREEZE_METHOD_V2
                && AdvancedRuntimePolicy.normalizePreferV2Mode(GlobalVars.globalSettings.preferV2Mode) == 1);
    }

    private static String successAction(String action, boolean frozen) {
        if (action != null && !action.isEmpty() && !"冻结".equals(action) && !"解冻".equals(action)) {
            return action + "成功";
        }
        return frozen ? "冻结成功" : "解冻成功";
    }

    private static String appendDetail(String first, String second) {
        if (first == null || first.isEmpty()) {
            return second;
        }
        return first + " " + second;
    }

    private int resolveUid(String packageName, int userId) {
        return LocalPackageTools.getPackageUid(context, packageName, userId);
    }

    private String targetForUid(int uid) {
        String[] packages = context.getPackageManager().getPackagesForUid(uid);
        if (packages == null || packages.length == 0) {
            return "uid=" + uid;
        }
        return appTarget(packages[0], UserHandle.getUserHandleForUid(uid).hashCode());
    }

    private String appTarget(String packageName, int userId) {
        String label = LocalPackageTools.getApplicationLabel(context, packageName, userId);
        return CFreezerLogFormatter.appTarget(label, packageName);
    }

    private static int currentFreezeMethod() {
        return GlobalVars.globalSettings == null ? 0 : GlobalVars.globalSettings.freezeMethod;
    }

    private static int currentPreferV2Mode() {
        return GlobalVars.globalSettings == null ? 0 : GlobalVars.globalSettings.preferV2Mode;
    }

    static boolean shouldFreezeUid(Context context, int uid) {
        if (context == null || uid <= 0) {
            return false;
        }
        String[] packages = context.getPackageManager().getPackagesForUid(uid);
        if (packages == null || packages.length == 0) {
            return true;
        }
        int userId = UserHandle.getUserHandleForUid(uid).hashCode();
        for (String packageName : packages) {
            if (!shouldFreezePackage(context, packageName, userId)) {
                return false;
            }
        }
        return true;
    }

    static boolean shouldFreezePackage(Context context, String packageName, int userId) {
        if (context == null || packageName == null) {
            return false;
        }
        if (CommonConstants.NATIVE_PACKAGE_NAME.equals(packageName)) {
            return false;
        }
        PackageInfo packageInfo = PackageUtils.getPackageInfoAsUser(context.getPackageManager(), packageName, 0, userId);
        if (packageInfo == null) {
            return false;
        }
        boolean systemApp = PackageUtils.isSystemUIChecker(context, packageInfo);
        if (systemApp && !LocalProcessTools.supportsSystemApplicationFreezeMethod(currentFreezeMethod())) {
            return false;
        }
        String key = PackageUtils.toConfigKey(userId, packageName, true);
        if (!AdvancedRuntimePolicy.shouldFreezeTarget(key, systemApp, GlobalVars.applicationSettings)) {
            return false;
        }
        // The local path writes cgroup state directly, bypassing the core's eligibility checks.
        // Apply the same dynamic protection the core applies, or a locally frozen application
        // (for example an enabled accessibility service) becomes an orphan freeze the core's
        // launch recovery cannot thaw. See docs/device-validation/orphan-freeze-launch-20261012.
        boolean forceNoExempt = GlobalVars.applicationSettings != null
                && GlobalVars.applicationSettings.forceNoExemptApps != null
                && GlobalVars.applicationSettings.forceNoExemptApps.contains(key);
        return LocalFreezeProtectionPolicy.protectedReason(
                isCurrentInputMethod(context, packageName),
                hasEnabledAccessibilityService(context, packageName),
                forceNoExempt
        ) == null;
    }

    private static boolean isCurrentInputMethod(Context context, String packageName) {
        try {
            String flattened = Settings.Secure.getString(
                    context.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
            ComponentName componentName = ComponentName.unflattenFromString(flattened);
            return componentName != null && packageName.equals(componentName.getPackageName());
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean hasEnabledAccessibilityService(Context context, String packageName) {
        try {
            String flattenedServices = Settings.Secure.getString(
                    context.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (flattenedServices == null || flattenedServices.isEmpty()) {
                return false;
            }
            for (String service : flattenedServices.split(":")) {
                ComponentName componentName = ComponentName.unflattenFromString(service);
                if (componentName != null && packageName.equals(componentName.getPackageName())) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }
}

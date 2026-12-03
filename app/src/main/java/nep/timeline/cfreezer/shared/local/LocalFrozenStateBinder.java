package nep.timeline.cfreezer.shared.local;

import android.content.Context;
import android.os.RemoteException;

import java.util.List;

import nep.timeline.cfreezer.shared.local.AdvancedRuntimePolicy;
import nep.timeline.cfreezer.GlobalVars;
import nep.timeline.cfreezer.shared.binders.FrozenStateInterface;

public class LocalFrozenStateBinder extends FrozenStateInterface.Stub {
    private final Context context;

    public LocalFrozenStateBinder(Context context) {
        this.context = context.getApplicationContext();
    }

    @Override
    public String isFrozen(String packageName, int userId) throws RemoteException {
        int uid = resolveUid(packageName, userId);
        if (uid <= 0) {
            return "NOT_FROZEN [NO_UID] PROCESS_COUNT [0] RSS [0]";
        }
        List<LocalProcessTools.ProcessInfo> processes = LocalProcessTools.listProcessesByUid(uid);
        if (processes.isEmpty()) {
            return "NOT_FROZEN [NO_PROCESS] PROCESS_COUNT [0] RSS [0]";
        }
        int frozen = 0;
        long rss = 0;
        for (LocalProcessTools.ProcessInfo process : processes) {
            if (LocalProcessTools.isFrozen(process)) {
                frozen++;
            }
            rss += process.rssKb;
        }
        if (frozen > 0) {
            return formatFrozenState(frozen, processes.size(), freezeMethod(), rss);
        }
        return "NOT_FROZEN [RUNNING] PROCESS_COUNT [" + processes.size() + "] RSS [" + rss + "]";
    }

    static String formatFrozenState(int frozen, int total, int freezeMethod, long rss) {
        return freezeMethodName(freezeMethod) + "(" + frozen + "/" + total + ") RSS [" + rss + "]";
    }

    private static String freezeMethodName(int freezeMethod) {
        return switch (AdvancedRuntimePolicy.normalizeFreezeMethod(freezeMethod)) {
            case AdvancedRuntimePolicy.FREEZE_METHOD_V2 -> "V2";
            case AdvancedRuntimePolicy.FREEZE_METHOD_V1 -> "V1";
            case AdvancedRuntimePolicy.FREEZE_METHOD_SIGSTOP -> "SIGSTOP";
            default -> "AUTO";
        };
    }

    private static int freezeMethod() {
        if (GlobalVars.globalSettings == null) {
            return AdvancedRuntimePolicy.FREEZE_METHOD_AUTO;
        }
        return AdvancedRuntimePolicy.normalizeFreezeMethod(GlobalVars.globalSettings.freezeMethod);
    }

    private int resolveUid(String packageName, int userId) {
        return LocalPackageTools.getPackageUid(context, packageName, userId);
    }
}

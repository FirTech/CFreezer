package nep.timeline.cfreezer.shared.local;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.RemoteException;
import android.os.UserHandle;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.Map;

import nep.timeline.cfreezer.shared.binders.ApplicationInterface;

public class LocalApplicationBinder extends ApplicationInterface.Stub {
    private final PackageManager packageManager;

    public LocalApplicationBinder(Context context) {
        this.packageManager = context.getApplicationContext().getPackageManager();
    }

    @Override
    public List<String> getRunningApplication() throws RemoteException {
        Set<String> running = new LinkedHashSet<>();
        Set<Integer> resolvedUids = new HashSet<>();
        for (LocalProcessTools.ProcessInfo process : LocalProcessTools.listProcesses()) {
            if (!resolvedUids.add(process.uid)) {
                continue;
            }
            String[] packages = packageManager.getPackagesForUid(process.uid);
            if (packages == null) {
                continue;
            }
            int userId = UserHandle.getUserHandleForUid(process.uid).hashCode();
            for (String packageName : packages) {
                running.add(packageName + ":" + userId + ":" + process.uid);
            }
        }
        return new ArrayList<>(running);
    }

    @Override
    public List<String> getRunningApplicationState() throws RemoteException {
        Map<Integer, RunningUidState> states = new LinkedHashMap<>();
        for (LocalProcessTools.ProcessInfo process : LocalProcessTools.listProcessesForMonitor()) {
            if (process.uid <= 0) {
                continue;
            }
            RunningUidState state = states.computeIfAbsent(process.uid, RunningUidState::new);
            state.processCount++;
            state.rssKb += process.rssKb;
            if (LocalProcessTools.isFrozen(process)) {
                state.frozenProcessCount++;
            }
        }

        List<String> running = new ArrayList<>();
        for (RunningUidState state : states.values()) {
            String[] packages = packageManager.getPackagesForUid(state.uid);
            if (packages == null) {
                continue;
            }
            int userId = UserHandle.getUserHandleForUid(state.uid).hashCode();
            for (String packageName : packages) {
                running.add(packageName
                        + ":" + userId
                        + ":" + state.uid
                        + ":" + state.processCount
                        + ":" + state.frozenProcessCount
                        + ":" + state.rssKb);
            }
        }
        return running;
    }

    @Override
    public String getDashboardSnapshot() throws RemoteException {
        return null;
    }

    private static final class RunningUidState {
        private final int uid;
        private int processCount;
        private int frozenProcessCount;
        private long rssKb;

        private RunningUidState(int uid) {
            this.uid = uid;
        }
    }
}

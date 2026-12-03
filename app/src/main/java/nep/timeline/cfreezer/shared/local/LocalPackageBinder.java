package nep.timeline.cfreezer.shared.local;

import android.content.Context;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Process;
import android.os.RemoteException;
import android.os.UserHandle;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import nep.timeline.cfreezer.shared.binders.PackageInterface;
import rikka.parcelablelist.ParcelableListSlice;

public class LocalPackageBinder extends PackageInterface.Stub {
    private final Context context;
    private final PackageManager packageManager;

    public LocalPackageBinder(Context context) {
        this.context = context.getApplicationContext();
        this.packageManager = this.context.getPackageManager();
    }

    @Override
    public ParcelableListSlice<PackageInfo> getInstalledPackagesAsUser(int flags, int userId) {
        if (userId == Process.myUserHandle().hashCode()) {
            return new ParcelableListSlice<>(packageManager.getInstalledPackages(flags));
        }
        if (userId < 0 || userId > Integer.MAX_VALUE / 100_000)
            return null;

        Set<String> packages = profilePackages(userId);
        if (packages == null)
            return null;

        // Package metadata is shared across profiles. Read it only for packages whose presence
        // in the requested profile has already been verified by the package manager.
        List<PackageInfo> catalog = new ArrayList<>(packages.size());
        for (String packageName : packages) {
            try {
                catalog.add(packageManager.getPackageInfo(packageName,
                        flags | PackageManager.MATCH_UNINSTALLED_PACKAGES));
            } catch (PackageManager.NameNotFoundException ignored) {
                // A package can disappear between enumeration and metadata lookup.
            }
        }
        return new ParcelableListSlice<>(catalog);
    }

    private Set<String> profilePackages(int userId) {
        if (RootCommandExecutor.isRootGrantedOrCached()) {
            boolean xspace = userId == 999 && "Xiaomi".equalsIgnoreCase(Build.MANUFACTURER);
            // XSpace's framework packages support the profile but are not user-created clones.
            String command = xspace ? "cmd package query-activities --components --user " + userId
                    + " -a android.intent.action.MAIN -c android.intent.category.LAUNCHER"
                    : "pm list packages --user " + userId;
            RootCommandExecutor.Result result = RootCommandExecutor.runQuiet(command);
            if (result.isSuccess())
                return parseProfilePackages(result.getOut(), xspace);
        }

        LauncherApps launcher = context.getSystemService(LauncherApps.class);
        if (launcher == null)
            return null;
        UserHandle handle = UserHandle.getUserHandleForUid(userId * 100_000);
        try {
            Set<String> packages = new LinkedHashSet<>();
            for (LauncherActivityInfo activity : launcher.getActivityList(null, handle)) {
                if (handle.equals(UserHandle.getUserHandleForUid(activity.getApplicationInfo().uid)))
                    packages.add(activity.getComponentName().getPackageName());
            }
            // A limited LauncherApps result cannot prove the profile is empty.
            return packages.isEmpty() ? null : packages;
        } catch (RuntimeException inaccessible) {
            return null;
        }
    }

    static Set<String> parseProfilePackages(List<String> lines, boolean components) {
        Set<String> packages = new LinkedHashSet<>();
        for (String line : lines) {
            String value = line.trim();
            if (components) {
                int separator = value.indexOf('/');
                if (separator < 1 || separator == value.length() - 1)
                    continue;
                value = value.substring(0, separator);
            } else {
                if (!value.startsWith("package:"))
                    continue;
                value = value.substring("package:".length());
            }
            if (!value.isEmpty() && value.chars().allMatch(c ->
                    Character.isLetterOrDigit(c) || c == '.' || c == '_'))
                packages.add(value);
        }
        return packages;
    }

    @Override
    public PackageInfo getPackageInfoAsUser(String packageName, int flags, int userId) throws RemoteException {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                return packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags));
            }
            return packageManager.getPackageInfo(packageName, flags);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    @Override
    public String[] getPackagesForUid(int uid) throws RemoteException {
        return packageManager.getPackagesForUid(uid);
    }
}

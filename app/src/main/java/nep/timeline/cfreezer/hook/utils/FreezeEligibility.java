package nep.timeline.cfreezer.hook.utils;

import nep.timeline.cfreezer.hook.CommonConstants;
import nep.timeline.cfreezer.hook.configs.checkers.AppConfigs;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.services.ActivityManagerService;
import nep.timeline.cfreezer.shared.util.HardProtectionPolicy;

/** Centralizes targets that must never reach a freezer operation. */
public final class FreezeEligibility {
    public static final String CONTROL_APPLICATION_PACKAGE = "nep.timeline.cfreezer";

    public enum Reason {
        ELIGIBLE,
        CONTROL_APPLICATION,
        HARD_SYSTEM_TARGET,
        POLICY_PROTECTED
    }

    public static final class Decision {
        private final boolean eligible;
        private final Reason reason;
        private final boolean exclusiveUid;

        public Decision(boolean eligible, Reason reason) {
            this(eligible, reason, false);
        }

        Decision(boolean eligible, Reason reason, boolean exclusiveUid) {
            this.eligible = eligible;
            this.reason = reason;
            this.exclusiveUid = exclusiveUid;
        }

        public boolean exclusiveUid() {
            return exclusiveUid;
        }

        public boolean eligible() {
            return eligible;
        }

        public Reason reason() {
            return reason;
        }
    }

    private FreezeEligibility() {
    }

    public static Decision forRecord(AppRecord appRecord) {
        if (appRecord == null)
            return new Decision(false, Reason.POLICY_PROTECTED);
        String packageName = appRecord.getPackageName();
        int userId = appRecord.getUserId();
        return evaluate(
                packageName,
                userId,
                appRecord.getUid(),
                PKGUtils.isSystemApp(appRecord.getApplicationInfo()),
                AppConfigs.isBlackSystemApp(packageName, userId),
                appRecord.protectedReason(),
                ActivityManagerService.getPackagesForUid(appRecord.getUid())
        );
    }

    public static Decision evaluate(
            String packageName,
            int userId,
            int uid,
            boolean systemApp,
            boolean blacklistedSystemApp,
            String protectedReason,
            String[] packagesForUid
    ) {
        if (containsControlPackage(packageName, packagesForUid))
            return new Decision(false, Reason.CONTROL_APPLICATION);
        if (containsHardSystemTarget(packageName, packagesForUid))
            return new Decision(false, Reason.HARD_SYSTEM_TARGET);
        if (protectedReason != null)
            return new Decision(false, Reason.POLICY_PROTECTED);
        boolean exclusiveUid = packagesForUid != null && packagesForUid.length == 1
                && packageName != null && packageName.equals(packagesForUid[0]);
        return new Decision(true, Reason.ELIGIBLE, exclusiveUid);
    }

    public static boolean isControlApplication(String packageName) {
        return CONTROL_APPLICATION_PACKAGE.equals(packageName);
    }

    private static boolean containsControlPackage(String packageName, String[] packagesForUid) {
        return isControlApplication(packageName) || containsPackage(packagesForUid, CONTROL_APPLICATION_PACKAGE);
    }

    private static boolean containsHardSystemTarget(String packageName, String[] packagesForUid) {
        return isHardSystemTarget(packageName);
    }

    private static boolean isHardSystemTarget(String packageName) {
        return HardProtectionPolicy.isHardProtectedPackage(packageName);
    }

    private static boolean containsPackage(String[] packages, String target) {
        if (packages == null)
            return false;
        for (String packageName : packages) {
            if (target.equals(packageName))
                return true;
        }
        return false;
    }
}

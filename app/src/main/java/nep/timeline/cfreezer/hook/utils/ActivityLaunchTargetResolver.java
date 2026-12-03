package nep.timeline.cfreezer.hook.utils;

public final class ActivityLaunchTargetResolver {
    private ActivityLaunchTargetResolver() {
    }

    public static String packageName(String componentPackage, String intentPackage, String resolvedActivityPackage) {
        if (isPresent(resolvedActivityPackage))
            return resolvedActivityPackage;
        if (isPresent(componentPackage))
            return componentPackage;
        return isPresent(intentPackage) ? intentPackage : null;
    }

    public static int userId(int requestUserId, int currentUserId) {
        return requestUserId >= 0 ? requestUserId : currentUserId;
    }

    public static int directCallerUid(int callingUid, int realCallingUid, int binderUid, boolean hasAppThread) {
        if (callingUid >= 0) {
            int realUid = realCallingUid >= 0 ? realCallingUid : binderUid;
            return realUid == callingUid ? callingUid : -1;
        }
        return hasAppThread && binderUid >= 10_000 && (realCallingUid < 0 || realCallingUid == binderUid)
                ? binderUid : -1;
    }

    private static boolean isPresent(String value) {
        return value != null && !value.isEmpty();
    }
}

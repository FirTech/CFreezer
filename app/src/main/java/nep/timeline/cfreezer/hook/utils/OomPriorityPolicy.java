package nep.timeline.cfreezer.hook.utils;

/** Guards exact LMKD adj writes for frozen user applications. */
public final class OomPriorityPolicy {
    public static final int ADJ_DEFAULT = Integer.MIN_VALUE;
    public static final int ADJ_MIN = 0;
    public static final int ADJ_MAX = 999;

    private OomPriorityPolicy() {
    }

    public static boolean isEligible(
            boolean systemApplication,
            boolean frozen,
            boolean exempt,
            int requestedAdj
    ) {
        return isEligible(systemApplication, frozen, exempt, false, requestedAdj);
    }

    public static boolean isEligible(
            boolean systemApplication,
            boolean frozen,
            boolean exempt,
            boolean hardProtected,
            int requestedAdj
    ) {
        return !systemApplication && frozen && !exempt && !hardProtected && isValidAdj(requestedAdj);
    }

    public static boolean shouldDispatchAfterFreeze(
            boolean oomEnabled,
            boolean systemApplication,
            boolean frozen,
            boolean exempt,
            int requestedAdj
    ) {
        return oomEnabled && isEligible(systemApplication, frozen, exempt, requestedAdj);
    }

    public static boolean isObservedAdjSatisfied(int requestedAdj, int observedAdj) {
        return isValidAdj(requestedAdj) && observedAdj >= ADJ_MIN && observedAdj <= requestedAdj;
    }

    public static boolean isValidAdj(int adj) {
        return adj >= ADJ_MIN && adj <= ADJ_MAX;
    }

    public static int resolveEffectiveAdj(int appAdj, int globalAdj) {
        if (isValidAdj(appAdj)) {
            return appAdj;
        }
        if (isValidAdj(globalAdj)) {
            return globalAdj;
        }
        return ADJ_DEFAULT;
    }
}

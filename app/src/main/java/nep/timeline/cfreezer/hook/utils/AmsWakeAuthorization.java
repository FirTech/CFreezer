package nep.timeline.cfreezer.hook.utils;

/** A process being visited by the OOM adjuster carries no permission to wake its UID. */
final class AmsWakeAuthorization {
    enum Decision { OUTSIDE_REEVALUATION, PLATFORM_ONLY, KEEP_FROZEN, RECOVER_TARGET }

    private AmsWakeAuthorization() {}

    static boolean matchesReevaluation(String source, String callbackSource, boolean identifiedScope) {
        if (!identifiedScope || !isReevaluationReason(callbackSource)) return false;
        if (callbackSource.equals(source)) return true;
        // Some builds expose these reasons only on the OOM pass, not on the optimizer callback.
        return requiresVerifiedScope(callbackSource) && (source == null || "UNKNOWN".equals(source));
    }

    static boolean requiresVerifiedScope(String source) {
        return "PROCESS_END".equals(source) || "ALLOWLIST".equals(source);
    }

    static boolean isAutostartVisibilityReevaluation(String source, String pass, boolean exactTargetInBatch) {
        if (!exactTargetInBatch || (source != null && !"UNKNOWN".equals(source))) return false;
        return "ACTIVITY".equals(pass) || "UI_VISIBILITY".equals(pass) || "OOM_ADJ_FOLLOW_UP".equals(pass);
    }

    static boolean isDirectReceiverTarget(String source, int receiverUid, int targetUid) {
        return "START_RECEIVER".equals(source) && receiverUid > 0 && receiverUid == targetUid;
    }

    static String legacyFullPassSource(String reason, boolean fromActivityTaskManager) {
        if ("updateOomAdj_processEnd".equals(reason)) return "PROCESS_END";
        if ("updateOomAdj_uiVisibility".equals(reason)) return "UI_VISIBILITY";
        if ("updateOomAdj_activityChange".equals(reason)) return "ACTIVITY";
        if (fromActivityTaskManager && "updateOomAdj_meh".equals(reason)) return "ACTIVITY";
        return null;
    }

    static boolean isReevaluationReason(String source) {
        if (source == null) return false;
        return switch (source) {
            case "ACTIVITY", "UI_VISIBILITY", "OOM_ADJ_FOLLOW_UP", "REMOVE_PROVIDER", "PROCESS_END",
                    "OOM_ADJ_RECONFIGURATION", "ALLOWLIST", "UID_IDLE", "REMOVE_TASK",
                    "RESTRICTION_CHANGE", "START_RECEIVER" -> true;
            default -> false;
        };
    }

    static Decision decide(boolean reevaluation, boolean canSkip, boolean ownsFrozenUid,
                           boolean targetAuthorized, int activeReceivers, boolean activeService,
                           boolean provenExitDependency) {
        if (!reevaluation) return Decision.OUTSIDE_REEVALUATION;
        if (!ownsFrozenUid) return Decision.PLATFORM_ONLY;
        if (targetAuthorized || activeReceivers > 0 || activeService || provenExitDependency)
            return Decision.RECOVER_TARGET;
        return canSkip && activeReceivers == 0 ? Decision.KEEP_FROZEN : Decision.PLATFORM_ONLY;
    }
}

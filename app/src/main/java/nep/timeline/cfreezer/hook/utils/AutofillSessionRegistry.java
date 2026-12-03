package nep.timeline.cfreezer.hook.utils;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import nep.timeline.cfreezer.hook.entity.AppRecord;

/**
 * Autofill provider sessions that are currently open. A session can last as long as the user keeps
 * a form on screen, far longer than the short provider-access window, so the provider has to stay
 * exempt from freezing until the framework removes the session.
 */
public final class AutofillSessionRegistry {
    private static final Map<String, Session> SESSIONS = new ConcurrentHashMap<>();

    private AutofillSessionRegistry() {
    }

    static String key(int userId, int sessionId) {
        return userId + ":" + sessionId;
    }

    /**
     * Records a session for this provider.
     *
     * @return true when this is the provider's first open session, i.e. it has to be thawed now
     */
    public static boolean start(int userId, int sessionId, String packageName) {
        if (packageName == null || packageName.isEmpty())
            return false;
        String key = key(userId, sessionId);
        Session existing = SESSIONS.get(key);
        if (existing != null && existing.packageName.equals(packageName))
            return false;
        SESSIONS.put(key, new Session(packageName, userId));
        return !hasActiveSession(packageName, userId, key);
    }

    /**
     * Removes a session.
     *
     * @return the package that lost its last session, or null when another session still holds it
     */
    public static String end(int userId, int sessionId) {
        String key = key(userId, sessionId);
        Session removed = SESSIONS.remove(key);
        if (removed == null)
            return null;
        return hasActiveSession(removed.packageName, removed.userId, null) ? null : removed.packageName;
    }

    public static void removeAllForPackage(String packageName, int userId) {
        SESSIONS.values().removeIf(session ->
                session.userId == userId && session.packageName.equals(packageName));
    }

    public static boolean hasActiveSession(String packageName, int userId) {
        return hasActiveSession(packageName, userId, null);
    }

    /** {@code skipKey} lets a caller ask "does anything else still hold it" after a removal. */
    private static boolean hasActiveSession(String packageName, int userId, String skipKey) {
        for (Map.Entry<String, Session> entry : SESSIONS.entrySet()) {
            if (skipKey != null && skipKey.equals(entry.getKey()))
                continue;
            Session session = entry.getValue();
            if (session.userId == userId && session.packageName.equals(packageName))
                return true;
        }
        return false;
    }

    public static int sessionCount() {
        return SESSIONS.size();
    }

    static void clear() {
        SESSIONS.clear();
    }

    private static final class Session {
        private final String packageName;
        private final int userId;

        private Session(String packageName, int userId) {
            this.packageName = packageName;
            this.userId = userId;
        }
    }

    /** Convenience for callers that already hold an {@link AppRecord}. */
    public static boolean hasActiveSession(AppRecord appRecord) {
        return appRecord != null
                && hasActiveSession(appRecord.getPackageName(), appRecord.getUserId());
    }
}

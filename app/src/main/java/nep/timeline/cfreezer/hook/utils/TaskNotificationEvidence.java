package nep.timeline.cfreezer.hook.utils;

import android.app.Notification;
import android.os.Build;
import android.os.Bundle;

import org.json.JSONException;
import org.json.JSONObject;

import nep.timeline.cfreezer.hook.utils.TaskNotificationWindow.Evidence;
import nep.timeline.cfreezer.hook.utils.TaskNotificationWindow.Kind;

/** Reads structured task signals on the worker thread. */
public final class TaskNotificationEvidence {
    private static final String XIAOMI_FOCUS = "miui.focus.param";
    private static final boolean HYPER_OS = "xiaomi".equalsIgnoreCase(Build.MANUFACTURER)
            || "redmi".equalsIgnoreCase(Build.MANUFACTURER) || "poco".equalsIgnoreCase(Build.MANUFACTURER);

    private TaskNotificationEvidence() {}

    public static Evidence from(Notification notification) {
        Bundle extras = notification.extras;
        if (extras == null || (notification.flags & Notification.FLAG_GROUP_SUMMARY) != 0)
            return null;
        String category = notification.category;
        // Media, calls and navigation already have independent runtime evidence.
        if (Notification.CATEGORY_TRANSPORT.equals(category) || Notification.CATEGORY_CALL.equals(category)
                || Notification.CATEGORY_NAVIGATION.equals(category) || extras.containsKey(Notification.EXTRA_MEDIA_SESSION))
            return null;

        boolean ongoing = (notification.flags & Notification.FLAG_ONGOING_EVENT) != 0;
        boolean foregroundService = (notification.flags & Notification.FLAG_FOREGROUND_SERVICE) != 0;
        boolean promoted = Build.VERSION.SDK_INT >= 36
                && (notification.flags & Notification.FLAG_PROMOTED_ONGOING) != 0;
        boolean progressCategory = Notification.CATEGORY_PROGRESS.equals(category);
        int max = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0);
        int progress = extras.getInt(Notification.EXTRA_PROGRESS, 0);
        if (extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false))
            return foregroundService ? new Evidence(Kind.INDETERMINATE, 0, 0, true, 0) : null;
        if (max > 0) {
            if (progress < 0 || progress >= max || !(ongoing || foregroundService || promoted || progressCategory))
                return null;
            return new Evidence(Kind.PROGRESS, progress, max, foregroundService || ongoing || promoted, 0);
        }

        if (HYPER_OS) {
            Evidence island = fromFocusPayload(extras.getString(XIAOMI_FOCUS));
            if (island != null) return island;
        }
        return promoted && ongoing ? new Evidence(Kind.LIVE_UPDATE, 0, 0, true, notification.when) : null;
    }

    static Evidence fromFocusPayload(String payload) {
        if (payload == null || payload.length() > 8192) return null;
        try {
            JSONObject params = new JSONObject(payload).optJSONObject("param_v2");
            if (params == null || !params.optBoolean("updatable") || params.optString("business").trim().isEmpty()
                    || (params.optJSONObject("param_island") == null && !params.has("ticker")))
                return null;
            return new Evidence(Kind.LIVE_UPDATE, 0, 0, true, payload.hashCode());
        } catch (JSONException malformed) {
            return null;
        }
    }
}

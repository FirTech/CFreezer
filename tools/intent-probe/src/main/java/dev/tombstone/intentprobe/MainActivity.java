package dev.tombstone.intentprobe;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.widget.TextView;

/**
 * Arms a fixed sequence of one-shot alarms as soon as it is created, so an automated run needs
 * no UI interaction. The alarms are owned by system_server, so they keep firing after this
 * application is frozen; every firing calls PendingIntentRecord.sendInner, the hook under test.
 *
 * <p>Re-arming is what makes an A/B run possible: this module removes every alarm of a UID when
 * that UID is frozen successfully ({@code FreezerService} calls
 * {@code ForceAppStandbyListener.removeAlarmsForUid}), so a probe that arms only on first create
 * loses its alarms the moment the freezer acts on it. Launching this activity again arms a fresh
 * sequence under a new {@code runId}, which is why every run is identified by {@code runId}.
 */
public final class MainActivity extends Activity {
    public static final String TAG = "IntentProbe";
    private static final int ALARM_COUNT = 60;
    private static final long FIRST_DELAY_MS = 45_000L;
    private static final long SPACING_MS = 10_000L;
    private static final String EXTRA_RUN_ID = "runId";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        TextView status = new TextView(this);
        setContentView(status);
        status.setText(arm(getIntent()));
    }

    private String arm(Intent launchIntent) {
        AlarmManager alarmManager = getSystemService(AlarmManager.class);
        long base = SystemClock.elapsedRealtime();
        String requestedRunId = launchIntent == null ? null : launchIntent.getStringExtra(EXTRA_RUN_ID);
        String runId = requestedRunId == null || requestedRunId.isEmpty() ? "run" + base : requestedRunId;
        int exact = 0;
        int inexact = 0;

        for (int seq = 0; seq < ALARM_COUNT; seq++) {
            Intent intent = new Intent(this, ProbeReceiver.class)
                    .setAction("dev.tombstone.intentprobe.DELIVER")
                    .putExtra("runId", runId)
                    .putExtra("seq", seq)
                    .putExtra("armedAt", base);
            PendingIntent pendingIntent = PendingIntent.getBroadcast(
                    this, 1000 + seq, intent, PendingIntent.FLAG_IMMUTABLE);
            long when = base + FIRST_DELAY_MS + seq * SPACING_MS;
            try {
                alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.ELAPSED_REALTIME_WAKEUP, when, pendingIntent);
                exact++;
            } catch (Throwable exactFailure) {
                alarmManager.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, when, pendingIntent);
                inexact++;
            }
        }

        String summary = "runId=" + runId
                + " count=" + ALARM_COUNT
                + " first=+" + (FIRST_DELAY_MS / 1000) + "s"
                + " spacing=" + (SPACING_MS / 1000) + "s"
                + " exact=" + exact
                + " inexact=" + inexact;
        Log.i(TAG, "ARMED " + summary);
        return summary;
    }
}

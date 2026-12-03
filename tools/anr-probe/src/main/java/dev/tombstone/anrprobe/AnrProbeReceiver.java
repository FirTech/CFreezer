package dev.tombstone.anrprobe;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.util.Log;

public final class AnrProbeReceiver extends BroadcastReceiver {
    private static final String TAG = "BroadcastFreezeProbe";
    private static final long BLOCK_MILLIS = 25_000L;

    @Override
    public void onReceive(Context context, Intent intent) {
        long start = SystemClock.elapsedRealtime();
        long deadline = start + BLOCK_MILLIS;
        String runId = intent.getStringExtra("runId");
        Log.i(TAG, "BEGIN pid=" + android.os.Process.myPid()
                + " runId=" + runId
                + " action=" + intent.getAction());

        while (SystemClock.elapsedRealtime() < deadline) {
            SystemClock.sleep(Math.min(1_000L, deadline - SystemClock.elapsedRealtime()));
        }

        Log.i(TAG, "END pid=" + android.os.Process.myPid()
                + " runId=" + runId
                + " elapsed=" + (SystemClock.elapsedRealtime() - start));
    }
}

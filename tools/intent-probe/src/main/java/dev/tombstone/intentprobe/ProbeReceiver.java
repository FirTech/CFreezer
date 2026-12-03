package dev.tombstone.intentprobe;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Process;
import android.util.Log;

/**
 * Runs only when the delivery actually reached this (possibly thawed) process.
 * Absence of this line while the freezer log shows an entry is expected: the
 * freezer hook fires in system_server, before any delivery to the app.
 */
public final class ProbeReceiver extends BroadcastReceiver {
    public static final String TAG = "IntentProbe";

    @Override
    public void onReceive(Context context, Intent intent) {
        Log.i(TAG, "DELIVERED runId=" + intent.getStringExtra("runId")
                + " seq=" + intent.getIntExtra("seq", -1)
                + " pid=" + Process.myPid()
                + " elapsed=" + android.os.SystemClock.elapsedRealtime());
    }
}

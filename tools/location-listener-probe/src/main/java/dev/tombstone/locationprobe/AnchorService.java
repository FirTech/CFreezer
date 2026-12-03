package dev.tombstone.locationprobe;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.util.Log;

public final class AnchorService extends Service {
    private static final String TAG = "LocationProbe";

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Log.i(TAG, "anchor process alive pid=" + android.os.Process.myPid());
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}

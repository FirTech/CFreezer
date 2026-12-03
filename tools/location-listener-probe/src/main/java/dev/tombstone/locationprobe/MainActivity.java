package dev.tombstone.locationprobe;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.TextView;

public final class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        TextView status = new TextView(this);
        status.setText("Starting main-process anchor and remote location listener…");
        status.setTextSize(18f);
        status.setPadding(32, 32, 32, 32);
        setContentView(status);

        startService(new Intent(this, AnchorService.class));
        startService(new Intent(this, RemoteLocationService.class));

        new Handler(Looper.getMainLooper()).postDelayed(this::finishAndRemoveTask, 750L);
    }
}

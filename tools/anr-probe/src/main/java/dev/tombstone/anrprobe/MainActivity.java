package dev.tombstone.anrprobe;

import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;

/**
 * Exists so the probe is eligible for the monitor list. That list only shows packages that declare
 * at least one activity, and an installer-only APK would therefore be filtered out before its
 * exemption could ever be rendered. Launching this activity is not required and does not arm
 * anything: the probe's receiver is sent with an explicit component.
 */
public final class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        TextView view = new TextView(this);
        view.setText("Broadcast freeze probe. Send:\n\n"
                + "am broadcast --receiver-foreground -n dev.tombstone.anrprobe/.AnrProbeReceiver "
                + "-a dev.tombstone.anrprobe.BLOCK_FOR_ANR --es runId manual");
        setContentView(view);
    }
}

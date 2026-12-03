package nep.timeline.cfreezer.receiver;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import nep.timeline.cfreezer.shared.local.AdvancedRuntimeController;

public class RuntimePolicyReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) {
            return;
        }
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action)) {
            AdvancedRuntimeController.onBootCompleted(context);
            return;
        }
        if (Intent.ACTION_SCREEN_ON.equals(action) || Intent.ACTION_USER_PRESENT.equals(action)) {
            AdvancedRuntimeController.onScreenOn();
        }
    }
}

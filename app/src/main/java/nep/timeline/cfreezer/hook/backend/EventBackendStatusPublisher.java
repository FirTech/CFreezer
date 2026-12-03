package nep.timeline.cfreezer.hook.backend;

import android.content.Context;
import android.provider.Settings;

import java.util.LinkedHashMap;
import java.util.Map;

import nep.timeline.cfreezer.hook.services.ActivityManagerService;
import nep.timeline.cfreezer.shared.util.EventBackendSnapshot;

/** Publishes boot capabilities and the first observed callback of each Millet channel. */
public final class EventBackendStatusPublisher {
    private EventBackendStatusPublisher() {
    }

    public static void publish(Map<FreezeBackendType, BackendCapability> capabilities) {
        Context context = ActivityManagerService.getContext();
        if (context == null || capabilities == null) {
            return;
        }
        Map<Integer, Boolean> availability = new LinkedHashMap<>();
        for (FreezeBackendType type : FreezeBackendType.values()) {
            if (!type.isAdvanced()) {
                continue;
            }
            BackendCapability capability = capabilities.get(type);
            availability.put(type.persistedValue(), capability != null && capability.available());
        }
        try {
            Settings.Global.putString(
                    context.getContentResolver(),
                    EventBackendSnapshot.SETTINGS_KEY,
                    EventBackendSnapshot.appendMillet(EventBackendSnapshot.encode(availability),
                            MilletBackendDiagnostics.snapshot())
            );
        } catch (Throwable ignored) {
        }
    }
}

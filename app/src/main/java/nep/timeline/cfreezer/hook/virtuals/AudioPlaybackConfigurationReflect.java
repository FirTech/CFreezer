package nep.timeline.cfreezer.hook.virtuals;

import android.media.AudioPlaybackConfiguration;

import java.lang.reflect.Field;

import de.robv.android.xposed.XposedHelpers;

public class AudioPlaybackConfigurationReflect {
    private final AudioPlaybackConfiguration instance;

    public AudioPlaybackConfigurationReflect(AudioPlaybackConfiguration audioRecordingConfiguration) {
        this.instance = audioRecordingConfiguration;
    }

    public int getPlayerInterfaceId() {
        return (int) XposedHelpers.callMethod(this.instance, "getPlayerInterfaceId");
    }

    public int getClientUid() {
        return (int) XposedHelpers.callMethod(this.instance, "getClientUid");
    }

    public int getClientPid() {
        return (int) XposedHelpers.callMethod(this.instance, "getClientPid");
    }

    public int getPlayerType() {
        return (int) XposedHelpers.callMethod(this.instance, "getPlayerType");
    }

    public int getPlayerState() {
        return (int) XposedHelpers.callMethod(this.instance, "getPlayerState");
    }

    /** Reads only the snapshot's routing IDs, without looking up devices through AudioSystem. */
    public Boolean hasOutputRoute() {
        Field field = OutputDeviceIds.FIELD;
        if (field == null)
            return null;
        try {
            if (field.get(instance) instanceof int[] deviceIds) {
                for (int deviceId : deviceIds) {
                    if (deviceId > 0)
                        return true;
                }
                return false;
            }
        } catch (IllegalAccessException | RuntimeException ignored) {
            // Keep the existing player-state fallback when the ROM hides routing.
        }
        return null;
    }

    private static final class OutputDeviceIds {
        static final Field FIELD = find();

        private static Field find() {
            try {
                return XposedHelpers.findFieldIfExists(AudioPlaybackConfiguration.class, "mDeviceIds");
            } catch (RuntimeException | LinkageError ignored) {
                return null;
            }
        }
    }
}

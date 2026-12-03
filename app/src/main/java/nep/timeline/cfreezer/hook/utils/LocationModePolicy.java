package nep.timeline.cfreezer.hook.utils;

import android.location.LocationManager;

/**
 * Whether a location registration should keep its application unfrozen, given the per-application
 * mode.
 *
 * <p>The settings page offers four states and the core used to read only "mode &gt; 0", which made
 * the three enabled states behave identically. The mode now decides which providers count:
 * 1 keeps only high-accuracy (GPS) registrations, 2 only low-accuracy ones, 3 every provider.
 */
public final class LocationModePolicy {
    private LocationModePolicy() {
    }

    /** mode: 0 off, 1 fine only, 2 coarse only, 3 all. */
    public static boolean counts(int mode, String provider) {
        if (mode <= 0 || provider == null) {
            return false;
        }
        boolean highAccuracy = LocationManager.GPS_PROVIDER.equals(provider);
        if (mode == 1) {
            return highAccuracy;
        }
        if (mode == 2) {
            return !highAccuracy;
        }
        return true;
    }
}

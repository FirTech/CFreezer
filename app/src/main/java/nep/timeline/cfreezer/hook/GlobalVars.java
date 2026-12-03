package nep.timeline.cfreezer.hook;

import nep.timeline.cfreezer.hook.configs.settings.ApplicationSettings;
import nep.timeline.cfreezer.hook.configs.settings.GlobalSettings;

public class GlobalVars {
    public static final String TAG = "CFreezer";
    public static final String CONFIG = "CFreezer";
    public final static String CONFIG_DIR = "/data/misc/" + GlobalVars.CONFIG;
    public final static String LOG_DIR = CONFIG_DIR + "/log";
    public static boolean isModuleActive = false;
    public static int XposedVersion = 0;
    public static ClassLoader classLoader;
    public static GlobalSettings globalSettings = null;
    /** Replaced whole on reload; volatile so a freeze decision on another thread sees the new lists. */
    public static volatile ApplicationSettings applicationSettings = null;
}

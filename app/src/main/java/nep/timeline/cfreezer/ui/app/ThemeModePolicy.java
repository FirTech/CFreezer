package nep.timeline.cfreezer.ui.app;

public final class ThemeModePolicy {
    public static final int SYSTEM = 0;
    public static final int LIGHT = 1;
    public static final int DARK = 2;

    private ThemeModePolicy() {
    }

    public static int normalize(int themeMode) {
        return themeMode >= SYSTEM && themeMode <= DARK ? themeMode : SYSTEM;
    }
}

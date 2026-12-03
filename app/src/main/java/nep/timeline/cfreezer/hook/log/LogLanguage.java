package nep.timeline.cfreezer.hook.log;

public final class LogLanguage {
    public static final int DEBUG = 0;
    public static final int INFO = 1;
    public static final int WARN = 2;
    public static final int ERROR = 3;

    private LogLanguage() {
    }

    public static String level(int languageMode, int level) {
        return switch (languageMode) {
            case 1 -> simplifiedChinese(level);
            case 2 -> japanese(level);
            default -> english(level);
        };
    }

    private static String english(int level) {
        return switch (level) {
            case DEBUG -> "DEBUG";
            case INFO -> "INFO";
            case WARN -> "WARN";
            case ERROR -> "ERROR";
            default -> "INFO";
        };
    }

    private static String simplifiedChinese(int level) {
        return switch (level) {
            case DEBUG -> "调试";
            case INFO -> "信息";
            case WARN -> "警告";
            case ERROR -> "错误";
            default -> "信息";
        };
    }

    private static String japanese(int level) {
        return switch (level) {
            case DEBUG -> "デバッグ";
            case INFO -> "情報";
            case WARN -> "警告";
            case ERROR -> "エラー";
            default -> "情報";
        };
    }
}

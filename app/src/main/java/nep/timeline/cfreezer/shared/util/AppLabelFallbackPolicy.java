package nep.timeline.cfreezer.shared.util;

/**
 * Decides whether a label resolved from PackageManager may be shown as the application name.
 *
 * <p>{@code ApplicationInfo.loadLabel()} falls back to the application class name and then to the
 * package name when an APK declares no label. A package that is still being installed can resolve
 * to those same fallbacks for a moment. Neither is an application name, so such a result is treated
 * as unresolved: it is never cached, which is what turned a single unlucky lookup right after an
 * install into a permanently wrong row.
 */
public final class AppLabelFallbackPolicy {
    private AppLabelFallbackPolicy() {
    }

    /**
     * @param label       what PackageManager returned, possibly null
     * @param packageName the package the label belongs to
     * @param className   the application class name ({@code ApplicationInfo.name}), may be null
     */
    public static boolean isUsable(CharSequence label, String packageName, String className) {
        if (label == null) {
            return false;
        }
        String text = label.toString().trim();
        if (text.isEmpty()) {
            return false;
        }
        if (packageName != null && text.equals(packageName)) {
            return false;
        }
        return className == null || !text.equals(className);
    }
}

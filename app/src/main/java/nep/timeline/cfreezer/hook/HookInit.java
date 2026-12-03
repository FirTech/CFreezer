package nep.timeline.cfreezer.hook;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import nep.timeline.cfreezer.BuildConfig;
import nep.timeline.cfreezer.hook.hooks.android.TileClickWakeHook;
import nep.timeline.cfreezer.hook.hooks.android.activity.ShareChooserSelectionHook;
import nep.timeline.cfreezer.hook.master.AndroidHooks;
import nep.timeline.cfreezer.hook.log.CoreJournalRotation;
import nep.timeline.cfreezer.shared.util.CFreezerLogFormatter;

public class HookInit implements IXposedHookLoadPackage {
    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam packageParam) {
        String packageName = packageParam.packageName;
        ClassLoader classLoader = GlobalVars.classLoader = packageParam.classLoader;

        if (TileClickWakeHook.SYSTEM_UI.equals(packageName)) {
            if (packageParam.isFirstApplication && packageName.equals(packageParam.processName))
                TileClickWakeHook.installSystemUi(classLoader);
            return;
        }
        if (ShareChooserSelectionHook.RESOLVER_PACKAGE.equals(packageName)) {
            // MiIntentResolver hosts its exported ChooserActivity in a private :chooser process.
            if (packageParam.isFirstApplication && (packageName.equals(packageParam.processName)
                    || (packageName + ":chooser").equals(packageParam.processName)))
                ShareChooserSelectionHook.installResolver(classLoader);
            return;
        }
        if (ShareChooserSelectionHook.MULTI_APP_PACKAGE.equals(packageName)) {
            if (packageParam.isFirstApplication && packageName.equals(packageParam.processName))
                ShareChooserSelectionHook.installMultiAppResolver(classLoader);
            return;
        }

        if (BuildConfig.APPLICATION_ID.equals(packageName)) {
            Class<?> globalVars = XposedHelpers.findClassIfExists(GlobalVars.class.getTypeName(), classLoader);

            if (globalVars == null) {
                XposedBridge.log(CFreezerLogFormatter.trimLsposedPrefix("CFreezer -> Failed to set module active."));
                return;
            }

            XposedHelpers.setStaticBooleanField(globalVars, "isModuleActive", true);
            XposedHelpers.setStaticIntField(globalVars, "XposedVersion", XposedBridge.getXposedVersion());
            return;
        }

        if (!packageName.equals("android"))
            return;

        try {
            nep.timeline.cfreezer.hook.configs.ConfigDirectoryMigration.migrateIfNeeded();
            String bootId = readBootId();
            try {
                CoreJournalRotation.rotateForBoot(new File(GlobalVars.LOG_DIR).toPath(),
                        new File(GlobalVars.CONFIG_DIR, "xposed_active").toPath(), bootId);
            } catch (IOException failure) {
                XposedBridge.log("CFreezer -> Journal rotation skipped: " + failure.getMessage());
            }
            AndroidHooks.start(classLoader);
            writeActiveMarker(bootId);
            nep.timeline.cfreezer.hook.log.Log.i("核心已加载 -> buildId=" + BuildConfig.BUILD_ID
                    + " sdk=" + android.os.Build.VERSION.SDK_INT);
        } catch (Throwable throwable) {
            XposedBridge.log(CFreezerLogFormatter.trimLsposedPrefix("CFreezer -> Hook failed: " + packageName));
            XposedBridge.log(throwable);
        }
    }

    private static String readBootId() {
        try {
            return new String(Files.readAllBytes(new File("/proc/sys/kernel/random/boot_id").toPath()),
                    StandardCharsets.UTF_8).trim();
        } catch (IOException unavailable) {
            return "";
        }
    }

    private static void writeActiveMarker(String bootId) {
        try {
            File dir = new File(GlobalVars.CONFIG_DIR);
            if (!dir.exists()) {
                dir.mkdirs();
            }
            try (FileWriter writer = new FileWriter(new File(dir, "xposed_active"), false)) {
                writer.write("bootId=" + bootId
                        + " version=" + XposedBridge.getXposedVersion()
                        + " coreBuild=" + BuildConfig.BUILD_ID
                        + " process=android\n");
            }
        } catch (Throwable ignored) {
        }
    }
}

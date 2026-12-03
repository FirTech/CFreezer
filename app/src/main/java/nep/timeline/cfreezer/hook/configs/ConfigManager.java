package nep.timeline.cfreezer.hook.configs;

import nep.timeline.cfreezer.hook.GlobalVars;
import nep.timeline.cfreezer.hook.configs.checkers.AppConfigs;
import nep.timeline.cfreezer.hook.configs.settings.ApplicationSettings;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.handlers.AudioHandler;
import nep.timeline.cfreezer.hook.handlers.LocationHandler;
import nep.timeline.cfreezer.hook.hooks.android.job.JobSchedulerWakeDeferral;
import nep.timeline.cfreezer.hook.hooks.android.alarm.FrozenAlarmAudit;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.services.CFreezerService;
import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
import nep.timeline.cfreezer.hook.utils.CoreMonitorNotifier;
import nep.timeline.cfreezer.hook.log.Log;
import nep.timeline.cfreezer.shared.util.CFreezerLogFormatter;

public class ConfigManager {
    public static final ConfigManagerJson manager = new ConfigManagerJson();

    public static synchronized void readConfig() {
        int previousFreezeMethod = configuredFreezeMethod();
        ApplicationSettings previousApplicationSettings = GlobalVars.applicationSettings;
        boolean blockedAutostart = nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs.blockBackgroundAutostart();
        manager.readConfig();
        boolean blockAutostart = nep.timeline.cfreezer.hook.configs.checkers.GlobalConfigs.blockBackgroundAutostart();
        if (blockedAutostart != blockAutostart)
            Log.i("后台唤醒 -> 拦截后台自启设置已生效 enabled=" + blockAutostart);
        JobSchedulerWakeDeferral.recheck();
        FrozenAlarmAudit.recheck();
        releaseFrozenProcessesAfterFreezeMethodChange(previousFreezeMethod);
        removeDisabledIntervalUnfreezeMessages();
        reapplyChangedRuntimePolicies(previousApplicationSettings);
        // The Doze switch lives in the same file; re-evaluating here is what makes toggling it take
        // effect without waiting for the next screen event.
        nep.timeline.cfreezer.hook.utils.DozeController.onScreenStateChanged();
        // "开机保持" and the "允许网络消息" list are in that file too: a change must reach the
        // platform's whitelist now, not at the next boot.
        nep.timeline.cfreezer.hook.utils.DozeWhitelistKeeper.onSettingsChanged();
    }

    public static synchronized void saveConfig() {
        int previousFreezeMethod = configuredFreezeMethod();
        ApplicationSettings previousApplicationSettings = GlobalVars.applicationSettings;
        manager.saveConfig();
        manager.readConfig();
        JobSchedulerWakeDeferral.recheck();
        FrozenAlarmAudit.recheck();
        releaseFrozenProcessesAfterFreezeMethodChange(previousFreezeMethod);
        removeDisabledIntervalUnfreezeMessages();
        reapplyChangedRuntimePolicies(previousApplicationSettings);
        nep.timeline.cfreezer.hook.utils.DozeController.onScreenStateChanged();
    }

    private static int configuredFreezeMethod() {
        return GlobalVars.globalSettings == null ? -1 : GlobalVars.globalSettings.freezeMethod;
    }

    /**
     * A frozen process can only be released by the method that froze it. Changing the method
     * therefore has to thaw first: the new method's thaw writes a different mechanism and leaves the
     * old state untouched, which is how a process ended up stuck stopped after a mode switch.
     */
    private static void releaseFrozenProcessesAfterFreezeMethodChange(int previousFreezeMethod) {
        int currentFreezeMethod = configuredFreezeMethod();
        if (previousFreezeMethod < 0 || currentFreezeMethod < 0
                || currentFreezeMethod == previousFreezeMethod) {
            return;
        }
        CFreezerHandler.scheduleFreezeMethodChange(previousFreezeMethod, currentFreezeMethod);
    }

    private static void removeDisabledIntervalUnfreezeMessages() {
        for (AppRecord appRecord : AppService.getCachedRecords()) {
            if (!AppConfigs.isIntervalUnfreezeApp(appRecord.getPackageName(), appRecord.getUserId()))
                CFreezerHandler.removeIntervalUnfreezeMessage(appRecord);
        }
    }

    private static void reapplyChangedRuntimePolicies(ApplicationSettings previousApplicationSettings) {
        ApplicationSettings currentApplicationSettings = GlobalVars.applicationSettings;
        for (AppRecord appRecord : AppService.getCachedRecords()) {
            boolean runtimePolicyChanged = ApplicationPolicyChangeDetector.hasRuntimeFreezePolicyChanged(
                    previousApplicationSettings,
                    currentApplicationSettings,
                    appRecord.getPackageName(),
                    appRecord.getUserId(),
                    nep.timeline.cfreezer.hook.services.ActivityManagerService.getPackagesForUid(appRecord.getUid())
            );
            boolean processPolicyChanged = appRecord.getProcessRecords().stream().anyMatch(processRecord ->
                    ApplicationPolicyChangeDetector.hasProcessPolicyChanged(
                            previousApplicationSettings,
                            currentApplicationSettings,
                            processRecord.getProcessName(),
                            appRecord.getUserId()
                    )
            );
            if (!runtimePolicyChanged && !processPolicyChanged) {
                continue;
            }

            if (appRecord.getProcessRecords().isEmpty()) {
                CoreMonitorNotifier.notifyAppStateChanged(appRecord, "config_policy_changed");
                continue;
            }

            // A per-app audio policy must take effect without waiting for another player callback.
            AudioHandler.reconcilePolicy(appRecord);

            // Reuse listeners registered while location handling was disabled.
            LocationHandler.call(appRecord, appRecord.getAppState().getLocationListeners());
            CoreMonitorNotifier.notifyAppStateChanged(appRecord, "config_policy_changed");
            boolean shouldKeepThawed = CFreezerService.shouldKeepThawedByPolicy(appRecord);
            if (processPolicyChanged && !shouldKeepThawed) {
                CFreezerService.reapplyProcessPolicies(appRecord);
            }
            if (CFreezerService.isFrozenNow(appRecord) && shouldKeepThawed) {
                CFreezerHandler.sendConfigReloadThawMessage(appRecord);
            } else if (!shouldKeepThawed) {
                String overrideReason = CFreezerService.backgroundFreezeOverrideReason(
                        appRecord.getPackageName(),
                        appRecord.getUserId(),
                        appRecord.getAppState().isVisible()
                );
                if (overrideReason != null) {
                    Log.i(CFreezerLogFormatter.formatHumanLine(
                            appRecord.getLogTarget(),
                            "策略变更",
                            overrideReason + "，后台强制冻结"
                    ));
                }
                CFreezerHandler.sendFreezeMessageIgnoreMessages(appRecord, 0L);
                if (CFreezerService.isFrozenNow(appRecord)) {
                    CFreezerHandler.sendIntervalUnfreezeMessage(
                            appRecord,
                            AppConfigs.intervalUnfreezeDelayMs(appRecord.getPackageName(), appRecord.getUserId())
                    );
                }
            }
        }
    }
}

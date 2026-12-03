package nep.timeline.cfreezer.ui

import android.os.Build

object ApplicationDetailFeatureGate {
    @JvmStatic
    fun showManagedControls(fullyAutomatic: Boolean): Boolean = !fullyAutomatic

    @JvmStatic
    fun showLocationAndRecording(fullyAutomatic: Boolean, proMode: Boolean): Boolean =
        showManagedControls(fullyAutomatic)

    @JvmStatic
    fun showBackgroundLevel(fullyAutomatic: Boolean, proMode: Boolean): Boolean =
        showManagedControls(fullyAutomatic)

    @JvmStatic
    fun showProcessPolicy(fullyAutomatic: Boolean, liteMode: Boolean): Boolean =
        showManagedControls(fullyAutomatic)

    @JvmStatic
    fun showBinderFreeze(
        fullyAutomatic: Boolean,
        globalBinderFreeze: Boolean,
        socketEnabled: Boolean,
        hasWhiteProcess: Boolean,
        sdkInt: Int
    ): Boolean =
        showManagedControls(fullyAutomatic) &&
            !globalBinderFreeze &&
            sdkInt >= Build.VERSION_CODES.R &&
            !hasWhiteProcess &&
            !socketEnabled

    @JvmStatic
    fun showIgnoreBinder(fullyAutomatic: Boolean, binderModeDisabled: Boolean): Boolean =
        showManagedControls(fullyAutomatic) && !binderModeDisabled

    @JvmStatic
    fun isBinderControlEnabled(reKernelAvailable: Boolean): Boolean = reKernelAvailable

    /**
     * Mirrors FrozenRW.supportsProcessScopedWhiteList(): only a process-scoped freeze can leave one
     * process running while its siblings are frozen, so a whitelist means nothing under the
     * uid-scoped methods (V2/UID, V1). The values are the persisted freeze-method constants:
     * 2 = V2, 4 = SIGSTOP, preferV2Mode 0 = process path.
     */
    @JvmStatic
    fun canUseProcessWhitelist(freezeMethod: Int, preferV2Mode: Int): Boolean =
        freezeMethod == 4 || (freezeMethod == 2 && preferV2Mode == 0)
}

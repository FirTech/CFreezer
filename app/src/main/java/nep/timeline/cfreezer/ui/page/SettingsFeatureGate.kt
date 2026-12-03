package nep.timeline.cfreezer.ui.page

object SettingsFeatureGate {
    @JvmStatic
    fun areCirnoCoreControlsEnabled(active: Boolean): Boolean = active

    @JvmStatic
    fun availableBinderModes(reKernelAvailable: Boolean): IntArray =
        if (reKernelAvailable) intArrayOf(0, 2, 3, 5) else intArrayOf(0, 2, 5)

    /** Only controls with a verified event-driven backend are enabled in the UI. */
    @JvmStatic
    fun isExplicitIntentControlEnabled(): Boolean = true

    @JvmStatic
    fun isNetworkReceiveControlEnabled(): Boolean = false

    @JvmStatic
    fun isOomControlEnabled(active: Boolean): Boolean = active
}

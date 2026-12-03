package nep.timeline.cfreezer.ui.utils

import android.os.Handler
import com.kongzue.dialogx.DialogX
import com.kongzue.dialogx.dialogs.PopTip
import nep.timeline.cfreezer.R
import nep.timeline.cfreezer.utils.EnvUtils

object WindowUtils {
    val handler: Handler = EnvUtils.makeHandler("UI")
    /**
     * Monitor refreshes query the package catalog and read process state; running them on the UI
     * helper thread at default priority competes with the render thread and shows up as jank.
     */
    val monitorRefreshHandler: Handler = EnvUtils.makeHandler("MonitorRefresh")

    private fun brandedTip() = PopTip.build()
        .setIconResId(R.drawable.ic_cfreezer_full)
        .setTheme(DialogX.THEME.AUTO)
        .setTintIcon(false)

    fun showToast(string: String) {
        brandedTip().setMessage(string).show()
    }

    fun showToast(resourceId: Int) {
        brandedTip().setMessage(resourceId).show()
    }
}

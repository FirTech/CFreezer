package nep.timeline.cfreezer.ui.viewModel

import androidx.annotation.ColorRes
import nep.timeline.cfreezer.R

/**
 * 冻结方式标签的填充色。色值取自参照实现（面具版墓碑）的状态胶囊主色。
 * 胶囊仍是实色底 + 白字，尺寸与圆角不变。
 */
object FrozenTagStyle {

    @JvmStatic
    @ColorRes
    fun backgroundColorRes(type: String?): Int = when (type) {
        "V2" -> R.color.frozen_tag_v2
        "V1" -> R.color.frozen_tag_v1
        "SIGSTOP" -> R.color.frozen_tag_sigstop
        else -> R.color.frozen_tag_default
    }
}

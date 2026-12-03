package nep.timeline.cfreezer.ui.utils

import android.os.Build
import android.provider.Settings
import nep.timeline.cfreezer.BuildConfig
import nep.timeline.cfreezer.GlobalVars
import nep.timeline.cfreezer.shared.local.RootCommandExecutor
import nep.timeline.cfreezer.shared.util.DashboardSnapshot
import nep.timeline.cfreezer.shared.util.EventBackendSnapshot
import nep.timeline.cfreezer.shared.util.MonitorProcessSnapshot
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Builds the one text file a maintainer needs to diagnose a device: environment, active settings,
 * backend capability probe and the tail of both journals.
 *
 * <p>Deliberately not a "collector" subsystem: it is one function that appends sections to a
 * StringBuilder. Anything that cannot be read (no root, missing file) is reported inline instead of
 * failing the export.
 */
object DiagnosticReport {
    private const val CURRENT_LOG_TAIL_LINES = 500
    private const val PREVIOUS_LOG_TAIL_LINES = 300

    fun build(): String {
        val report = StringBuilder()
        val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
        val now = dateFormat.format(Date())

        report.appendLine("CFreezer 诊断报告")
        report.appendLine("生成时间: $now")
        report.appendLine()

        section(report, "应用")
        report.appendLine("versionName: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        report.appendLine("buildType: ${BuildConfig.BUILD_TYPE} / ${BuildConfig.FREEZER_TYPE}")
        report.appendLine("管理器构建: ${BuildConfig.BUILD_ID}")
        report.appendLine("applicationId: ${BuildConfig.APPLICATION_ID}")
        report.appendLine("包名: ${AppContext.context.packageName}")

        section(report, "设备")
        report.appendLine("机型: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}, ${Build.PRODUCT})")
        report.appendLine("系统: Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        report.appendLine("ROM: ${Build.DISPLAY} / ${Build.VERSION.INCREMENTAL}")
        report.appendLine("安全补丁: ${Build.VERSION.SECURITY_PATCH}")
        for (prop in listOf("ro.miui.ui.version.name", "ro.build.version.oplusrom", "ro.vivo.os.version", "ro.build.version.emui")) {
            val value = readProperty(prop)
            if (value.isNotEmpty()) report.appendLine("$prop: $value")
        }
        report.appendLine("内核: ${System.getProperty("os.version") ?: "未知"}")
        report.appendLine("ABI: ${Build.SUPPORTED_ABIS.joinToString(",")}")
        report.appendLine("Root: ${if (RootCommandExecutor.isRootAvailable()) "可用" else "不可用"}")
        report.appendLine("Xposed marker: ${readFileHead("/data/misc/CFreezer/xposed_active")}")

        section(report, "设置")
        val settings = GlobalVars.globalSettings
        if (settings == null) {
            report.appendLine("设置未加载")
        } else {
            report.appendLine("模式: ${if (settings.proMode) "专业" else "简洁"}${if (settings.liteMode) " + lite" else ""}${if (settings.fullyAutomatic) " + 全自动" else ""}")
            report.appendLine("冻结方式: ${settings.freezeMethod} 偏向V2: ${settings.preferV2Mode}")
            report.appendLine("唤醒事件后端: ${settings.advancedFreezeBackend}")
            report.appendLine("内存压缩: ${settings.memoryCompact} 模式: ${settings.compactMode}")
            report.appendLine("日志等级: ${settings.logLevelMode} 日志输出: ${settings.logPrintMode}")
            report.appendLine("Doze 接管: ${settings.useDoze} 开机冻结: ${settings.bootFreeze}")
        }

        section(report, "后端能力探测")
        report.appendLine(
            Settings.Global.getString(
                AppContext.context.contentResolver,
                EventBackendSnapshot.SETTINGS_KEY,
            ) ?: "未发布"
        )

        section(report, "运行状态")
        val snapshot = Settings.Global.getString(
            AppContext.context.contentResolver,
            MonitorProcessSnapshot.SETTINGS_KEY,
        )
        val rows = MonitorProcessSnapshot.decode(snapshot)
        var frozenRows = 0
        var frozenRssKb = 0L
        for (row in rows) {
            val parts = row.split(':')
            if (parts.size < 6) continue
            val frozen = parts[4].toIntOrNull() ?: continue
            if (frozen > 0) {
                frozenRows++
                frozenRssKb += parts[5].toLongOrNull() ?: 0L
            }
        }
        report.appendLine("进程快照: ${rows.size} 条，其中已冻结 $frozenRows 条，RSS 合计 ${frozenRssKb / 1024}MB")
        report.appendLine(
            "动态豁免: " + (
                Settings.Global.getString(
                    AppContext.context.contentResolver,
                    "cfreezer_monitor_dynamic_reasons",
                ) ?: "空"
                )
        )

        section(report, "冻结统计（账本）")
        run {
            val blob = Settings.Global.getString(
                AppContext.context.contentResolver,
                DashboardSnapshot.SETTINGS_KEY,
            )
            val decoded = DashboardSnapshot.decode(blob)
            if (decoded == null) {
                report.appendLine("账本快照不可读（键 ${DashboardSnapshot.SETTINGS_KEY}）")
            } else {
                report.appendLine(
                    "总计 冻结 ${decoded.freezes} 解冻 ${decoded.totalThaws}（含恢复 ${decoded.recoveries}） 失败 ${decoded.failures}"
                )
                val apps = decoded.applications.entries.sortedByDescending { it.value.freezes }.take(20)
                for (entry in apps) {
                    val c = entry.value
                    report.appendLine("${entry.key} 冻=${c.freezes} 解=${c.totalThaws} 恢复=${c.recoveries} 失败=${c.failures} 最后一次=${c.lastFreezeAtElapsedMs}")
                }
                val verificationFailures = decoded.applications.entries
                    .filter { it.value.lastVerificationFailure.isNotEmpty() }
                    .sortedByDescending { it.value.lastVerificationFailureWallMs }
                if (verificationFailures.isNotEmpty()) {
                    report.appendLine("最近一次冻结验证失败（当前核心会话）")
                    for ((app, counters) in verificationFailures) {
                        val whenFailed = dateFormat.format(Date(counters.lastVerificationFailureWallMs))
                        report.appendLine("$whenFailed $app ${counters.lastVerificationFailure}")
                    }
                }
                report.appendLine("时间线（最近 ${minOf(decoded.timeline.size, 20)} 条）:")
                decoded.timeline.takeLast(20).forEach { row ->
                    report.appendLine("seq=${row.sequence} ${row.packageName}#${row.userId} ${row.action}/${row.reason} cost=${row.costMs}")
                }
            }
        }

        section(report, "日志 current.log（最后 $CURRENT_LOG_TAIL_LINES 行）")
        report.append(tail(GlobalVars.CONFIG_DIR + "/log/current.log", CURRENT_LOG_TAIL_LINES))

        section(report, "日志 last.log（最后 $PREVIOUS_LOG_TAIL_LINES 行）")
        report.append(tail(GlobalVars.CONFIG_DIR + "/log/last.log", PREVIOUS_LOG_TAIL_LINES))

        section(report, "说明")
        report.appendLine("日志含包名、pid、uid、cgroup 路径，分享前请自行检查。")
        report.appendLine("若报告里缺少「监听…成功Hook完毕」类行，说明 hook 未安装，请同时提供 LSPosed 日志。")
        return report.toString()
    }

    private fun section(report: StringBuilder, title: String) {
        report.appendLine()
        report.appendLine("===== $title =====")
    }

    private fun tail(path: String, lines: Int): String {
        val quoted = "'" + path.replace("'", "'\\''") + "'"
        val result = RootCommandExecutor.runQuiet("tail -n $lines $quoted 2>/dev/null")
        if (!result.isSuccess || result.out.isEmpty()) {
            return "（无法读取 $path：${result.err.firstOrNull() ?: "无输出"}）\n"
        }
        return result.out.joinToString("\n") + "\n"
    }

    private fun readProperty(name: String): String {
        return RootCommandExecutor.runQuiet("getprop $name").out.firstOrNull()?.trim().orEmpty()
    }

    private fun readFileHead(path: String): String {
        val quoted = "'" + path.replace("'", "'\\''") + "'"
        val result = RootCommandExecutor.runQuiet("head -n 3 $quoted 2>/dev/null")
        return if (result.isSuccess && result.out.isNotEmpty()) {
            result.out.joinToString(" | ")
        } else {
            "不可读"
        }
    }
}

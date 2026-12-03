package nep.timeline.cfreezer

import android.app.ComponentCaller
import android.content.ClipData
import android.content.ClipboardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.RemoteException
import android.util.Log
import android.view.View
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.core.net.toUri
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.kongzue.dialogx.DialogX
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nep.timeline.cfreezer.shared.local.AdvancedRuntimeController
import nep.timeline.cfreezer.binder.BinderService
import nep.timeline.cfreezer.configs.ConfigManager
import nep.timeline.cfreezer.configs.settings.ApplicationSettings
import nep.timeline.cfreezer.configs.settings.GlobalSettings
import nep.timeline.cfreezer.shared.provide.DataBinder
import nep.timeline.cfreezer.shared.provide.FileBinder
import nep.timeline.cfreezer.ui.app.App
import nep.timeline.cfreezer.ui.dialog.ActiveDialog
import nep.timeline.cfreezer.ui.dialog.ExceptionDialog
import nep.timeline.cfreezer.ui.dialog.RootDialog
import nep.timeline.cfreezer.ui.dialog.XPActiveDialog
import nep.timeline.cfreezer.ui.utils.AppContext
import nep.timeline.cfreezer.ui.utils.BackgroundManager
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import nep.timeline.cfreezer.ui.utils.DiagnosticReport
import nep.timeline.cfreezer.ui.utils.BackupUtils
import nep.timeline.cfreezer.ui.viewModel.AppListViewModel
import nep.timeline.cfreezer.utils.EnvUtils
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.util.Base64
import kotlin.system.exitProcess

class MainActivity : ComponentActivity() {
    object AppListViewModelSingleton {
        val appListViewModel: AppListViewModel by lazy {
            AppListViewModel()
        }
    }

    private val gson: Gson = GsonBuilder().serializeNulls().create()
    private var packageCatalogReceiverRegistered = false
    /** Long enough for installd to finish, short enough that the user still sees it happen. */
    private val catalogRefreshDelayMs = 2_000L
    private val catalogRefreshHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val catalogRefreshRunnable = Runnable { invalidateCatalog() }
    private val packageCatalogReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            invalidateCatalog()
            // A package that is still being installed resolves its label to a fallback, so the
            // rebuild triggered right here can produce the wrong row. Ask again once the install
            // has settled instead of leaving the row wrong until the process restarts.
            catalogRefreshHandler.removeCallbacks(catalogRefreshRunnable)
            catalogRefreshHandler.postDelayed(catalogRefreshRunnable, catalogRefreshDelayMs)
        }
    }

    private fun invalidateCatalog() {
        AppListViewModelSingleton.appListViewModel.onApplicationCatalogInvalidated()
    }

    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?,
        caller: ComponentCaller
    ) {
        super.onActivityResult(requestCode, resultCode, data, caller)

        if (resultCode == RESULT_OK && data != null) {
            val uri = data.data ?: return

            if (requestCode == BackupUtils.CREATE_DOCUMENT_CODE) {
                try {
                    val outputStream = contentResolver.openOutputStream(uri)
                    val bufferedWriter = BufferedWriter(OutputStreamWriter(outputStream))
                    bufferedWriter.write(Base64.getEncoder().encodeToString((gson.toJson(GlobalVars.globalSettings) + "|" + gson.toJson(GlobalVars.applicationSettings)).toByteArray(StandardCharsets.UTF_8)))
                    bufferedWriter.close()
                    AppContext.showToast(R.string.saved_config)
                } catch (_: Throwable) {
                    AppContext.showToast(R.string.config_write_failed)
                }
            } else if (requestCode == BackupUtils.EXPORT_LOG_CODE) {
                lifecycleScope.launch {
                    val report = withContext(Dispatchers.IO) {
                        runCatching { DiagnosticReport.build() }.getOrElse { "诊断报告生成失败: $it" }
                    }
                    val written = withContext(Dispatchers.IO) {
                        runCatching {
                            contentResolver.openOutputStream(uri)?.use {
                                it.write(report.toByteArray(StandardCharsets.UTF_8))
                            } ?: false
                        }.isSuccess
                    }
                    AppContext.showToast(if (written) "诊断日志已导出" else "导出失败")
                }
            } else if (requestCode == BackupUtils.OPEN_DOCUMENT_CODE) {
                try {
                    val inputStream: InputStream? = contentResolver.openInputStream(uri)
                    val bufferedReader = BufferedReader(InputStreamReader(inputStream))
                    val stringBuilder = StringBuilder()
                    var line = bufferedReader.readLine()
                    while (line != null) {
                        stringBuilder.append(line)
                        line = bufferedReader.readLine()
                    }
                    val content = String(Base64.getDecoder().decode(stringBuilder.toString()), StandardCharsets.UTF_8).split("|")
                    if (content.size > 1) {
                        val globalSettingsData = content[0]
                        val applicationSettingsData = content[1]

                        val globalSettings = gson.fromJson(globalSettingsData, GlobalSettings::class.java)
                        val applicationSettings = gson.fromJson(applicationSettingsData, ApplicationSettings::class.java)

                        GlobalVars.globalSettings = globalSettings
                        GlobalVars.applicationSettings = applicationSettings
                        if (ConfigManager.restoreConfigWithBinder()) {
                            AppContext.showToast(R.string.read_config)
                            this.recreate()
                        }
                    } else AppContext.showToast(R.string.read_config_failed)
                } catch (_: Throwable) {
                    AppContext.showToast(R.string.read_config_failed)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_CFreezer)
        super.onCreate(savedInstanceState)

        requestHighestRefreshRate()
        AppContext.init(this)
        BackgroundManager.init(this)
        BackupUtils.init(this)
        DialogX.useHaptic = true
        DialogX.onlyOnePopTip = true

        File(this.filesDir.parentFile, "Updater").delete()

        setContent {
            val darkMode = isSystemInDarkTheme()

            DisposableEffect(darkMode) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { darkMode },
                    navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { darkMode },
                )

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    window.isNavigationBarContrastEnforced = false // Xiaomi moment, this code must be here
                }

                onDispose {}
            }

            BinderService.register(this)

            val binder = DataBinder.getInstance()

            val notActive = remember { mutableStateOf(binder == null) }
            XPActiveDialog(notActive)

            if (!notActive.value) {
                var success = false
                try {
                    val isExists = FileBinder.getInstance().fileIsExists(GlobalVars.CONFIG_DIR)
                    if (!isExists) {
                        FileBinder.getInstance().makeDir(GlobalVars.CONFIG_DIR)
                        Toast.makeText(
                            this,
                            resources.getString(R.string.first_use),
                            Toast.LENGTH_LONG
                        ).show()
                        startActivity(
                            Intent().setAction("android.intent.action.VIEW")
                                .setData("https://docs.sakion.top".toUri())
                        )
                        exitProcess(0)
                    }

                    ConfigManager.readConfigWithBinder()
                    success = true
                } catch (_: RemoteException) {
                    ActiveDialog(remember { mutableStateOf(true) })
                } catch (_: SecurityException) {
                    ActiveDialog(remember { mutableStateOf(true) })
                } catch (_: NullPointerException) {
                    ActiveDialog(remember { mutableStateOf(true) })
                } catch (e: Exception) {
                    val clip = ClipData.newPlainText("text", Log.getStackTraceString(e))
                    val manager = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                    manager.setPrimaryClip(clip)
                    ExceptionDialog(remember { mutableStateOf(true) })
                }

                if (success) {
                    LaunchedEffect(Unit) {
                        withContext(Dispatchers.IO) {
                            AdvancedRuntimeController.onAppReady(this@MainActivity)
                        }
                    }

                    val isNotRoot = remember { mutableStateOf(!EnvUtils.checkRoot() && GlobalVars.globalSettings.suExecute) }
                    RootDialog(isNotRoot)
                } else {
                    GlobalVars.globalSettings = GlobalSettings()
                }
            } else {
                GlobalVars.globalSettings = GlobalSettings()
            }

            App(!notActive.value)
        }
    }

    override fun onResume() {
        super.onResume()
        requestHighestRefreshRate()
        // The manager application is the only reliable "user returned to an app" signal this
        // build has: the core's binder surface does not expose a foreground-app switch event,
        // so the memory check is re-armed whenever the manager comes back to the foreground.
        // This used to have no caller at all, leaving the scheduled check one-shot.
        AdvancedRuntimeController.onApplicationSwitch(this)
    }

    override fun onStart() {
        super.onStart()
        registerPackageCatalogReceiver()
    }

    /**
     * Registered on the application context and never unregistered: an install that lands while the
     * manager is in the background would otherwise be missed, and the row for the new package would
     * keep whatever label the stale catalog produced until the process restarts.
     */
    private fun registerPackageCatalogReceiver() {
        if (packageCatalogReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            applicationContext.registerReceiver(
                packageCatalogReceiver, filter, Context.RECEIVER_NOT_EXPORTED
            )
        } else {
            applicationContext.registerReceiver(packageCatalogReceiver, filter)
        }
        packageCatalogReceiverRegistered = true
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            requestHighestRefreshRate()
        }
    }

    private fun requestHighestRefreshRate() {
        val supportedModes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            windowManager.defaultDisplay.supportedModes
        } else {
            emptyArray()
        }
        val bestMode = supportedModes.maxByOrNull { it.refreshRate }
        val bestRefreshRate = bestMode?.refreshRate ?: windowManager.defaultDisplay.refreshRate
        if (bestRefreshRate <= 0f) return

        window.attributes = window.attributes.apply {
            preferredRefreshRate = bestRefreshRate
            preferredDisplayModeId = 0
            if (Build.VERSION.SDK_INT in Build.VERSION_CODES.M..33 && bestMode != null) {
                preferredDisplayModeId = bestMode.modeId
            }
        }
        if (Build.VERSION.SDK_INT >= 35) {
            window.decorView.setRequestedFrameRate(bestRefreshRate)
        }
    }
}

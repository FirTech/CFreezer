package nep.timeline.cfreezer.ui.utils

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.core.net.toUri
import nep.timeline.cfreezer.R
import nep.timeline.cfreezer.entity.AppItem
import nep.timeline.cfreezer.shared.provide.FrozenBinder

@SuppressLint("StaticFieldLeak")
object AppContext {
    private val handler by lazy { Handler(Looper.getMainLooper()) }

    lateinit var context: Context
    lateinit var cryMediaPlayer: MediaPlayer
    lateinit var smileMediaPlayer: MediaPlayer

    fun init(context: Context) {
        AppContext.context = context.applicationContext
        cryMediaPlayer = MediaPlayer.create(AppContext.context, R.raw.anon_cry)
        smileMediaPlayer = MediaPlayer.create(AppContext.context, R.raw.anon_smile)
    }

    fun showToast(string: String) {
        handler.post {
            Toast.makeText(context, string, Toast.LENGTH_LONG).show()
        }
    }

    fun playCry() {
        cryMediaPlayer.start()
    }

    fun playSmile() {
        smileMediaPlayer.start()
    }

    fun showToast(id: Int) {
        if (::context.isInitialized) showToast(context.resources.getString(id))
    }

    @Deprecated("Please use LocalUriHandler instead")
    fun jumpUrl(url: String) {
        val intent = Intent()
        intent.action = "android.intent.action.VIEW"
        intent.data = url.toUri()
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
        context.startActivity(intent)
    }

    fun thawAndLaunch(appItem: AppItem): Boolean {
        return runCatching {
            FrozenBinder.getInstance().thaw(appItem.packageName, appItem.userId)
            val launchIntent = context.packageManager.getLaunchIntentForPackage(appItem.packageName)
                ?: throw PackageManager.NameNotFoundException(appItem.packageName)
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launchIntent)
            true
        }.getOrElse {
            showToast("无法启动应用")
            false
        }
    }
}

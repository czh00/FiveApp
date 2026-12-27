package tw.local.workbench

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log

/** 重開機或更新 App 之後，把右下角手勢放回來。 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != Intent.ACTION_BOOT_COMPLETED && i.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        if (!Hub.enabled || !Settings.canDrawOverlays(c)) return
        runCatching { c.startForegroundService(Intent(c, TriggerService::class.java)) }
            .onFailure { Log.w("Workbench", "boot: $it") }
        Log.i("Workbench", "boot ${i.action}")
    }
}

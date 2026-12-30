package tw.local.workbench

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.IBinder
import android.util.Log
import android.view.*
import kotlin.math.hypot

/** 守在右下角：往內滑就把目前的 App 收進工作台。 */
class TriggerService : Service() {
    private lateinit var wm: WindowManager
    private var corner: View? = null
    private var opening = false
    private lateinit var nm: NotificationManager
    private var connected: Boolean? = null
    private val listener: () -> Unit = { update() }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WindowManager::class.java)
        nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("on", "右下角手勢", NotificationManager.IMPORTANCE_MIN))
        nm.createNotificationChannel(NotificationChannel("need", "Shizuku 沒啟動的提醒", NotificationManager.IMPORTANCE_DEFAULT))
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, status(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, status())
        Hub.onOpen = { open() }
        Hub.listeners += listener
        Hub.bind()
        Updater.check(force = false)
        update()
    }

    private fun status(): Notification {
        val on = Hub.granted()
        val open = if (on) PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            else PendingIntent.getActivity(this, 3, Hub.shizukuIntent(), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, "on").setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("FiveApp")
            .setContentText(if (on) "從右下角往內滑就能打開" else "Shizuku 還沒啟動，點這裡打開")
            .setContentIntent(open).setOngoing(true)
            .addAction(Notification.Action.Builder(null, "打開 FiveApp", PendingIntent.getService(this, 2,
                Intent(this, TriggerService::class.java).setAction("open"), PendingIntent.FLAG_IMMUTABLE)).build())
            .build()
    }

    /** 重開機後等一下再提醒，因為 Shizuku Next 可能正在自己啟動。 */
    private val remind = Runnable {
        if (Hub.granted()) return@Runnable
        nm.notify(2, Notification.Builder(this, "need").setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("FiveApp 還不能用")
            .setContentText(if (Hub.running()) "Shizuku 還沒授權，點這裡處理" else "Shizuku 還沒啟動，點這裡打開")
            .setContentIntent(PendingIntent.getActivity(this, 4,
                if (Hub.running()) Intent(this, MainActivity::class.java) else Hub.shizukuIntent(), PendingIntent.FLAG_IMMUTABLE))
            .setAutoCancel(true).build())
    }

    private fun watch() {
        val now = Hub.granted()
        if (now == connected) return
        connected = now
        nm.notify(1, status())
        Hub.ui.removeCallbacks(remind)
        if (now) nm.cancel(2) else Hub.ui.postDelayed(remind, 75_000)
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (i?.action == "open") open()
        return START_STICKY
    }

    override fun onDestroy() {
        Hub.listeners -= listener; Hub.ui.removeCallbacks(remind); nm.cancel(2); Hub.onOpen = null; want(false); super.onDestroy()
    }

    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); if (corner != null) { hide(); show() } }

    /** 有開「設定裡也能滑」就由無障礙服務放，不然就用一般懸浮窗。 */
    private fun want(on: Boolean) {
        val a = CornerService.now
        if (!on) { hide(); a?.corner(false); return }
        if (a != null && a.corner(true)) hide() else show()
    }

    private fun hide() { corner?.let { runCatching { wm.removeView(it) } }; corner = null }

    private fun update() {
        if (!Hub.enabled) { stopSelf(); return }
        watch()
        Hub.keepDeep()
        want(!Hub.showing)
    }

    private fun show() {
        if (corner != null) return
        val d = resources.displayMetrics.density
        val v = Corner(this, d) { open() }
        if (runCatching { wm.addView(v, Corner.params(d)) }.isSuccess) corner = v
    }

    private fun open() {
        if (opening) return
        if (Hub.remote == null) {
            Hub.bind()
            Hub.toast(if (Hub.running()) "正在連線 Shizuku，請再滑一次" else "Shizuku 沒有啟動，請從通知打開 Shizuku 按「啟動」")
            return
        }
        opening = true
        Hub.io.execute {
            val top = Hub.tasks().firstOrNull { it.display == 0 && it.visible && it.type != "undefined" }
            val i = Intent(this, WorkbenchActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (top != null && top.type == "standard" && top.pkg != packageName)
                i.putExtra("task", top.id).putExtra("pkg", top.pkg).putExtra("user", top.user)
            Hub.ui.post { opening = false; startActivity(i) }
        }
    }
}

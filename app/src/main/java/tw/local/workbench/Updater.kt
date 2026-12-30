package tw.local.workbench

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** 自動檢查 GitHub Releases 發佈更新（不佔背景喚醒鎖、預設每 6 小時最多查一次）。 */
object Updater {
    const val REPO = "czh00/FiveApp"
    const val API_LATEST = "https://api.github.com/repos/$REPO/releases/latest"
    const val RELEASES_PAGE = "https://github.com/$REPO/releases/latest"
    private const val CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L
    private const val CHANNEL_ID = "update"
    private const val NOTIFY_ID = 3

    private val worker = Executors.newSingleThreadExecutor()
    private val prefs get() = Hub.app.getSharedPreferences("workbench", Context.MODE_PRIVATE)

    @Volatile var checking = false
        private set

    /** 使用者是否啟用自動檢查更新（預設開啟） */
    var autoCheck: Boolean
        get() = prefs.getBoolean("autoUpdate", true)
        set(v) { prefs.edit().putBoolean("autoUpdate", v).apply(); Hub.changed() }

    fun currentVersion(): String =
        runCatching { Hub.app.packageManager.getPackageInfo(Hub.app.packageName, 0).versionName }.getOrNull() ?: "0"

    private fun cached(): ReleaseInfo? {
        val tag = prefs.getString("updTag", "").orEmpty()
        val ver = prefs.getString("updVer", "").orEmpty()
        if (tag.isEmpty() || ver.isEmpty()) return null
        return ReleaseInfo(
            tag = tag,
            version = ver,
            name = prefs.getString("updName", tag).orEmpty().ifEmpty { tag },
            body = prefs.getString("updBody", "").orEmpty(),
            pageUrl = prefs.getString("updPage", RELEASES_PAGE).orEmpty().ifEmpty { RELEASES_PAGE },
            apkUrl = prefs.getString("updApk", null)?.takeIf { it.isNotBlank() }
        )
    }

    /** 回傳高於目前安裝版本的最新發佈；若已是最新或尚無資料則回傳 null。 */
    fun available(): ReleaseInfo? {
        val info = cached() ?: return null
        return if (UpdateParser.isNewer(info.version, currentVersion())) info else null
    }

    fun lastCheckTime(): Long = prefs.getLong("updAt", 0L)

    /**
     * 檢查 GitHub 最新發佈。
     * @param force true 時忽略開關與 6 小時間隔限制（手動點擊檢查用）
     */
    fun check(force: Boolean = false, onDone: ((Result<ReleaseInfo?>) -> Unit)? = null) {
        val now = System.currentTimeMillis()
        if (!force && (!autoCheck || now - lastCheckTime() < CHECK_INTERVAL_MS)) {
            onDone?.let { cb -> Hub.ui.post { cb(Result.success(available())) } }
            return
        }
        if (checking) return
        checking = true
        Hub.ui.post { Hub.changed() }
        worker.execute {
            val result = runCatching {
                val info = fetchLatest() ?: throw IllegalStateException("無法解析發佈資訊")
                save(info, System.currentTimeMillis())
                val newer = if (UpdateParser.isNewer(info.version, currentVersion())) info else null
                if (newer != null) notifyIfNeeded(newer) else clearNotification()
                newer
            }.onFailure {
                Log.w("Workbench", "update check: $it")
            }
            checking = false
            Hub.ui.post {
                Hub.changed()
                onDone?.invoke(result)
            }
        }
    }

    private fun fetchLatest(): ReleaseInfo? {
        val conn = (URL(API_LATEST).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "FiveApp/${currentVersion()}")
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            UpdateParser.parseJson(text)
        } finally {
            conn.disconnect()
        }
    }

    private fun save(info: ReleaseInfo, at: Long) {
        prefs.edit()
            .putLong("updAt", at)
            .putString("updTag", info.tag)
            .putString("updVer", info.version)
            .putString("updName", info.name)
            .putString("updBody", info.body)
            .putString("updPage", info.pageUrl.ifBlank { RELEASES_PAGE })
            .putString("updApk", info.apkUrl ?: "")
            .apply()
    }

    private fun notifyIfNeeded(info: ReleaseInfo) {
        if (prefs.getString("updNotified", "") == info.version) return
        runCatching {
            val nm = Hub.app.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "新版本更新通知", NotificationManager.IMPORTANCE_DEFAULT)
            )
            val pi = PendingIntent.getActivity(
                Hub.app, 5,
                Intent(Hub.app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val n = Notification.Builder(Hub.app, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("FiveApp 有新版本 v${info.version}")
                .setContentText("目前 v${currentVersion()}，點這裡查看並下載更新")
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
            nm.notify(NOTIFY_ID, n)
            prefs.edit().putString("updNotified", info.version).apply()
        }.onFailure { Log.w("Workbench", "update notify: $it") }
    }

    private fun clearNotification() {
        runCatching { Hub.app.getSystemService(NotificationManager::class.java).cancel(NOTIFY_ID) }
    }
}

package tw.local.workbench

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** 自動檢查 GitHub Releases 發佈更新，並支援自動下載後透過 Shizuku（ADB）安裝。 */
object Updater {
    const val REPO = "czh00/FiveApp"
    const val API_LATEST = "https://api.github.com/repos/$REPO/releases/latest"
    const val RELEASES_PAGE = "https://github.com/$REPO/releases/latest"
    private const val CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L
    private const val CHANNEL_ID = "update"
    private const val NOTIFY_ID = 3

    private val worker = Executors.newSingleThreadExecutor()
    private val cancelFlag = AtomicBoolean(false)
    private val prefs get() = Hub.app.getSharedPreferences("workbench", Context.MODE_PRIVATE)

    @Volatile var checking = false
        private set
    @Volatile var busy = false
        private set
    @Volatile var installing = false
        private set
    @Volatile var statusText = ""
        private set
    @Volatile var progress = -1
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

    fun cancelDownload() {
        if (!installing) cancelFlag.set(true)
    }

    /**
     * 下載指定版本的 APK 並透過 Shizuku（shell/ADB）自動覆蓋安裝與重新啟動。
     */
    fun downloadAndInstall(
        info: ReleaseInfo,
        onProgress: (percent: Int, text: String, installing: Boolean) -> Unit,
        onDone: (Result<Unit>) -> Unit
    ) {
        val url = info.apkUrl
        if (url.isNullOrBlank()) {
            onDone(Result.failure(IllegalStateException("這個發佈版本沒有找到 APK 檔案")))
            return
        }
        val remote = Hub.remote
        if (remote == null) {
            onDone(Result.failure(IllegalStateException("Shizuku 尚未連線，無法透過 ADB 自動安裝")))
            return
        }
        if (busy) return
        busy = true
        installing = false
        cancelFlag.set(false)
        statusText = "正在準備下載…"
        progress = -1
        Hub.ui.post {
            Hub.changed()
            onProgress(-1, statusText, false)
        }
        worker.execute {
            val tmpFile = File(Hub.app.cacheDir, "fiveapp-update.apk.tmp")
            val apkFile = File(Hub.app.cacheDir, "fiveapp-update.apk")
            val result = runCatching {
                downloadFile(url, tmpFile) { pct, msg ->
                    progress = pct
                    statusText = msg
                    Hub.ui.post { onProgress(pct, msg, false) }
                }
                if (cancelFlag.get()) throw IllegalStateException("已取消下載")
                if (tmpFile.length() < 1024L) throw IllegalStateException("下載的檔案過小")
                val header = ByteArray(4)
                val read = tmpFile.inputStream().use { it.read(header) }
                if (read < 4 || header[0] != 0x50.toByte() || header[1] != 0x4B.toByte() ||
                    header[2] != 0x03.toByte() || header[3] != 0x04.toByte()
                ) {
                    throw IllegalStateException("下載的檔案不是有效的 APK")
                }
                apkFile.delete()
                if (!tmpFile.renameTo(apkFile)) {
                    tmpFile.copyTo(apkFile, overwrite = true)
                    tmpFile.delete()
                }

                installing = true
                progress = -1
                statusText = "正在透過 ADB（Shizuku）安裝 v${info.version}…"
                Hub.ui.post {
                    Hub.changed()
                    onProgress(-1, statusText, true)
                }
                val r = Hub.remote ?: throw IllegalStateException("Shizuku 已斷線，無法繼續安裝")
                val pfd = ParcelFileDescriptor.open(apkFile, ParcelFileDescriptor.MODE_READ_ONLY)
                val res = try {
                    pfd.use {
                        r.installApk(it, apkFile.length(), Hub.app.packageName, MainActivity::class.java.name)
                    }
                } catch (e: android.os.DeadObjectException) {
                    // 自我覆蓋更新時，舊進程或幫手可能剛好在提交成功後結束
                    Log.i("Workbench", "installApk binder closed during self-update: $e")
                    "OK"
                }
                if (res != "OK") {
                    throw IllegalStateException(res.removePrefix("ERR:").ifBlank { "安裝失敗" })
                }
                clearNotification()
                Unit
            }.onFailure {
                Log.w("Workbench", "downloadAndInstall: $it")
            }
            runCatching { tmpFile.delete() }
            runCatching { apkFile.delete() }
            busy = false
            installing = false
            progress = -1
            statusText = ""
            Hub.ui.post {
                Hub.changed()
                onDone(result)
            }
        }
    }

    private fun downloadFile(
        startUrl: String,
        dest: File,
        onProgress: (percent: Int, text: String) -> Unit
    ) {
        var curUrl = startUrl
        var conn: HttpURLConnection? = null
        try {
            var hops = 0
            while (true) {
                conn = (URL(curUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = true
                    connectTimeout = 15000
                    readTimeout = 30000
                    setRequestProperty("Accept", "application/octet-stream")
                    setRequestProperty("User-Agent", "FiveApp/${currentVersion()}")
                }
                val code = conn.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    val next = conn.getHeaderField("Location")
                    conn.disconnect()
                    if (next.isNullOrBlank() || ++hops > 5) throw IllegalStateException("下載重新導向失敗（HTTP $code）")
                    curUrl = URL(URL(curUrl), next).toString()
                    continue
                }
                if (code !in 200..299) throw IllegalStateException("下載失敗（HTTP $code）")
                break
            }
            val c = conn!!
            val total = c.contentLengthLong
            var readTotal = 0L
            var lastUi = 0L
            dest.parentFile?.mkdirs()
            c.inputStream.use { input ->
                dest.outputStream().use { output ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        if (cancelFlag.get()) throw IllegalStateException("已取消下載")
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                        readTotal += n
                        val now = System.currentTimeMillis()
                        if (now - lastUi >= 120L || (total > 0 && readTotal == total)) {
                            lastUi = now
                            if (total > 0) {
                                val pct = ((readTotal * 100L) / total).toInt().coerceIn(0, 100)
                                onProgress(pct, "下載中 $pct%（${fmtMb(readTotal)} / ${fmtMb(total)}）")
                            } else {
                                onProgress(-1, "下載中（${fmtMb(readTotal)}）")
                            }
                        }
                    }
                }
            }
        } finally {
            conn?.disconnect()
        }
    }

    private fun fmtMb(bytes: Long): String = String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
}

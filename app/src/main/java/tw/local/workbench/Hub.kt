package tw.local.workbench

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.widget.Toast
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors

class App : Application() {
    override fun onCreate() { super.onCreate(); Hub.init(this) }
}

/** 全 App 共用：Shizuku 連線、設定、工作台是否開著。 */
object Hub {
    lateinit var app: Context
    val ui = Handler(Looper.getMainLooper())
    val io = Executors.newSingleThreadExecutor()
    /** 讀圖示這類慢慢來的事，不擋畫面也不擋 io */
    val load = Executors.newSingleThreadExecutor()
    /** 給系統回報結果用，不佔主執行緒 */
    val back by lazy { Handler(android.os.HandlerThread("back").apply { start() }.looper) }
    @Volatile var remote: IRemote? = null
    private var binding = false
    val listeners = mutableSetOf<() -> Unit>()

    /** 工作台目前在畫面上 */
    var showing = false
        set(v) { field = v; changed() }

    private val prefs get() = app.getSharedPreferences("workbench", Context.MODE_PRIVATE)
    var enabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(v) { prefs.edit().putBoolean("enabled", v).apply(); changed() }
    var side: Boolean
        get() = prefs.getBoolean("side", true)
        set(v) = prefs.edit().putBoolean("side", v).apply()
    /** 小窗是主視窗的幾倍（拖分隔線調整） */
    var ratio: Float
        get() = prefs.getFloat("ratio", Plan.DEFAULT)
        set(v) = prefs.edit().putFloat("ratio", v).apply()
    /** 工作台開著時把螢幕降到 60Hz */
    var saver: Boolean
        get() = prefs.getBoolean("saver", true)
        set(v) = prefs.edit().putBoolean("saver", v).apply()
    /** 螢幕有沒有比 60Hz 更快的模式；沒有的話「省電」開關就沒有意義 */
    fun fastScreen() = app.getSystemService(android.hardware.display.DisplayManager::class.java)
        .getDisplay(0)?.supportedModes?.any { it.refreshRate > 62f } == true
    /** 上次的小窗組合；固定的前面加 ! */
    var group: List<String>
        get() = prefs.getString("group", "")!!.split(",").filter { it.isNotBlank() }
        set(v) = prefs.edit().putString("group", v.joinToString(",")).apply()

    /** 多個 App 可以同時播放（系統設定，整台平板都有效） */
    val together: Boolean
        get() = android.provider.Settings.System.getString(app.contentResolver, "multi_audio_focus_enabled") == "1"

    fun setTogether(on: Boolean) = io.execute {
        val r = runCatching { remote!!.setMultiAudio(on) }.getOrDefault(-1)
        Log.i("Workbench", "multiAudio $on -> $r")
        toast(when {
            r < 0 -> "這台平板不讓改，沒有變更"
            r == 1 -> "已設定，重新開機後生效"
            on -> "可以同時播放了。正在播的會先停一下，再按播放就好"
            else -> "恢復成一次只播一個"
        })
        ui.post { changed() }
    }

    /** 「設定」「檔案」裡也能滑：用無障礙服務放右下角手勢 */
    var deep: Boolean
        get() = prefs.getBoolean("deep", false)
        private set(v) = prefs.edit().putBoolean("deep", v).apply()

    fun useDeep(on: Boolean) {
        deep = on
        if (!on) { CornerService.now?.disableSelf(); changed(); return }
        deepFor = null; keepDeep()
    }

    private var deepFor: IRemote? = null

    /** 系統有時會把無障礙服務關掉，Shizuku 每次連上時補開一次。只加自己，不動別人的。 */
    fun keepDeep() {
        val r = remote ?: return
        if (!deep || CornerService.now != null || deepFor === r) return
        deepFor = r
        io.execute {
            val key = "enabled_accessibility_services"; val me = "tw.local.workbench/tw.local.workbench.CornerService"
            val old = runCatching { r.exec("settings get secure $key").trim() }.getOrNull() ?: return@execute
            if (old.startsWith("Error")) return@execute
            val list = Deep.add(old, me)
            runCatching { r.exec("settings put secure $key '$list'; settings put secure accessibility_enabled 1") }
            Log.i("Workbench", "deep on")
        }
    }

    fun init(c: Context) {
        app = c
        Shizuku.addBinderReceivedListenerSticky { ui.post { bind(); changed() } }
        Shizuku.addBinderDeadListener { ui.post { remote = null; binding = false; changed() } }
        Shizuku.addRequestPermissionResultListener { _, _ -> ui.post { bind(); changed() } }
    }

    /** 設定精靈做完了，之後直接看一般的設定頁 */
    var setupDone: Boolean
        get() = prefs.getBoolean("setupDone", false) || enabled
        set(v) = prefs.edit().putBoolean("setupDone", v).apply()

    private fun global(key: String): String? = runCatching { android.provider.Settings.Global.getString(app.contentResolver, key) }.getOrNull()
    private fun flag(key: String): Boolean? = when (global(key)) { "1" -> true; "0" -> false; else -> null }

    /**
     * 舊版 Shizuku 移除後，它的背景服務要重開機才會停；沒重開就裝 Next，授權會一直失敗。
     * 所以記下「哪一次開機時還裝著舊版」，跟現在比對。
     */
    private fun needReboot(): Boolean {
        val boot = global("boot_count")?.toIntOrNull() ?: return false
        if (shizukuVersion() != null && !isNext()) { prefs.edit().putInt("oldBoot", boot).apply(); return false }
        return isNext() && prefs.getInt("oldBoot", -1) == boot
    }

    fun setup() = SetupState(
        installed = shizukuVersion() != null, next = isNext(), needReboot = needReboot(),
        running = running(), granted = granted(),
        developer = flag("development_settings_enabled"), wireless = flag("adb_wifi_enabled"),
        overlay = android.provider.Settings.canDrawOverlays(app), enabled = enabled
    )

    const val SHIZUKU = "moe.shizuku.privileged.api"
    const val SHIZUKU_NEXT = "https://github.com/rushiranpise/Shizuku-Next/releases/latest"

    /** 目前裝的 Shizuku 版本；沒裝是 null。原版和 Next 的套件名稱相同，用版本名稱分辨。 */
    fun shizukuVersion(): String? =
        runCatching { app.packageManager.getPackageInfo(SHIZUKU, 0).versionName }.getOrNull()

    fun isNext() = shizukuVersion()?.contains("next", true) == true

    fun shizukuIntent(): android.content.Intent = app.packageManager.getLaunchIntentForPackage(SHIZUKU)
        ?: android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(SHIZUKU_NEXT))
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)

    fun changed() { listeners.toList().forEach { it() } }

    fun running() = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
    fun granted() = running() && runCatching {
        !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    var onOpen: (() -> Unit)? = null
    var onCopied: ((String) -> Unit)? = null
    private val cb = object : ICallback.Stub() {
        override fun copied(mime: String) { ui.post { onCopied?.invoke(mime) } }
    }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(n: ComponentName?, b: IBinder?) {
            binding = false
            remote = if (b != null && b.pingBinder()) IRemote.Stub.asInterface(b) else null
            runCatching { remote?.callback(cb) }
            ui.post { changed() }
        }
        override fun onServiceDisconnected(n: ComponentName?) {
            remote = null; binding = false
            ui.post { changed() }
        }
    }

    fun bind() {
        if (remote != null || binding || !granted()) return
        val ver = app.packageManager.getPackageInfo(app.packageName, 0).longVersionCode.toInt()
        val args = Shizuku.UserServiceArgs(ComponentName(app, RemoteService::class.java))
            .daemon(false).processNameSuffix("remote").debuggable(false).version(ver)
        binding = true
        runCatching { Shizuku.bindUserService(args, conn) }
            .onFailure { binding = false; Log.w("Workbench", "bind: $it") }
    }

    /** 請在背景執行緒呼叫 */
    fun tasks(): List<TaskInfo> = TaskParser.read(remote?.tasks() ?: "")

    fun toast(s: String) = ui.post { Toast.makeText(app, s, Toast.LENGTH_LONG).show() }
    fun dp(v: Int) = (v * app.resources.displayMetrics.density).toInt()
}

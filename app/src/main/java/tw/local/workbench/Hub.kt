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
    fun tasks(): List<TaskInfo> = TaskParser.parse(remote?.exec("am stack list") ?: "")

    fun toast(s: String) = ui.post { Toast.makeText(app, s, Toast.LENGTH_LONG).show() }
    fun dp(v: Int) = (v * app.resources.displayMetrics.density).toInt()
}

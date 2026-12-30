package tw.local.workbench

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * 跑在 Shizuku 裡（shell 身分，免 Root）。
 * 每個 App 放進自己的虛擬螢幕，畫面送回工作台顯示，所以小窗能等比例縮小、換位也不用重排。
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi")
class RemoteService(ctx: Context) : IRemote.Stub() {
    private val shellCtx = ShellContext(ctx)
    private val displays = ConcurrentHashMap<Int, VirtualDisplay>()
    private val activeSurfaces = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()

    private class ShellContext(base: Context) : ContextWrapper(base) {
        override fun getPackageName() = "com.android.shell"
        override fun getOpPackageName() = "com.android.shell"
        override fun getApplicationContext(): Context = this
        override fun getAttributionSource(): AttributionSource =
            AttributionSource.Builder(2000).setPackageName("com.android.shell").build()
    }

    private val wms by lazy {
        Class.forName("android.view.WindowManagerGlobal").getMethod("getWindowManagerService").invoke(null)!!
    }
    private val atms by lazy {
        Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)!!
    }
    private val setDisplay by lazy {
        InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType)
    }
    private val injector: (InputEvent) -> Unit by lazy {
        val c = runCatching { Class.forName("android.hardware.input.InputManagerGlobal") }
            .getOrElse { Class.forName("android.hardware.input.InputManager") }
        val o = c.getMethod("getInstance").invoke(null)
        val m = c.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType);
        { e: InputEvent -> m.invoke(o, e, 0) }
    }

    @Volatile private var lastCreateLog = ""
    @Volatile private var lastUserDiag = ""
    @Volatile private var installing = false
    override fun serviceVersion(): Int = Hub.REMOTE_VER
    override fun userDiag(): String = lastUserDiag

    override fun isUserLocked(userId: Int): Boolean {
        if (userId == 0) return false
        return runCatching {
            val um = shellCtx.getSystemService(Context.USER_SERVICE) as android.os.UserManager
            val uh = android.os.UserHandle::class.java.getMethod("of", Int::class.javaPrimitiveType)
                .invoke(null, userId) as android.os.UserHandle
            val quiet = runCatching { um.isQuietModeEnabled(uh) }.getOrNull()
            val unlocked = runCatching { um.isUserUnlocked(uh) }.getOrNull()
            val running = runCatching { um.isUserRunning(uh) }.getOrNull()
            quiet == true || unlocked == false || running == false
        }.getOrDefault(false)
    }

    /** 透過 Shizuku（shell/ADB 身分）安裝更新 APK，避免 App 私有快取目錄權限限制。 */
    override fun installApk(
        apk: android.os.ParcelFileDescriptor,
        size: Long,
        pkg: String,
        launchActivity: String
    ): String {
        val tmp = java.io.File("/data/local/tmp/fiveapp-update.apk")
        var succeeded = false
        installing = true
        try {
            releaseAll()
            android.os.ParcelFileDescriptor.AutoCloseInputStream(apk).use { input ->
                tmp.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                        total += n
                    }
                    if (size > 0L && total != size) return "ERR:APK 傳輸不完整（$total/$size bytes）"
                    if (total < 1024L) return "ERR:APK 檔案過小（$total bytes）"
                }
            }
            val header = ByteArray(4)
            val hRead = tmp.inputStream().use { it.read(header) }
            if (hRead < 4 || header[0] != 0x50.toByte() || header[1] != 0x4B.toByte() ||
                header[2] != 0x03.toByte() || header[3] != 0x04.toByte()
            ) {
                return "ERR:下載的檔案不是有效的 APK"
            }
            runCatching { tmp.setReadable(true, false) }

            val p = ProcessBuilder("pm", "install", "-r", "-t", tmp.absolutePath)
                .redirectErrorStream(true)
                .start()
            val outBuf = StringBuilder()
            val reader = Thread {
                runCatching { p.inputStream.bufferedReader().forEachLine { outBuf.append(it).append('\n') } }
            }.apply { start() }
            val finished = p.waitFor(120, TimeUnit.SECONDS)
            if (!finished) {
                p.destroyForcibly()
                return "ERR:安裝逾時（超過 120 秒）"
            }
            reader.join(2000)
            val out = outBuf.toString().trim()
            Log.i("Workbench", "installApk: $out")
            val err = UpdateParser.formatInstallError(out)
            if (err != null) return "ERR:$err"

            succeeded = true
            runCatching {
                val safePkg = pkg.filter { it.isLetterOrDigit() || it == '.' || it == '_' }
                val safeAct = launchActivity.filter { it.isLetterOrDigit() || it == '.' || it == '_' || it == '$' }
                if (safePkg.isNotEmpty() && safeAct.isNotEmpty()) {
                    ProcessBuilder("sh", "-c", "sleep 1; am start -n $safePkg/$safeAct >/dev/null 2>&1").start()
                }
            }
            return "OK"
        } catch (e: Throwable) {
            Log.e("Workbench", "installApk failed", e)
            return "ERR:${e.message ?: e.toString()}"
        } finally {
            runCatching { tmp.delete() }
            val clientLost = deathBinder?.isBinderAlive == false
            installing = false
            if (succeeded && clientLost) {
                Log.i("Workbench", "installApk done after client died, scheduling remote exit")
                Thread {
                    runCatching { Thread.sleep(2500) }
                    exitProcess(0)
                }.start()
            }
        }
    }

    override fun create(surface: Surface, w: Int, h: Int, dpi: Int): Int {
        if (!surface.isValid) {
            lastCreateLog = "invalid surface ${w}x$h dpi=$dpi"
            throw IllegalStateException("Surface 無效（${w}x$h）")
        }
        val dm = DisplayManager::class.java.getDeclaredConstructor(Context::class.java)
            .apply { isAccessible = true }.newInstance(shellCtx)
        var flags = 1 or 8 or (1 shl 6)                       // 公開、只放自己的內容、可觸控
        if (Build.VERSION.SDK_INT >= 33) flags = flags or (1 shl 10) or (1 shl 13) // 受信任、不出觸控聲
        val ownFocus = if (Build.VERSION.SDK_INT >= 33) flags or (1 shl 14) else flags
        val vName = "fiveapp-${SystemClock.uptimeMillis()}"

        var d = runCatching { dm.createVirtualDisplay(vName, w, h, dpi, surface, ownFocus) }
            .onFailure { Log.w("Workbench", "create with OWN_FOCUS failed, fallback: $it") }
            .getOrNull()
        var id = d?.display?.displayId ?: -1
        var usedFlags = ownFocus
        if (d == null || id <= 0) {
            val firstId = id
            runCatching { d?.release() }
            Log.w("Workbench", "create with OWN_FOCUS returned invalid id=$firstId, retry without OWN_FOCUS")
            usedFlags = flags
            d = dm.createVirtualDisplay("$vName-b", w, h, dpi, surface, flags)
            id = d?.display?.displayId ?: -1
        }
        lastCreateLog = "name=$vName ${w}x$h dpi=$dpi flags=$usedFlags id=$id alive=${displays.keys}"
        if (d == null || id <= 0) {
            runCatching { d?.release() }
            throw IllegalStateException("建立虛擬螢幕失敗（displayId=$id, ${w}x$h）")
        }
        displays[id] = d
        activeSurfaces += id
        recorder.start()
        // 鍵盤顯示在該視窗裡；App 要求直橫向時不要把整個虛擬螢幕轉過去
        call(wms, "setDisplayImePolicy", id, 0)
        call(wms, "setIgnoreOrientationRequest", id, true)
        return id
    }

    private fun call(o: Any, name: String, vararg a: Any) {
        runCatching {
            o.javaClass.methods.first { it.name == name && it.parameterTypes.size == a.size }.invoke(o, *a)
        }.onFailure { Log.w("Workbench", "$name: ${it.cause ?: it}") }
    }

    override fun resize(displayId: Int, w: Int, h: Int, dpi: Int) { displays[displayId]?.resize(w, h, dpi) }

    override fun release(displayId: Int) {
        if (displayId == lastFocused) lastFocused = -1
        activeSurfaces -= displayId
        displays.remove(displayId)?.release()
    }

    override fun releaseAll() {
        lastFocused = -1
        activeSurfaces.clear()
        val all = displays.values.toList()
        displays.clear()
        all.forEach { runCatching { it.release() } }
        Log.i("Workbench", "releaseAll count=${all.size}")
    }

    override fun displayCount(): Int = displays.size

    /** 關掉畫面但留著 App（虛擬螢幕會進入 STATE_OFF 省電、不搶螢幕常亮） */
    override fun park(displayId: Int) {
        activeSurfaces -= displayId
        displays[displayId]?.surface = null
    }

    /** 回到工作台時重新接上原本的虛擬螢幕畫面 */
    override fun attach(displayId: Int, surface: Surface) {
        val d = displays[displayId] ?: return
        if (!surface.isValid) return
        d.surface = surface
        activeSurfaces += displayId
        recorder.start()
    }

    override fun touch(displayId: Int, e: MotionEvent) {
        recorder.lastTouch = SystemClock.uptimeMillis()
        if (e.actionMasked == MotionEvent.ACTION_DOWN && displayId != lastFocused) {
            focusDisplay(displayId)
        }
        inject(displayId, e)
    }

    private val recorder = PauseRecorder(::exec, ::states) { activeSurfaces.isNotEmpty() }

    override fun tasks(): String = TaskParser.write(taskList())

    /**
     * 依序嘗試多種原生啟動路徑，並在每個路徑後短暫檢查是否被 ZUI 攔截成 com.zui.resolver；
     * 本體（userId=0）與分身（userId!=0）分開記錄最佳模式，避免分身所需的 MULTIPLE_TASK 影響本體冷啟動。
     */
    @Volatile private var bestOwnerMode: String? = null
    @Volatile private var bestCloneMode: String? = null

    private fun waitLanded(displayId: Int, timeoutMs: Long): TaskInfo? {
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < end) {
            val t = taskList().firstOrNull { it.display == displayId }
            if (t != null) return t
            Thread.sleep(100)
        }
        return null
    }

    private fun removeTaskQuiet(taskId: Int) {
        runCatching {
            val m = atms.javaClass.methods.firstOrNull { it.name == "removeTask" && it.parameterTypes.size == 1 }
            m?.invoke(atms, taskId)
        }
    }

    override fun startMain(pkg: String, component: String, userId: Int, displayId: Int): String {
        val cn = android.content.ComponentName.unflattenFromString(component)
            ?: return "ERR:bad_component:$component"
        val userHandle = runCatching {
            android.os.UserHandle::class.java.getMethod("of", Int::class.javaPrimitiveType).invoke(null, userId) as android.os.UserHandle
        }.getOrElse { return "ERR:user_handle:${it.cause ?: it}" }
        val opts = android.app.ActivityOptions.makeBasic().setLaunchDisplayId(displayId).toBundle()
        val isOwner = userId == 0

        val flagsStd = android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
            android.content.Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
        val flagsMulti = flagsStd or android.content.Intent.FLAG_ACTIVITY_MULTIPLE_TASK
        val useFlags = if (isOwner) flagsStd else flagsMulti

        val modes = LinkedHashMap<String, () -> String>()
        modes["LA"] = {
            val la = shellCtx.getSystemService(Context.LAUNCHER_APPS_SERVICE) as android.content.pm.LauncherApps
            la.startMainActivity(cn, userHandle, null, opts)
            "ok"
        }
        if (isOwner) {
            // 本體冷啟動優先走標準 am start（不加 MULTIPLE_TASK，避免單實例遊戲冷啟動異常）
            modes["AM_STD"] = {
                val out = exec("am start --user 0 --display $displayId -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n '$component'")
                if (out.contains("Error") || out.contains("Exception")) throw IllegalStateException(out.replace('\n', ' ').take(90))
                out.replace('\n', ' ').take(100)
            }
        }
        modes["ILA"] = {
            val b = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java)
                .invoke(null, "launcherapps") as android.os.IBinder
            val s = Class.forName("android.content.pm.ILauncherApps\$Stub")
                .getMethod("asInterface", android.os.IBinder::class.java).invoke(null, b)!!
            val m = s.javaClass.methods.firstOrNull {
                it.name == "startActivityAsUserWithFeature" || it.name == "startActivityAsUser"
            } ?: throw NoSuchMethodException("no startActivityAsUser on ILauncherApps")
            val args = m.parameterTypes.map { t ->
                when (t) {
                    android.content.ComponentName::class.java -> cn
                    android.os.UserHandle::class.java -> userHandle
                    android.os.Bundle::class.java -> opts
                    String::class.java -> "com.android.shell"
                    android.content.Intent::class.java -> android.content.Intent(android.content.Intent.ACTION_MAIN)
                        .addCategory(android.content.Intent.CATEGORY_LAUNCHER).setComponent(cn).addFlags(useFlags)
                    else -> null
                }
            }.toTypedArray()
            m.invoke(s, *args)
            "ok(${m.name}/${m.parameterTypes.size})"
        }
        modes["ATMS_LAUNCHER_UID"] = {
            val intent = android.content.Intent(android.content.Intent.ACTION_MAIN)
                .addCategory(android.content.Intent.CATEGORY_LAUNCHER)
                .setComponent(cn)
                .addFlags(useFlags)
            val m = atms.javaClass.methods.firstOrNull {
                it.name == "startActivityAsUser" && it.parameterTypes.size == 12 &&
                    it.parameterTypes[11] == Int::class.javaPrimitiveType
            } ?: throw NoSuchMethodException("no startActivityAsUser/12")
            val code = m.invoke(atms, null, "com.android.shell", null, intent, null, null, null, 0, 0, null, opts, userId) as? Int ?: -1
            if (code < 0) throw IllegalStateException("code=$code")
            "code=$code"
        }
        modes["ATMS_NOACT_NULL"] = {
            val intent = android.content.Intent().setComponent(cn).addFlags(useFlags)
            val m = atms.javaClass.methods.firstOrNull {
                it.name == "startActivityAsUser" && it.parameterTypes.size == 12 &&
                    it.parameterTypes[11] == Int::class.javaPrimitiveType
            } ?: throw NoSuchMethodException("no startActivityAsUser/12")
            val code = m.invoke(atms, null, null, null, intent, null, null, null, 0, 0, null, opts, userId) as? Int ?: -1
            if (code < 0) throw IllegalStateException("code=$code")
            "code=$code"
        }
        modes["ATMS_NOACT_SHELL"] = {
            val intent = android.content.Intent().setComponent(cn).addFlags(useFlags)
            val m = atms.javaClass.methods.firstOrNull {
                it.name == "startActivityAsUser" && it.parameterTypes.size == 12 &&
                    it.parameterTypes[11] == Int::class.javaPrimitiveType
            } ?: throw NoSuchMethodException("no startActivityAsUser/12")
            val code = m.invoke(atms, null, "com.android.shell", null, intent, null, null, null, 0, 0, null, opts, userId) as? Int ?: -1
            if (code < 0) throw IllegalStateException("code=$code")
            "code=$code"
        }
        if (!isOwner) {
            modes["AM_MULTI"] = {
                val out = exec("am start --user $userId --display $displayId --activity-multiple-task -f 0x10200000 -n '$component'")
                out.replace('\n', ' ').take(100)
            }
        }

        val savedMode = if (isOwner) bestOwnerMode else bestCloneMode
        val ordered = modes.entries.sortedBy { if (it.key == savedMode) 0 else 1 }
        val trace = ArrayList<String>()
        var lastResolverTask = -1
        for ((name, fn) in ordered) {
            val res = runCatching(fn)
            if (res.isFailure) {
                val err = res.exceptionOrNull()?.let { it.cause ?: it }.toString().take(90)
                trace += "$name:ERR($err)"
                continue
            }
            val msg = res.getOrDefault("")
            val waitMs = if (isOwner) 1400L else 900L
            val landed = waitLanded(displayId, waitMs)
            if (landed != null && landed.pkg == pkg) {
                if (isOwner) bestOwnerMode = name else bestCloneMode = name
                trace += "$name:WIN(t=${landed.id},u=${landed.user})"
                return "OK:$name|" + trace.joinToString("; ")
            }
            if (landed != null && landed.pkg == "com.zui.resolver") {
                lastResolverTask = landed.id
                trace += "$name:RESOLVER(t=${landed.id},$msg)"
                // 若還沒試完其他路徑，先收掉這次的 resolver 避免干擾下一條
                if (name != ordered.last().key) {
                    removeTaskQuiet(landed.id)
                    Thread.sleep(150)
                }
                continue
            }
            if (landed == null && isOwner) {
                // 本體冷啟動（尤其大型 Unity 遊戲）沒有被攔截成 resolver、只是還沒建好 task：
                // 不要連續補發其他啟動模式，避免把剛啟動的遊戲重複拉起或蓋掉
                trace += "$name:PENDING($msg)"
                return "OK:$name|PENDING|" + trace.joinToString("; ")
            }
            trace += "$name:MISS(${landed?.pkg ?: "none"},$msg)"
        }
        // 若所有路徑都觸發了 resolver，保留最後一個在畫面上方便使用者或後續處理
        if (lastResolverTask > 0) {
            return "RESOLVER:" + trace.joinToString("; ")
        }
        return "ERR:" + trace.joinToString("; ")
    }

    override fun zuiProbe(): String = runCatching {
        val users = exec("pm list users").trim()
        val actDump = exec("dumpsys activity activities")
        val resolver = actDump.lines().filter {
            it.contains("zui.resolver", true) || it.contains("ListUserActivity", true) ||
                it.contains("monsterhunter", true) || it.contains("launchedFromPackage", true)
        }.take(24).joinToString("\n")
        val props = exec("getprop ro.zui.version.display; getprop ro.com.zui.version").trim()
        val pkgs = exec("pm list packages").lines().filter {
            it.contains("clone", true) || it.contains("multi", true) ||
                it.contains("resolver", true) || it.contains("parallel", true)
        }.take(20).joinToString("\n")
        val powerDump = exec("dumpsys power").lines().filter {
            it.contains("mWakefulness=", true) ||
                it.contains("mHoldScreenWindow=", true) ||
                it.contains("mScreenOffTimeoutSetting=", true) ||
                it.contains("mUserActivityTimeoutOverrideFromWindowManager=", true) ||
                it.contains("mStayOn=", true) ||
                it.contains("Wake Locks:", true) ||
                it.contains("PARTIAL_WAKE_LOCK", true) ||
                it.contains("SCREEN_BRIGHT_WAKE_LOCK", true) ||
                it.contains("FULL_WAKE_LOCK", true) ||
                it.contains("fiveapp", true) ||
                it.contains("workbench", true)
        }.take(24).joinToString("\n")
        "create:$lastCreateLog\naliveDisplays:${displays.keys} activeSurfaces:$activeSurfaces\nuserDiag:\n$lastUserDiag\npower:\n$powerDump\nusers:\n$users\nresolver:\n$resolver\nprops:\n$props\npkgs:\n$pkgs"
    }.getOrElse { "probe err: $it" }

    /**
     * 找出所有非 0 使用者（例如 Y700 應用分身 900~903／999、三星安全資料夾 150、Dual Messenger 95、工作設定檔 10 等）內的可啟動 App。
     * 依序嘗試：LauncherApps.getActivityList → PackageManager.queryIntentActivitiesAsUser → cmd package query-activities → pm list packages -3。
     * 每個使用者的存取結果與例外都會寫入 lastUserDiag，避免 Knox 限制時無聲失敗。
     */
    override fun userApps(): String = runCatching {
        val myUid = android.os.Process.myUid()
        val users = listUsers().filter { it.id != 0 }
        val diag = ArrayList<String>()
        diag += "uid=$myUid users=${users.map { "${it.id}:${it.name}" }}"
        if (users.isEmpty()) {
            lastUserDiag = diag.joinToString("\n")
            return@runCatching ""
        }
        val out = ArrayList<UserAppEntry>()
        val um = runCatching { shellCtx.getSystemService(Context.USER_SERVICE) as android.os.UserManager }.getOrNull()
        val la = runCatching { shellCtx.getSystemService(Context.LAUNCHER_APPS_SERVICE) as android.content.pm.LauncherApps }.getOrNull()
        val pm = shellCtx.packageManager
        val mainIntent = android.content.Intent(android.content.Intent.ACTION_MAIN)
            .addCategory(android.content.Intent.CATEGORY_LAUNCHER)

        for (u in users) {
            val found = LinkedHashMap<String, String>()
            val labels = LinkedHashMap<String, String>()
            val methods = ArrayList<String>()
            val errs = ArrayList<String>()
            val state = ArrayList<String>()
            val userHandle = runCatching {
                android.os.UserHandle::class.java.getMethod("of", Int::class.javaPrimitiveType).invoke(null, u.id) as android.os.UserHandle
            }.getOrNull()

            if (um != null && userHandle != null) {
                runCatching { state += "run=${um.isUserRunning(userHandle)}" }
                runCatching { state += "unlocked=${um.isUserUnlocked(userHandle)}" }
                runCatching { state += "quiet=${um.isQuietModeEnabled(userHandle)}" }
            }

            // 1) LauncherApps.getActivityList
            if (la != null && userHandle != null) {
                runCatching {
                    val list = la.getActivityList(null, userHandle)
                    var added = 0
                    list.forEach { info ->
                        val pkg = info.applicationInfo.packageName
                        val comp = info.componentName.flattenToString()
                        if (found.putIfAbsent(pkg, comp) == null) added++
                        val l = info.label?.toString().orEmpty()
                        if (l.isNotBlank()) labels.putIfAbsent(pkg, l)
                    }
                    methods += "LA:$added"
                }.onFailure { errs += "LA:${(it.cause ?: it).toString().take(90)}" }
            }

            // 2) PackageManager.queryIntentActivitiesAsUser
            runCatching {
                val m = pm.javaClass.methods.firstOrNull {
                    it.name == "queryIntentActivitiesAsUser" && it.parameterTypes.size == 3 &&
                        it.parameterTypes[0] == android.content.Intent::class.java &&
                        it.parameterTypes[1] == Int::class.javaPrimitiveType &&
                        it.parameterTypes[2] == Int::class.javaPrimitiveType
                }
                if (m != null) {
                    @Suppress("UNCHECKED_CAST")
                    val list = m.invoke(pm, mainIntent, 0, u.id) as List<android.content.pm.ResolveInfo>
                    var added = 0
                    list.forEach { ri ->
                        val ai = ri.activityInfo ?: return@forEach
                        val pkg = ai.packageName ?: return@forEach
                        val cls = ai.name ?: return@forEach
                        if (pkg == "android" || cls.contains("ResolverActivity") || cls.contains("ChooserActivity")) return@forEach
                        if (found.putIfAbsent(pkg, "$pkg/$cls") == null) added++
                        runCatching { ri.loadLabel(pm).toString() }.getOrNull()?.takeIf { it.isNotBlank() }?.let { labels.putIfAbsent(pkg, it) }
                    }
                    methods += "PM:$added"
                }
            }.onFailure { errs += "PM:${(it.cause ?: it).toString().take(90)}" }

            // 3) cmd package query-activities（相容 Y700 等 ROM）
            val q = exec("cmd package query-activities --brief --user ${u.id} -a android.intent.action.MAIN -c android.intent.category.LAUNCHER")
            UserParser.extractError(q)?.let { errs += "CMD:$it" }
            val qActs = UserParser.parseActivities(q)
            var cmdAdded = 0
            qActs.forEach { (pkg, comp) -> if (found.putIfAbsent(pkg, comp) == null) cmdAdded++ }
            methods += "CMD:$cmdAdded"

            // 4) 部分 ROM 的 query-activities 可能不完整，再補掃該使用者的第三方套件；若已被權限封鎖則跳過避免空轉
            val pmRaw = exec("pm list packages -3 --user ${u.id}")
            val pmErr = UserParser.extractError(pmRaw)
            if (pmErr != null) {
                errs += "PM3:$pmErr"
            } else {
                val pkgs = pmRaw.lines()
                    .mapNotNull { l -> l.trim().removePrefix("package:").takeIf { it.isNotBlank() && it != l.trim() } }
                var pm3Added = 0
                for (pkg in pkgs) {
                    if (pkg in found) continue
                    val compRaw = exec("cmd package resolve-activity --brief --user ${u.id} -a android.intent.action.MAIN -c android.intent.category.LAUNCHER $pkg")
                    val resErr = UserParser.extractError(compRaw)
                    if (resErr != null) {
                        errs += "RES:$resErr"
                        break
                    }
                    val comp = UserParser.parseActivities(compRaw).firstOrNull()?.second ?: continue
                    if (found.putIfAbsent(pkg, comp) == null) pm3Added++
                }
                methods += "PM3:$pm3Added"
            }

            for ((pkg, comp) in found) {
                val lbl = labels[pkg] ?: appLabelAsUser(pkg, u.id)
                out += UserAppEntry(u.id, u.name, pkg, comp, lbl)
            }
            val sec = AppRef.isSecureFolder(u.id, u.name)
            diag += "u=${u.id}(${u.name}) secure=$sec count=${found.size} state=${state} methods=${methods} errs=${errs}"
        }
        lastUserDiag = diag.joinToString("\n")
        Log.i("Workbench", "userApps\n$lastUserDiag")
        UserParser.writeUserApps(out)
    }.getOrElse {
        lastUserDiag = "uid=${android.os.Process.myUid()} fatal=${it.cause ?: it}"
        Log.w("Workbench", "userApps: $it")
        ""
    }

    private fun listUsers(): List<UserAccount> {
        val merged = LinkedHashMap<Int, UserAccount>()
        runCatching {
            val um = shellCtx.getSystemService(Context.USER_SERVICE)!!
            val m = um.javaClass.methods.firstOrNull { it.name == "getUsers" && it.parameterTypes.isEmpty() }
                ?: um.javaClass.methods.firstOrNull { it.name == "getUsers" && it.parameterTypes.size == 1 }
            val list = if (m != null && m.parameterTypes.isEmpty()) m.invoke(um) as List<*>
            else if (m != null) m.invoke(um, true) as List<*>
            else emptyList<Any?>()
            list.forEach { ui ->
                ui ?: return@forEach
                val c = ui.javaClass
                val id = runCatching { c.getField("id").getInt(ui) }.getOrNull() ?: return@forEach
                val name = runCatching { c.getField("name").get(ui) as? String }.getOrNull().orEmpty()
                merged[id] = UserAccount(id, name)
            }
        }
        runCatching {
            val la = shellCtx.getSystemService(Context.LAUNCHER_APPS_SERVICE) as android.content.pm.LauncherApps
            la.profiles.forEach { uh ->
                val id = runCatching { uh.javaClass.getMethod("getIdentifier").invoke(uh) as Int }.getOrNull() ?: return@forEach
                if (id != 0) merged.putIfAbsent(id, UserAccount(id, if (id == 150) "Secure Folder" else ""))
            }
        }
        UserParser.parseUsers(exec("pm list users")).forEach { u ->
            val old = merged[u.id]
            if (old == null || (old.name.isBlank() && u.name.isNotBlank())) merged[u.id] = u
        }
        return merged.values.sortedBy { it.id }
    }

    private fun appLabelAsUser(pkg: String, userId: Int): String = runCatching {
        val pm = shellCtx.packageManager
        val m = pm.javaClass.methods.firstOrNull {
            it.name == "getApplicationInfoAsUser" && it.parameterTypes.size == 3 &&
                it.parameterTypes[0] == String::class.java &&
                it.parameterTypes[1] == Int::class.javaPrimitiveType &&
                it.parameterTypes[2] == Int::class.javaPrimitiveType
        }
        val ai = if (m != null) m.invoke(pm, pkg, 0, userId) as android.content.pm.ApplicationInfo
        else pm.getApplicationInfo(pkg, 0)
        ai.loadLabel(pm).toString()
    }.getOrDefault("")

    /**
     * 直接問系統，不要每次都開一個 am 程序；工作台每 2 秒會問一次，累積起來很吃電。
     * 系統版本不同、問不到時，才退回原本的指令。
     */
    private fun taskList(): List<TaskInfo> = runCatching {
        val all = atms.javaClass.methods.first { it.name == "getAllRootTaskInfos" && it.parameterTypes.isEmpty() }.invoke(atms) as List<*>
        val out = ArrayList<TaskInfo>()
        for (r in all) {
            val c = r!!.javaClass
            val ids = c.getField("childTaskIds").get(r) as IntArray
            val names = c.getField("childTaskNames").get(r) as Array<*>
            val userIds = c.getField("childTaskUserIds").get(r) as IntArray
            if (userIds.size != ids.size) throw IllegalStateException("childTaskUserIds size mismatch")
            val display = c.getField("displayId").getInt(r)
            val visible = c.getField("visible").getBoolean(r)
            val type = when (c.getMethod("getActivityType").invoke(r) as Int) { 0 -> "undefined"; 1 -> "standard"; 2 -> "home"; 3 -> "recents"; else -> "other" }
            ids.forEachIndexed { i, id ->
                out += TaskInfo(id, (names.getOrNull(i) as? String ?: "unknown").substringBefore("/"), display, visible, type, userIds[i])
            }
        }
        out
    }.getOrElse {
        if (!warned) { warned = true; Log.w("Workbench", "tasks: ${it.cause ?: it}") }
        TaskParser.parse(exec("am stack list"))
    }
    private var warned = false
    override fun report(): String = recorder.report()

    override fun key(displayId: Int, code: Int) {
        val t = SystemClock.uptimeMillis()
        for (a in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP))
            inject(displayId, KeyEvent(t, t, a, code, 0, 0, -1, 0, 0, InputDevice.SOURCE_KEYBOARD))
    }

    private fun inject(id: Int, e: InputEvent) {
        runCatching { setDisplay.invoke(e, id); injector(e) }
            .onFailure { Log.w("Workbench", "inject: ${it.cause ?: it}") }
    }

    override fun exec(cmd: String): String = try {
        val p = ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor(8, TimeUnit.SECONDS)
        out
    } catch (e: Throwable) { "Error: $e" }

    override fun front(taskId: Int) {
        runCatching {
            val m = atms.javaClass.methods.first { it.name == "moveTaskToFront" }
            m.invoke(atms, null, "com.android.shell", taskId, 0, null)
        }.onFailure { Log.w("Workbench", "front: ${it.cause ?: it}") }
    }

    override fun focus(taskId: Int) = call(atms, "setFocusedTask", taskId)

    /**
     * Android 內建的「多個 App 可以同時出聲」，平常是關的，所以後播的會讓先播的暫停。
     * 每切換一次系統都會讓正在播的停一下，所以只在使用者按開關時才切，不跟著工作台開關。
     */
    override fun setMultiAudio(on: Boolean): Int {
        val want = if (on) "1" else "0"
        fun now() = exec("settings get system multi_audio_focus_enabled").trim()
        runCatching {
            val b = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java)
                .invoke(null, "audio") as android.os.IBinder
            val s = Class.forName("android.media.IAudioService\$Stub")
                .getMethod("asInterface", android.os.IBinder::class.java).invoke(null, b)!!
            s.javaClass.methods.first { it.name == "setMultiAudioFocusEnabled" }.apply { isAccessible = true }.invoke(s, on)
        }.onFailure { Log.w("Workbench", "multiAudio: ${it.cause ?: it}") }
        val v = now()
        if (v == want || (!on && v != "1")) return 0
        // 直接切不行就寫設定，下次開機時系統會讀
        exec("settings put system multi_audio_focus_enabled $want")
        return if (now() == want) 1 else -1
    }

    /** 跟觸控走同一條排隊的路，保證「先切焦點、再點下去」，鍵盤才會每次都出來。 */
    override fun focusDisplay(displayId: Int) {
        val m = atms.javaClass.methods.firstOrNull { it.name == "focusTopTask" && it.parameterTypes.size == 1 }
        if (m != null && runCatching { m.invoke(atms, displayId) }.isSuccess) {
            lastFocused = displayId
            return
        }
        taskList().firstOrNull { it.display == displayId }?.let { focus(it.id); lastFocused = displayId }
    }
    @Volatile private var lastFocused = -1

    // ── 小窗播放鍵、跨視窗貼上 ─────────────────

    private val ui = android.os.Handler(android.os.Looper.getMainLooper())
    @Volatile private var cb: ICallback? = null
    @Volatile private var deathBinder: android.os.IBinder? = null
    private val clientDied = android.os.IBinder.DeathRecipient {
        Log.w("Workbench", "client process died, releasing ${displays.size} displays installing=$installing")
        releaseAll()
        if (!installing) exitProcess(0)
    }

    /** 剪貼簿、媒體這些系統服務，在這種沒有完整啟動的程序裡要先自己初始化一次。 */
    private val modules by lazy {
        runCatching { Class.forName("android.app.ActivityThread").getDeclaredMethod("initializeMainlineModules").apply { isAccessible = true }.invoke(null) }
            .onFailure { Log.w("Workbench", "modules: ${it.cause ?: it}") }.isSuccess
    }

    override fun callback(c: ICallback?) {
        runCatching { deathBinder?.unlinkToDeath(clientDied, 0) }
        cb = c
        deathBinder = c?.asBinder()
        runCatching { deathBinder?.linkToDeath(clientDied, 0) }
            .onFailure { Log.w("Workbench", "linkToDeath: $it") }
        ui.post { runCatching { clip.hashCode() }.onFailure { Log.w("Workbench", "clip: ${it.cause ?: it}") } }
    }

    /** 只看「有沒有複製新的東西」和它的種類，不讀內容。 */
    private val clip by lazy {
        val c = android.content.ClipboardManager::class.java
            .getDeclaredConstructor(Context::class.java, android.os.Handler::class.java)
            .apply { isAccessible = true }.newInstance(shellCtx, ui)
        c.addPrimaryClipChangedListener {
            val d = runCatching { c.primaryClipDescription }.getOrNull()
            val mime = d?.let { if (it.mimeTypeCount > 0) it.getMimeType(0) else null } ?: "text/plain"
            runCatching { cb?.copied(mime) }
        }
        c
    }

    private val sessions by lazy {
        modules
        android.media.session.MediaSessionManager::class.java.getDeclaredConstructor(Context::class.java)
            .apply { isAccessible = true }.newInstance(shellCtx)
    }

    private fun controllers() = sessions.getActiveSessions(null)
    private fun playing(c: android.media.session.MediaController) = when (c.playbackState?.state) {
        android.media.session.PlaybackState.STATE_PLAYING, android.media.session.PlaybackState.STATE_BUFFERING -> true
        android.media.session.PlaybackState.STATE_PAUSED -> false
        else -> null
    }

    override fun media(): String = runCatching {
        controllers().mapNotNull { c -> playing(c)?.let { c.packageName to it } }.groupBy({ it.first }, { it.second })
            .map { (p, v) -> p + "=" + if (v.any { it }) 1 else 0 }.joinToString(",")
    }.getOrElse { Log.w("Workbench", "media: ${it.cause ?: it}"); "" }

    /** 每個 App 的播放狀態，給停止紀錄用 */
    private fun states(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (c in controllers()) {
            val s = c.playbackState?.state ?: continue
            val name = when (s) { 3 -> "PLAYING"; 2 -> "PAUSED"; 6 -> "BUFFERING"; else -> s.toString() }
            if (out[c.packageName] != "PLAYING") out[c.packageName] = name
        }
        return out
    }

    override fun toggleMedia(pkg: String) {
        runCatching {
            val all = controllers().filter { it.packageName == pkg && playing(it) != null }
            val on = all.filter { playing(it) == true }
            if (on.isNotEmpty()) on.forEach { it.transportControls.pause() } else all.firstOrNull()?.transportControls?.play()
        }.onFailure { Log.w("Workbench", "toggle: ${it.cause ?: it}") }
    }

    override fun paste(displayId: Int, x: Float, y: Float) {
        Thread {
            focusDisplay(displayId)
            Thread.sleep(150)
            if (x >= 0) {
                val t = SystemClock.uptimeMillis()
                for (a in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                    val e = MotionEvent.obtain(t, SystemClock.uptimeMillis(), a, x, y, 0)
                    e.source = InputDevice.SOURCE_TOUCHSCREEN
                    inject(displayId, e); e.recycle(); Thread.sleep(40)
                }
                Thread.sleep(600) // 等輸入框準備好
            }
            val t = SystemClock.uptimeMillis()
            val ctrl = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
            fun k(a: Int, c: Int, m: Int) = inject(displayId, KeyEvent(t, SystemClock.uptimeMillis(), a, c, 0, m, -1, 0, 0, InputDevice.SOURCE_KEYBOARD))
            k(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_CTRL_LEFT, ctrl)
            k(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_V, ctrl); k(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_V, ctrl)
            k(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_CTRL_LEFT, 0)
        }.start()
    }

    override fun destroy() {
        runCatching { deathBinder?.unlinkToDeath(clientDied, 0) }
        releaseAll()
        exitProcess(0)
    }
}

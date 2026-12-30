package tw.local.workbench

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.*
import rikka.shizuku.Shizuku

/** 第一次用時一步一步帶著設定；設定好以後是一般的設定頁，平常不用進來。 */
class MainActivity : Activity() {
    private lateinit var root: LinearLayout
    private var asked = false
    /** 正在看設定精靈 */
    private var guide = false
    private val passed = mutableSetOf<Step>()
    private val listener: () -> Unit = { render() }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val holder = FrameLayout(this)
        holder.addView(root, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_HORIZONTAL))
        val sc = ScrollView(this).apply { setBackgroundColor(0xFF11171C.toInt()); addView(holder) }
        window.setDecorFitsSystemWindows(false)
        sc.setOnApplyWindowInsetsListener { v, i ->
            val s = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val side = maxOf(Hub.dp(20), (resources.displayMetrics.widthPixels - Hub.dp(600)) / 2)
            v.setPadding(side, s.top + Hub.dp(24), side, s.bottom + Hub.dp(24)); i
        }
        setContentView(sc)
        guide = b?.getBoolean("guide") ?: !Hub.setupDone
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    override fun onResume() {
        super.onResume()
        Hub.listeners += listener
        Hub.bind()
        if (Hub.enabled && Settings.canDrawOverlays(this)) startForegroundService(Intent(this, TriggerService::class.java))
        Updater.check(force = false)
        render()
    }

    override fun onSaveInstanceState(b: Bundle) { super.onSaveInstanceState(b); b.putBoolean("guide", guide) }

    override fun onPause() { Hub.listeners -= listener; super.onPause() }

    private fun text(s: String, size: Float, color: Int = Color.WHITE) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); setLineSpacing(0f, 1.2f)
    }

    private fun card(title: String, sub: String, end: View?, click: (() -> Unit)?) {
        val c = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply { setColor(0xFF1F2A32.toInt()); cornerRadius = Hub.dp(16).toFloat() }
            val p = Hub.dp(18); setPadding(p, p, p, p)
        }
        val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        t.addView(text(title, 17f))
        t.addView(text(sub, 14f, 0xFFB6C2CA.toInt()))
        c.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        if (end != null) c.addView(end)
        if (click != null) c.setOnClickListener { click() }
        root.addView(c, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Hub.dp(12) })
    }

    private fun mark(ok: Boolean) = text(if (ok) "✓" else "去開啟", 16f, if (ok) 0xFF86EFAC.toInt() else 0xFFFBBF24.toInt())
        .apply { typeface = Typeface.DEFAULT_BOLD; setPadding(Hub.dp(12), 0, 0, 0) }

    // ── 設定精靈 ─────────────────────────────

    private fun button(s: String, main: Boolean, f: () -> Unit) = text(s, 17f, if (main) 0xFF2A2200.toInt() else 0xFFFBBF24.toInt()).apply {
        typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER; setPadding(Hub.dp(18), 0, Hub.dp(18), 0)
        minimumHeight = Hub.dp(52)
        if (main) background = GradientDrawable().apply { setColor(0xFFFBBF24.toInt()); cornerRadius = Hub.dp(26).toFloat() }
        setOnClickListener { f() }
    }

    private fun go(i: Intent, fail: String = "打不開，請自己到系統設定裡找") {
        runCatching { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { Hub.toast(fail) }
    }

    /** 每一步：標題、要做的事、按鈕 */
    private fun wizard() {
        val s = Hub.setup()
        val step = Setup.now(s, passed)
        android.util.Log.i("Workbench", "setup $step $s")
        val total = Setup.shown.size
        root.addView(text("FiveApp", 28f).apply { typeface = Typeface.DEFAULT_BOLD })
        root.addView(text(if (step == Step.DONE) "設定完成" else "第一次設定・第 ${Setup.number(step)} 步，共 $total 步", 15f, 0xFFB6C2CA.toInt()))
        val dots = LinearLayout(this).apply { setPadding(0, Hub.dp(12), 0, Hub.dp(4)) }
        val done = if (step == Step.DONE) total else Setup.number(step) - 1
        repeat(total) { i ->
            dots.addView(View(this).apply {
                background = GradientDrawable().apply {
                    cornerRadius = Hub.dp(3).toFloat()
                    setColor(if (i < done) 0xFF86EFAC.toInt() else if (i == done) 0xFFFBBF24.toInt() else 0x33FFFFFF)
                }
            }, LinearLayout.LayoutParams(0, Hub.dp(6), 1f).apply { marginEnd = Hub.dp(6) })
        }
        root.addView(dots)

        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(0xFF1F2A32.toInt()); cornerRadius = Hub.dp(20).toFloat() }
            val p = Hub.dp(24); setPadding(p, p, p, p)
        }
        fun title(t: String) = c.addView(text(t, 22f).apply { typeface = Typeface.DEFAULT_BOLD; setPadding(0, 0, 0, Hub.dp(6)) })
        fun say(t: String) = c.addView(text(t, 16f, 0xFFD5DDE2.toInt()).apply { setPadding(0, Hub.dp(4), 0, Hub.dp(4)) })
        fun list(vararg a: String) = a.forEachIndexed { i, t ->
            val r = LinearLayout(this).apply { setPadding(0, Hub.dp(6), 0, Hub.dp(6)) }
            r.addView(text("${i + 1}", 16f, 0xFFFBBF24.toInt()).apply { typeface = Typeface.DEFAULT_BOLD }, LinearLayout.LayoutParams(Hub.dp(26), -2))
            r.addView(text(t, 16f), LinearLayout.LayoutParams(0, -2, 1f)); c.addView(r)
        }
        fun warn(t: String) = c.addView(text(t, 15f, 0xFFFDE68A.toInt()).apply {
            background = GradientDrawable().apply { setColor(0x26FBBF24); cornerRadius = Hub.dp(12).toFloat() }
            val p = Hub.dp(12); setPadding(p, p, p, p)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Hub.dp(10) })
        fun act(t: String, main: Boolean = true, f: () -> Unit) = c.addView(button(t, main, f),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = Hub.dp(if (main) 18 else 8) })
        /** 有些平板查不準，讓使用者自己確認，不要卡在這裡 */
        fun manual() = act("我做好了，下一步", false) { passed += step; render() }

        when (step) {
            Step.INSTALL -> {
                title("安裝 Shizuku Next")
                say("FiveApp要靠它才能把別的 App 放進視窗。免費、免 Root。")
                list("按下面的按鈕，打開下載頁", "選檔名結尾是 .apk、名字裡沒有 debug 的那個", "下載完點它安裝，再回到這裡")
                act("去下載 Shizuku Next") { go(Intent(Intent.ACTION_VIEW, Uri.parse(Hub.SHIZUKU_NEXT)), "打不開瀏覽器") }
            }
            Step.REBOOT -> {
                title("先把平板重新開機")
                say("你剛從舊版 Shizuku 換成 Shizuku Next。舊版的背景服務還在跑，不重開機的話，授權會一直失敗。")
                list("按住電源鍵，選「重新啟動」", "開機後再打開FiveApp，會從這裡接著做")
            }
            Step.DEVELOPER -> {
                title("打開「開發人員選項」")
                list("按下面的按鈕，找到「版本號碼」或「軟體版本」（有些平板要再點進「版本資訊」）", "連續點 7 下，看到「您現在是開發人員」就好了", "回到這裡，會自動檢查")
                act("打開「關於平板」") { go(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)) }
                manual()
            }
            Step.WIRELESS -> {
                title("打開「無線偵錯」")
                list("先確定平板連著 Wi-Fi", "按下面的按鈕，把「USB 偵錯」和「無線偵錯」都打開", "跳出「允許在這個網路上使用無線偵錯嗎？」就勾選「一律允許」，再按「允許」")
                act("打開「開發人員選項」") { go(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
                manual()
            }
            Step.START -> {
                title("啟動 Shizuku")
                say("第一次要先配對，之後就不用了。")
                list("打開 Shizuku Next，在「透過無線偵錯啟動」按「配對」。問要不要允許通知時，按「允許」",
                    "到「開發人員選項」→「無線偵錯」→「使用配對碼配對裝置」，讓 6 位數字留在畫面上",
                    "從螢幕上方拉下通知，在 Shizuku 的通知按「輸入配對碼」，填那 6 位數字",
                    "回到 Shizuku Next，按「啟動」")
                warn("配對碼是填在「通知」裡，不會跳出輸入框。這一步最多人卡住。")
                act("打開 Shizuku Next") { go(Hub.shizukuIntent()) }
                act("打開「開發人員選項」", false) { go(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
            }
            Step.GRANT -> {
                title("授權給FiveApp")
                say("按下面的按鈕，跳出視窗後選「一律允許」。")
                if (asked) warn("還沒授權成功。如果視窗一閃就不見，把平板重新開機，啟動 Shizuku 後再試一次。")
                act("授權") { asked = true; runCatching { Shizuku.requestPermission(1) }.onFailure { Hub.toast("Shizuku 沒有回應，請重新啟動它") } }
            }
            Step.OVERLAY -> {
                title("允許顯示在其他 App 上面")
                say("用來偵測右下角的手勢。")
                list("按下面的按鈕", "把「FiveApp」的開關打開，再按返回")
                act("去開啟") { go(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
            }
            Step.ENABLE -> {
                title("最後一步：打開手勢")
                say("打開後，螢幕右下角會出現一個小圓弧。")
                act("啟用工作台") { Hub.enabled = true; startForegroundService(Intent(this, TriggerService::class.java)) }
            }
            Step.DONE -> {
                title("都好了，試試看")
                list("打開任何一個 App", "從右下角的小圓弧往內滑，它就會變成主視窗", "點旁邊的小窗換位，點「＋」加 App")
                warn("想要重開機後也能自動恢復：到 Shizuku Next 的設定，打開「開機時啟動」。聯想平板還要在系統設定裡，允許 Shizuku Next 和FiveApp「自啟動」。")
                act("完成") { Hub.setupDone = true; guide = false; render() }
                act("打開 Shizuku Next", false) { go(Hub.shizukuIntent()) }
            }
        }
        root.addView(c, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Hub.dp(12) })
        val foot = LinearLayout(this)
        foot.addView(button("看圖文教學", false) { open("https://steve19860004.github.io/timeline-macrodroid-guide/workbench.html") })
        if (step != Step.DONE) foot.addView(button("我會自己設定", false) { Hub.setupDone = true; guide = false; render() })
        root.addView(foot, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Hub.dp(12) })
    }

    private fun render() {
        root.removeAllViews()
        if (guide) { wizard(); return }
        root.addView(text("FiveApp", 28f).apply { typeface = Typeface.DEFAULT_BOLD })
        val overlay = Settings.canDrawOverlays(this)
        val ready = overlay && Hub.granted()
        val update = Updater.available()

        if (update != null) card(
            if (Updater.busy) "正在更新至 v${update.version}" else "發現新版本 v${update.version}",
            if (Updater.busy) Updater.statusText.ifBlank { "處理中…" } else "目前 v${Updater.currentVersion()}・點這裡下載並透過 ADB 安裝（${update.name}）",
            text(if (Updater.busy) "處理中" else "更新", 16f, if (Updater.busy) 0xFFFBBF24.toInt() else 0xFF86EFAC.toInt()).apply {
                typeface = Typeface.DEFAULT_BOLD; setPadding(Hub.dp(12), 0, 0, 0)
            }
        ) { if (!Updater.busy) showUpdateDialog(update) }

        if (!ready) card("一步一步帶你設定", "會自動檢查哪裡還沒弄好，照著做就可以", text("開始", 16f, 0xFFFBBF24.toInt()).apply {
            typeface = Typeface.DEFAULT_BOLD; setPadding(Hub.dp(12), 0, 0, 0) }) { passed.clear(); guide = true; render() }

        card("Shizuku Next", when {
            Hub.granted() -> "已連線（${Hub.shizukuVersion() ?: "版本不明"}）"
            Hub.running() && asked -> "還沒授權成功。授權畫面一閃就不見的話，把平板重新開機，再啟動 Shizuku 試一次"
            Hub.running() -> "點一下授權，選「一律允許」"
            Hub.shizukuVersion() == null -> "還沒安裝。點一下去下載"
            else -> "還沒啟動。點一下打開，按「啟動」後再回來"
        }, mark(Hub.granted()), if (Hub.granted()) null else { {
            if (Hub.running()) { asked = true; runCatching { Shizuku.requestPermission(1) } }
            else startActivity(Hub.shizukuIntent())
        } })
        if (Hub.shizukuVersion() != null && !Hub.isNext())
            card("換成 Shizuku Next", "可以開機自動啟動，不用每次重開機都按。要先移除目前的 Shizuku；其他用到它的 App 也要重新授權",
                text("去下載", 16f, 0xFFFBBF24.toInt()).apply { typeface = Typeface.DEFAULT_BOLD; setPadding(Hub.dp(12), 0, 0, 0) }) {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Hub.SHIZUKU_NEXT)))
            }
        card("懸浮窗權限", if (overlay) "已開啟" else "用來偵測右下角的手勢", mark(overlay),
            if (overlay) null else { {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } })
        val sw = Switch(this).apply {
            isChecked = Hub.enabled && ready; isEnabled = ready; contentDescription = "啟用工作台"
            setOnCheckedChangeListener { _, on ->
                Hub.enabled = on
                if (on) startForegroundService(Intent(context, TriggerService::class.java))
            }
        }
        card("啟用工作台", if (ready) "打開後就能離開這個畫面，在任何 App 裡使用" else if (Hub.enabled && Settings.canDrawOverlays(this)) "已開啟，等 Shizuku 啟動後就能用"
            else "先完成上面兩項", sw, null)

        if (ready && Hub.remote != null) {
            val cur = Hub.layout
            val desc = when (cur) {
                LayoutMode.STACK -> "2X1（上下均分，適合手機）"
                LayoutMode.GRID -> "2X2（均分，支援多重觸控）"
                LayoutMode.COLUMNS -> "1X4（均分，支援多重觸控）"
                LayoutMode.TOP -> "上方小窗＋主視窗"
                LayoutMode.SIDE -> "左側小窗＋主視窗"
            }
            card("預設佈局", desc, text("切換", 16f, 0xFFFBBF24.toInt()).apply {
                typeface = Typeface.DEFAULT_BOLD; setPadding(Hub.dp(12), 0, 0, 0)
            }) {
                val modes = LayoutMode.entries
                val labels = modes.map { it.label }.toTypedArray()
                android.app.AlertDialog.Builder(this)
                    .setTitle("選擇預設佈局")
                    .setSingleChoiceItems(labels, modes.indexOf(cur)) { d, which ->
                        Hub.layout = modes[which]
                        d.dismiss()
                        render()
                    }
                    .show()
            }
        }
        if (ready && Hub.remote != null) card("「設定」「檔案」裡也能滑",
            "這兩個 App 會藏起一般的懸浮窗。打開後改用無障礙服務放右下角的小圓弧，不會讀取畫面", Switch(this).apply {
                isChecked = Hub.deep; contentDescription = "設定裡也能滑"
                setOnCheckedChangeListener { _, on -> Hub.useDeep(on) }
            }, null)
        if (ready && Hub.remote != null) card("可以同時播放",
            "兩個 App 的影片不會互相暫停。整台平板都有效，移除本 App 前請先關掉", Switch(this).apply {
                isChecked = Hub.together; contentDescription = "可以同時播放"
                setOnCheckedChangeListener { _, on -> Hub.setTogether(on) }
            }, null)
        if (ready && Hub.remote != null) card("釋放殘留虛擬視窗",
            "如果裝置無法進入待機或畫面異常，點這裡強制釋放所有背景虛擬螢幕", text("釋放", 16f, 0xFFFCA5A5.toInt()).apply {
                typeface = Typeface.DEFAULT_BOLD; setPadding(Hub.dp(12), 0, 0, 0)
            }) {
            Hub.io.execute {
                val n = runCatching { Hub.remote?.displayCount() ?: 0 }.getOrDefault(0)
                runCatching { Hub.remote?.releaseAll() }
                Hub.toast(if (n > 0) "已釋放 $n 個殘留虛擬視窗" else "目前沒有殘留虛擬視窗")
            }
        }
        if (ready) card("影片自己停掉，或跳出「沒有回應」？", "點這裡複製紀錄，貼給開發者就能查原因", null) {
            Hub.io.execute {
                val rep = listOf(
                    "■ 服務版本\nremoteVer=${Hub.remoteVer} expected=${Hub.REMOTE_VER}",
                    Hub.lastGroupDiag.takeIf { it.isNotBlank() }?.let { "■ 群組啟動診斷\n$it" }.orEmpty(),
                    Hub.lastCloneDiag.takeIf { it.isNotBlank() }?.let { "■ 分身診斷\n$it" }.orEmpty(),
                    runCatching { Hub.remote?.zuiProbe() }.getOrNull()?.takeIf { it.isNotBlank() }?.let { "■ ZUI 探測\n$it" }.orEmpty(),
                    Stall.report(),
                    runCatching { Hub.remote?.report() }.getOrNull().orEmpty()
                ).filter { it.isNotBlank() }.joinToString("\n\n")
                Hub.ui.post {
                    if (rep.isBlank()) Hub.toast("目前沒有紀錄。等問題出現後再來按") else {
                        val v = packageManager.getPackageInfo(packageName, 0).versionName
                        getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(
                            android.content.ClipData.newPlainText("log", "FiveApp $v｜${Build.MODEL}｜Android ${Build.VERSION.RELEASE}｜${Build.DISPLAY}\n$rep"))
                        Hub.toast("已複製")
                    }
                }
            }
        }

        root.addView(text("怎麼用", 19f).apply { typeface = Typeface.DEFAULT_BOLD; setPadding(0, Hub.dp(28), 0, Hub.dp(6)) })
        listOf(
            "打開" to "在任何 App 裡，從右下角的小圓弧往內滑",
            "換位" to "小窗模式點左邊小窗；2X1／2X2／1X4 點左上角 ••• →「交換／移動視窗位置…」",
            "佈局切換" to "點左上角 ••• →「切換佈局…」，可選左側小窗、上方小窗、2X1、2X2、1X4",
            "多重觸控" to "2X1、2X2 與 1X4 下，每個視窗都能直接操作，也支援同時用多根手指操作不同視窗與單窗多指手勢",
            "加 App" to "點 ＋",
            "調整大小" to "拖主視窗和小窗中間那條線，點兩下恢復。小窗太大放不下時，順著那一排滑就能看到其他的",
            "省電" to "工作台開著時，螢幕會先降到 60Hz。想要更順就點主視窗上面的 •••，把「省電」關掉",
            "小窗播放、暫停" to "點小窗右下角的按鈕",
            "不換位操作小窗" to "長按小窗，選「放大操作」",
            "跨視窗貼上" to "複製後，把跳出來的黃色標籤拖到要貼的地方",
            "移除" to "小窗往左滑",
            "排順序、固定" to "長按小窗，拖動或放開",
            "工作組" to "點主視窗上面的 •••，選「工作組」，可以存起來、放到桌面",
            "三星安全資料夾" to "請先在主畫面解鎖安全資料夾（建議設為只解鎖一次），之後就能在視窗內執行；未解鎖時虛擬視窗無法顯示解鎖畫面",
            "重開機後" to "到 Shizuku Next 的設定打開「開機時啟動」，手勢會自己回來",
            "回到全螢幕" to "從主視窗右下角往外滑"
        ).forEach { (a, b) ->
            val r = LinearLayout(this).apply { setPadding(0, Hub.dp(7), 0, Hub.dp(7)) }
            r.addView(text(a, 16f, 0xFFFBBF24.toInt()), LinearLayout.LayoutParams(Hub.dp(130), -2))
            r.addView(text(b, 16f), LinearLayout.LayoutParams(0, -2, 1f))
            root.addView(r)
        }
        root.addView(text("銀行、Netflix 這類禁止截圖的 App，放進工作台可能會是黑畫面。", 13f, 0xFF93A1AB.toInt())
            .apply { setPadding(0, Hub.dp(18), 0, 0) })
        val curVer = Updater.currentVersion()
        val updSub = when {
            Updater.checking -> "正在檢查 GitHub 發佈…"
            update != null -> "發現新版本 v${update.version}（目前 v$curVer），點這裡更新"
            Updater.lastCheckTime() > 0L -> "目前 v$curVer，已是最新版本（點這裡立即檢查）"
            else -> "目前 v$curVer・自動偵測 GitHub Releases（點這裡立即檢查）"
        }
        val updSwitch = Switch(this).apply {
            isChecked = Updater.autoCheck; contentDescription = "自動檢查更新"
            setOnCheckedChangeListener { _, on ->
                Updater.autoCheck = on
                if (on) Updater.check(force = true)
            }
        }
        card("自動檢查更新", updSub, updSwitch) {
            if (update != null) { showUpdateDialog(update); return@card }
            if (Updater.checking) return@card
            Hub.toast("正在檢查更新…")
            Updater.check(force = true) { res ->
                res.onSuccess { info ->
                    if (info != null) showUpdateDialog(info)
                    else Hub.toast("目前已是最新版本（v$curVer）")
                }.onFailure {
                    Hub.toast("檢查更新失敗：${it.message ?: "網路錯誤"}")
                }
            }
        }
        support()
        root.addView(text("版本 " + packageManager.getPackageInfo(packageName, 0).versionName, 13f, 0xFF93A1AB.toInt()))
    }

    private fun showUpdateDialog(info: ReleaseInfo) {
        if (isFinishing || isDestroyed) return
        val notes = info.body.takeIf { it.isNotBlank() } ?: "自動下載最新 APK 並透過 Shizuku（ADB）安裝。"
        val canAdb = Hub.remote != null && !info.apkUrl.isNullOrBlank()
        val extra = when {
            info.apkUrl.isNullOrBlank() -> "\n\n（此版本未附帶 APK 檔案，請改至發佈頁查看）"
            Hub.remote == null -> "\n\n（Shizuku 尚未連線，無法自動安裝；請先啟動 Shizuku，或改用瀏覽器下載）"
            else -> ""
        }
        val msg = "目前版本：v${Updater.currentVersion()}\n最新版本：v${info.version}（${info.tag}）\n\n$notes$extra"
        val b = android.app.AlertDialog.Builder(this)
            .setTitle("發現新版本 ${info.name}")
            .setMessage(msg)
            .setNegativeButton("稍後", null)
        if (canAdb) {
            b.setPositiveButton("下載並安裝") { _, _ -> startAutoUpdate(info) }
            b.setNeutralButton("瀏覽器下載") { _, _ -> open(info.apkUrl ?: info.pageUrl) }
        } else {
            b.setPositiveButton("瀏覽器下載") { _, _ -> open(info.apkUrl ?: info.pageUrl) }
            b.setNeutralButton("查看發佈頁") { _, _ -> open(info.pageUrl) }
        }
        b.show()
    }

    private fun startAutoUpdate(info: ReleaseInfo) {
        if (isFinishing || isDestroyed) return
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = Hub.dp(20); setPadding(p, Hub.dp(14), p, Hub.dp(8))
        }
        val status = text("正在準備下載…", 15f, Color.WHITE)
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            isIndeterminate = true
        }
        box.addView(status)
        box.addView(bar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Hub.dp(14) })

        val dlg = android.app.AlertDialog.Builder(this)
            .setTitle("自動更新至 v${info.version}")
            .setView(box)
            .setCancelable(false)
            .setNegativeButton("取消") { d, _ ->
                Updater.cancelDownload()
                d.dismiss()
            }
            .create()
        dlg.show()

        Updater.downloadAndInstall(
            info = info,
            onProgress = { pct, msg, isInstalling ->
                if (isFinishing || isDestroyed) return@downloadAndInstall
                status.text = msg
                if (pct in 0..100 && !isInstalling) {
                    bar.isIndeterminate = false
                    bar.progress = pct
                } else {
                    bar.isIndeterminate = true
                }
                if (isInstalling) {
                    dlg.getButton(android.app.AlertDialog.BUTTON_NEGATIVE)?.isEnabled = false
                }
            },
            onDone = { res ->
                if (isFinishing || isDestroyed) return@downloadAndInstall
                res.onSuccess {
                    status.text = "安裝完成，正在重新開啟…"
                    bar.isIndeterminate = true
                    Hub.ui.postDelayed({ runCatching { if (dlg.isShowing) dlg.dismiss() } }, 1500)
                }.onFailure { err ->
                    runCatching { if (dlg.isShowing) dlg.dismiss() }
                    val msg = err.message ?: "更新失敗"
                    if (msg == "已取消下載") {
                        Hub.toast(msg)
                    } else {
                        android.app.AlertDialog.Builder(this)
                            .setTitle("自動更新失敗")
                            .setMessage(msg)
                            .setPositiveButton("瀏覽器下載") { _, _ -> open(info.apkUrl ?: info.pageUrl) }
                            .setNegativeButton("關閉", null)
                            .show()
                    }
                }
            }
        )
    }

    private fun open(url: String) = runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        .onFailure { Hub.toast("打不開瀏覽器") }

    private fun support() {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(0xFF1F2A32.toInt()); cornerRadius = Hub.dp(16).toFloat() }
            val p = Hub.dp(18); setPadding(p, p, p, Hub.dp(8))
        }
        c.addView(text("☕ 支持開發・回報問題", 17f))
        c.addView(text("本 App 永久免費、不鎖功能。大部分改進來自網友回報；覺得好用的話，歡迎請開發者喝杯咖啡，讓工具繼續更新。", 14f, 0xFFB6C2CA.toInt()))
        val git = "https://github.com/steve19860004/tablet-workbench/issues/new?template="
        listOf(
            "☕ 支持開發（贊助）" to "https://steve19860004.github.io/timeline-macrodroid-guide/support.html?app=workbench",
            "🐞 回報 bug" to git + "bug.yml",
            "💡 提功能建議" to git + "feature.yml",
            "📖 圖文教學" to "https://steve19860004.github.io/timeline-macrodroid-guide/workbench.html"
        ).forEach { (t, u) ->
            c.addView(text(t, 16f, 0xFFFBBF24.toInt()).apply { gravity = Gravity.CENTER_VERTICAL; setOnClickListener { open(u) } },
                LinearLayout.LayoutParams(-1, Hub.dp(48)))
        }
        root.addView(c, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Hub.dp(24); bottomMargin = Hub.dp(16) })
    }
}

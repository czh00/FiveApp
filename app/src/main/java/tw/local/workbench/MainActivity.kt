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

/** 只做一件事：把手勢打開。平常不用進來。 */
class MainActivity : Activity() {
    private lateinit var root: LinearLayout
    private var asked = false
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
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    override fun onResume() {
        super.onResume()
        Hub.listeners += listener
        Hub.bind()
        if (Hub.enabled && Settings.canDrawOverlays(this)) startForegroundService(Intent(this, TriggerService::class.java))
        render()
    }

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

    private fun render() {
        root.removeAllViews()
        root.addView(text("平板工作台", 28f).apply { typeface = Typeface.DEFAULT_BOLD })
        val overlay = Settings.canDrawOverlays(this)
        val ready = overlay && Hub.granted()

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
        if (ready) card("影片自己停掉？", "點這裡複製紀錄，貼給開發者就能查原因", null) {
            val rep = runCatching { Hub.remote?.report() }.getOrNull().orEmpty()
            if (rep.isBlank()) Hub.toast("目前沒有紀錄。等影片停掉後再來按") else {
                val v = packageManager.getPackageInfo(packageName, 0).versionName
                getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(
                    android.content.ClipData.newPlainText("log", "平板工作台 $v｜${Build.MODEL}｜Android ${Build.VERSION.RELEASE}｜${Build.DISPLAY}\n$rep"))
                Hub.toast("已複製")
            }
        }

        root.addView(text("怎麼用", 19f).apply { typeface = Typeface.DEFAULT_BOLD; setPadding(0, Hub.dp(28), 0, Hub.dp(6)) })
        listOf(
            "打開" to "在任何 App 裡，從右下角的小圓弧往內滑",
            "換位" to "點左邊的小窗",
            "加 App" to "點 ＋",
            "調整大小" to "拖主視窗和小窗中間那條線，點兩下恢復",
            "小窗播放、暫停" to "點小窗右下角的按鈕",
            "不換位操作小窗" to "長按小窗，選「放大操作」",
            "跨視窗貼上" to "複製後，把跳出來的黃色標籤拖到要貼的地方",
            "移除" to "小窗往左滑",
            "排順序、固定" to "長按小窗，拖動或放開",
            "工作組" to "點主視窗上面的 •••，選「工作組」，可以存起來、放到桌面",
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
        support()
        root.addView(text("版本 " + packageManager.getPackageInfo(packageName, 0).versionName, 13f, 0xFF93A1AB.toInt()))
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

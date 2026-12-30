package tw.local.workbench

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.*
import android.view.animation.PathInterpolator
import android.widget.*
import kotlin.math.abs
import kotlin.math.hypot

/** 工作台畫面：panes[0] 是主視窗，其餘是小窗。 */
class WorkbenchActivity : Activity() {
    private inner class Pane(
        var pkg: String,
        var task: Int,
        var pinned: Boolean,
        var user: Int = 0,
        var component: String? = null,
        var userTag: String? = null
    ) {
        fun key() = AppRef.id(pkg, user)
        fun saveKey() = AppRef.format(pkg, user, pinned)
        var display = -1
        var slot = -1
        var born = SystemClock.uptimeMillis()
        var closed = false
        @Volatile var rendered = false
        var retried = false
        val tex = TextureView(this@WorkbenchActivity)
        val icon = ImageView(this@WorkbenchActivity)
        val pin = View(this@WorkbenchActivity)
        val view = FrameLayout(this@WorkbenchActivity)
        /** 小窗右下角的播放／暫停 */
        val play = TextView(this@WorkbenchActivity)
        /** 每個視窗獨立的透明觸控層（FLAG_SPLIT_TOUCH），支援跨視窗與單視窗內多重觸控 */
        var glass: Glass? = null
        val touchStream = TouchStream()
        var lastProps = emptyArray<MotionEvent.PointerProperties>()
        var lastCoords = emptyArray<MotionEvent.PointerCoords>()
        var surface: Surface? = null
    }

    private val panes = mutableListOf<Pane>()
    /** 已從工作台移除、但 App 還活著的螢幕 */
    private val parked = java.util.concurrent.CopyOnWriteArraySet<Int>()
    /** 本次啟動批次已被認領的 taskId，避免同套件不同分身互相搶到同一個 task */
    private val claimedTasks = java.util.concurrent.CopyOnWriteArraySet<Int>()
    private lateinit var root: FrameLayout
    private lateinit var plus: TextView
    private val emptyPlus = mutableListOf<PlusOverlay>()
    private lateinit var cornerMark: View
    private lateinit var activeDot: View
    private lateinit var grip: Grip
    private var menuOverlay: MenuOverlay? = null
    private var plan: Plan? = null
    private var opened = false
    private var unlockRegistered = false
    private val unlockReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            if (i?.action == Intent.ACTION_USER_PRESENT) {
                wakeDisplay()
                Hub.ui.postDelayed(wakeTask, 220)
            }
        }
    }
    private val wakeTask = Runnable { wakeDisplay() }
    /** 均分模式下目前有鍵盤／返回鍵焦點的視窗 */
    private var focused: Pane? = null
    private var focusedDisplay = -1
    /** 小窗拉大到一排放不下時，已經滑了多少 */
    private var scroll = 0f
    private var picker: View? = null
    private var leaving = false
    private var suspended = false
    private var launchingCount = 0
    private val ease = PathInterpolator(0.2f, 0f, 0f, 1f)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (Hub.remote == null && !Hub.granted()) {
            Hub.toast("Shizuku 還沒啟動，請先完成設定")
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish(); return
        }
        window.setDecorFitsSystemWindows(false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        calm()
        root = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF26323B.toInt(), 0xFF11171C.toInt())
            )
            clipChildren = false
        }
        plus = TextView(this).apply {
            text = "＋"; textSize = 30f; gravity = Gravity.CENTER; setTextColor(0xCCFFFFFF.toInt())
            background = GradientDrawable().apply { setColor(0x1FFFFFFF); cornerRadius = Hub.dp(12).toFloat() }
            contentDescription = "加入 App"
            setOnClickListener { showPicker() }
        }
        cornerMark = object : View(this) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
                strokeWidth = Hub.dp(4).toFloat(); color = 0xE6FFFFFF.toInt()
            }
            override fun onDraw(c: Canvas) {
                val m = p.strokeWidth
                c.drawArc(m - width, m - height, width - m, height - m, 12f, 66f, false, p)
            }
        }
        activeDot = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFF22C55E.toInt())
                setStroke(Hub.dp(1), 0xCC11171C.toInt())
            }
            visibility = View.GONE
            contentDescription = "目前焦點視窗"
        }
        grip = Grip()
        root.addView(plus); root.addView(grip); root.addView(activeDot, FrameLayout.LayoutParams(Hub.dp(9), Hub.dp(9)))
        setContentView(root)
        root.setOnApplyWindowInsetsListener { _, i -> root.post { relayout(false) }; i }
        root.addOnLayoutChangeListener { _, l, t, r, bt, ol, ot, or, ob ->
            if (r - l != or - ol || bt - t != ob - ot) root.post { relayout(false) }
        }
        if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(0) { back() }
        root.background.alpha = 0
        android.animation.ObjectAnimator.ofInt(root.background, "alpha", 0, 255).setDuration(200).start()
        // 手勢服務被系統關掉時，打開工作台就順便放回來
        if (Hub.enabled) runCatching { startForegroundService(Intent(this, TriggerService::class.java)) }
        runCatching {
            val f = android.content.IntentFilter(Intent.ACTION_USER_PRESENT)
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(unlockReceiver, f, Context.RECEIVER_NOT_EXPORTED)
            else registerReceiver(unlockReceiver, f)
            unlockRegistered = true
        }
        root.post { hideStatusBar(); relayout(false); whenReady(0) { enter(intent) } }
        if (Build.VERSION.SDK_INT >= 30) root.postDelayed({ if (!leaving) { opened = true; runCatching { setTranslucent(false) } } }, 600)
    }

    /** 執行時隱藏狀態列（往內滑可暫時顯示），並讓直／橫向都從螢幕最上緣 0px 開始使用。 */
    private fun hideStatusBar() {
        if (!::root.isInitialized || !root.isAttachedToWindow || leaving || isFinishing || isDestroyed) return
        runCatching {
            window.attributes = window.attributes.apply {
                fitInsetsTypes = 0
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
            window.insetsController?.apply {
                hide(WindowInsets.Type.statusBars())
                systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }.onFailure { Log.w("Workbench", "hideStatusBar: $it") }
    }

    /**
     * 解鎖或回到前景時，部分平板 ROM 的合成器會停在解鎖前畫面（點一下才更新）。
     * 主動重新套用全螢幕、重繪所有 TextureView、同步 Glass / MenuOverlay 並把焦點還給目前視窗。
     */
    private fun wakeDisplay() {
        if (!::root.isInitialized || leaving || isFinishing || isDestroyed || !root.isAttachedToWindow) return
        hideStatusBar()
        if (opened && Build.VERSION.SDK_INT >= 30) runCatching { setTranslucent(false) }
        root.requestLayout()
        root.invalidate()
        panes.forEach { p ->
            if (!p.closed) {
                p.view.invalidate()
                p.tex.invalidate()
                // 輕微觸發 HWUI 重新提交影格給 SurfaceFlinger
                p.tex.alpha = 0.99f
                p.tex.postOnAnimation {
                    if (!p.closed && !leaving) {
                        p.tex.alpha = 1f
                        p.tex.invalidate()
                    }
                }
            }
        }
        plan?.let { syncGlasses(it) }
        // 若剛剛畫面卡在系統層，強制通知焦點視窗重繪
        if (picker == null && peek == null) {
            focusedDisplay = -1
            focusMain()
        }
        Log.i("Workbench", "wakeDisplay panes=${panes.size} root=${root.width}x${root.height}")
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !leaving) {
            wakeDisplay()
            Hub.ui.removeCallbacks(wakeTask)
            Hub.ui.postDelayed(wakeTask, 200)
        }
    }

    /** 省電：同時有好幾個 App 在畫，螢幕跑 120、144Hz 會很吃電又發熱，所以工作台開著時先降到 60Hz。 */
    private fun calm() {
        window.attributes = window.attributes.apply { preferredRefreshRate = if (Hub.saver) 60f else 0f }
        Log.i("Workbench", "refresh ${window.attributes.preferredRefreshRate}")
    }

    private val fast get() = Hub.fastScreen()

    @Deprecated("Android 12 以下用")
    override fun onBackPressed() = back()

    private fun back() {
        if (peek != null) { endPeek(); return }
        if (picker != null) { closePicker(); return }
        activePane()?.let { p -> Hub.io.execute { runCatching { Hub.remote?.key(p.display, KeyEvent.KEYCODE_BACK) } } }
        // 返回鍵可能把 App 關掉了，快點把空的視窗收起來
        root.postDelayed({ check() }, 500); root.postDelayed({ check() }, 1000)
    }

    private fun slotOf(p: Pane): Int =
        if (Hub.layout.equal) p.slot.takeIf { it in 0 until Hub.layout.maxPanes } ?: panes.indexOf(p)
        else panes.indexOf(p)

    private fun paneAt(slotIdx: Int): Pane? =
        if (Hub.layout.equal) panes.firstOrNull { it.slot == slotIdx }
        else panes.getOrNull(slotIdx)

    private fun firstEmptySlot(max: Int = Hub.layout.maxPanes): Int? =
        (0 until max).firstOrNull { s -> panes.none { it.slot == s } }

    private fun normalizeSlots() {
        val max = Hub.layout.maxPanes
        val used = mutableSetOf<Int>()
        panes.forEach { p ->
            if (p.slot in 0 until max && used.add(p.slot)) return@forEach
            p.slot = -1
        }
        panes.forEach { p ->
            if (p.slot < 0) {
                val free = (0 until max).firstOrNull { it !in used } ?: (max - 1)
                p.slot = free
                used += free
            }
        }
        panes.sortBy { it.slot }
    }

    private fun activePane(): Pane? =
        if (Hub.layout.equal) focused?.takeIf { it in panes && !it.closed } ?: panes.minByOrNull { slotOf(it) }
        else panes.firstOrNull()

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); if (Hub.remote != null) enter(i) }

    /** 從桌面捷徑直接打開時，App 才剛啟動，要等 Shizuku 接上。 */
    private fun whenReady(n: Int, f: () -> Unit) {
        when {
            isFinishing || isDestroyed -> {}
            Hub.remote != null -> f()
            n > 40 -> { Hub.toast("Shizuku 沒有回應，請再試一次"); finish() }
            else -> { Hub.bind(); Hub.ui.postDelayed({ whenReady(n + 1, f) }, 200) }
        }
    }

    override fun onStart() {
        super.onStart()
        if (leaving || isFinishing || !suspended) return
        suspended = false
        val list = panes.toList().filter { !it.closed && it.display > 0 }
        if (list.isNotEmpty()) {
            Hub.io.execute {
                val r = Hub.remote ?: return@execute
                list.forEach { p ->
                    val sf = p.surface?.takeIf { it.isValid }
                        ?: p.tex.surfaceTexture?.takeIf { p.tex.isAvailable }?.let { Surface(it).also { s -> p.surface = s } }
                    if (sf != null) {
                        runCatching { r.attach(p.display, sf) }
                            .onFailure { Log.w("Workbench", "attach ${p.key()}: $it") }
                    }
                }
            }
            Log.i("Workbench", "onStart reattached=${list.size}")
        }
    }

    override fun onResume() {
        super.onResume()
        if (leaving || isFinishing) return
        hideStatusBar()
        Hub.showing = true; Stall.watch(true)
        Hub.onCopied = { m -> showChip(m) }
        Hub.ui.removeCallbacks(poll); Hub.ui.postDelayed(poll, 2000)
        Hub.ui.removeCallbacks(wakeTask)
        Hub.ui.postDelayed(wakeTask, 120)
        focusedDisplay = -1
        focusMain()
    }

    override fun onPause() {
        super.onPause(); Hub.showing = false; Stall.watch(false); Hub.ui.removeCallbacks(poll)
        Hub.ui.removeCallbacks(wakeTask)
        Hub.onCopied = null; chip?.remove()
    }

    override fun onStop() {
        super.onStop()
        if (leaving || isFinishing || isChangingConfigurations) return
        val list = panes.toList().filter { !it.closed && it.display > 0 }
        if (list.isNotEmpty()) {
            suspended = true
            Hub.io.execute {
                val r = Hub.remote ?: return@execute
                // 離開 FiveApp 到背景／待機時停掉虛擬螢幕畫面，避免裡面的遊戲或影片持續讓螢幕無法待機
                list.forEach { p -> runCatching { r.park(p.display) } }
            }
            Log.i("Workbench", "onStop parked=${list.size}")
        }
    }

    override fun onDestroy() {
        Hub.showing = false
        Hub.ui.removeCallbacks(poll)
        Hub.ui.removeCallbacks(wakeTask)
        if (unlockRegistered) {
            runCatching { unregisterReceiver(unlockReceiver) }
            unlockRegistered = false
        }
        clearGlasses()
        panes.forEach { it.closed = true }
        val ids = panes.map { it.display }.filter { it > 0 } + parked
        parked.clear()
        if (ids.isNotEmpty()) Hub.io.execute {
            // 不是用手勢退出（例如從最近使用滑掉）：放回背景並強制釋放所有虛擬螢幕，畫面停在桌面
            letGo(ids)
            runCatching { Hub.remote?.releaseAll() }
            runCatching { Hub.remote?.exec("am start -a android.intent.action.MAIN -c android.intent.category.HOME --display 0") }
        }
        super.onDestroy()
    }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        if (picker?.tag == "menu") closePicker() // 轉螢幕後選單位置就不對了
        chip?.remove()
        root.post { hideStatusBar(); relayout(false) }
    }

    // ── 進出 ─────────────────────────────

    private fun enter(i: Intent) {
        val task = i.getIntExtra("task", -1)
        val pkg = i.getStringExtra("pkg")
        val user = i.getIntExtra("user", 0)
        val group = i.getStringExtra("group")
        i.removeExtra("task"); i.removeExtra("pkg"); i.removeExtra("user"); i.removeExtra("group")
        if (group != null) {
            val g = Groups.find(group)
            if (g != null) { load(g); return }
            Hub.toast("找不到這個工作組")
        }
        val first = panes.isEmpty()
        val entryKey = pkg?.let { AppRef.id(it, user) }
        if (pkg != null) {
            val old = panes.indexOfFirst { it.pkg == pkg && it.user == user }
            if (old > 0) { makeMain(old) } else if (old < 0) add(pkg, task, false, true, user)
        }
        if (!first) return
        Hub.io.execute {
            // 小窗：先放上次那一組；第一次用就放最近開過的
            val saved = Hub.group
            val list = if (saved.isNotEmpty()) saved else Hub.tasks()
                .filter { it.display == 0 && it.type == "standard" && it.pkg != packageName && it.pkg != "com.android.settings" }
                .map { AppRef.format(it.pkg, it.user) }.distinct().filter { it != entryKey }.take(3)
            val open = list.map { AppRef.parse(it) }
                .filter { k ->
                    AppRef.id(k.pkg, k.user) != entryKey &&
                        (k.user != 0 || packageManager.getLaunchIntentForPackage(k.pkg) != null)
                }
                .take((Hub.layout.maxPanes - if (pkg != null) 1 else 0).coerceAtLeast(0))
            Hub.ui.post {
                if (isFinishing) return@post
                // 全部放好再一起排，不要每加一個就重排一次
                switching = true
                open.forEach { k -> add(k.pkg, -1, k.pinned, false, k.user) }
                switching = false
                if (open.isNotEmpty()) relayout(true)
                if (panes.isEmpty()) showPicker()
            }
        }
    }

    private fun saveGroup() {
        if (panes.isNotEmpty()) Hub.group = panes.drop(1).map { it.saveKey() }
    }

    /** 結束工作台，主視窗（或均分模式下目前焦點視窗）的 App 回到全螢幕。 */
    private fun exit(full: Int = -1) {
        if (leaving) return
        val keep = if (full >= 0) paneAt(full) ?: panes.getOrNull(full) else activePane() ?: panes.firstOrNull()
        endPeek(false); chip?.remove()
        panes.forEach { it.play.visibility = View.GONE }
        grip.visibility = View.GONE
        activeDot.visibility = View.GONE
        leaving = true
        saveGroup()
        clearGlasses()
        val v = keep?.view
        val keepBox = keep?.let { plan?.paneBox(slotOf(it)) } ?: plan?.main
        plus.animate().alpha(0f).duration = 150
        cornerMark.animate().alpha(0f).duration = 150
        // 看不到的小窗就不要再畫了，把力氣留給退出
        panes.filter { it !== keep }.forEach { p -> p.view.animate().alpha(0f).setDuration(150).withEndAction { p.view.visibility = View.GONE }.start() }
        if (v != null && keepBox != null) {
            val s = root.width.toFloat() / keepBox.w.coerceAtLeast(1)
            v.bringToFront()
            v.animate().x(0f).y(0f).scaleX(s).scaleY(root.height.toFloat() / keepBox.h.coerceAtLeast(1))
                .setDuration(220).setInterpolator(ease).start()
        }
        val all = panes.toList()
        Log.i("Workbench", "exit")
        if (Build.VERSION.SDK_INT >= 30) setTranslucent(true)
        Hub.ui.postDelayed({
            // App 搬回平板時會閃過別的畫面，先用同一張畫面蓋住，搬好再淡出
            Hub.io.execute {
                val bmp = if (keep != null) snap() else null
                var cover: View? = null
                val ready = java.util.concurrent.CountDownLatch(1)
                Hub.ui.post { cover = cover(bmp); rest(cover); ready.countDown() }
                ready.await(1, java.util.concurrent.TimeUnit.SECONDS)
                val r = Hub.remote
                val task = keep?.let { k -> Hub.tasks().firstOrNull { it.display == k.display }?.id }
                all.forEach { it.closed = true }
                letGo(all.filter { it !== keep }.map { it.display }.filter { it > 0 } + parked)
                parked.clear()
                if (task != null) {
                    runCatching { r?.exec("am display move-stack $task 0"); r?.front(task) }
                    waitFor { t -> t.firstOrNull { it.display == 0 }?.id == task }
                }
                if (keep != null && keep.display > 0) runCatching { r?.release(keep.display) }
                Hub.ui.post {
                    panes.clear()
                    finish()
                    @Suppress("DEPRECATION") overridePendingTransition(0, 0)
                    cover?.let { c ->
                        c.animate().alpha(0f).setStartDelay(250).setDuration(180)
                            .withEndAction { runCatching { overlayWm.removeViewImmediate(c) } }.start()
                    }
                }
            }
        }, 220)
    }

    /**
     * 蓋好之後就讓下面的工作台停止重畫。影片還在播的話，它會一直重畫看不到的東西，
     * 平板很忙時主執行緒要排隊等繪圖執行緒，等太久就變成「沒有回應」。
     */
    private fun rest(cover: View?) {
        val stop = { panes.forEach { it.view.visibility = View.GONE } }
        // 等蓋住的那張真的畫出來再停，不然會閃一下
        if (cover == null) stop() else cover.postOnAnimation { cover.postOnAnimation { stop() } }
    }

    private val overlayWm get() = Hub.app.getSystemService(WindowManager::class.java)

    /**
     * 拍下現在的畫面。平板很忙時可能要等好幾秒，所以在背景等，而且最多等 0.7 秒；
     * 以前在主執行緒上等，就是「沒有回應」的來源之一。拍不到就不蓋，頂多閃一下。
     */
    private fun snap(): Bitmap? = runCatching {
        val b = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        val done = java.util.concurrent.CountDownLatch(1)
        var ok = false
        PixelCopy.request(window, b, { ok = it == PixelCopy.SUCCESS; done.countDown() }, Hub.back)
        if (done.await(700, java.util.concurrent.TimeUnit.MILLISECONDS) && ok) b else null
    }.onFailure { Log.w("Workbench", "snap: $it") }.getOrNull()

    private fun cover(bmp: Bitmap?): View? {
        if (bmp == null) return null
        val v = ImageView(Hub.app).apply { setImageBitmap(bmp); scaleType = ImageView.ScaleType.FIT_XY }
        val lp = WindowManager.LayoutParams(
            -1, -1, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply { fitInsetsTypes = 0
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }
        return if (runCatching { overlayWm.addView(v, lp) }.isSuccess) v else null
    }

    /** 放掉螢幕，並等裡面的 App 真的都回到平板（系統是慢慢搬的）。背景執行緒用。 */
    private fun letGo(ids: List<Int>) {
        if (ids.isEmpty()) return
        ids.forEach { runCatching { Hub.remote?.release(it) } }
        waitFor { t -> t.none { it.display in ids } }
    }

    private fun waitFor(ok: (List<TaskInfo>) -> Boolean) {
        for (i in 0 until 20) {
            val t = Hub.tasks()
            if (t.isNotEmpty() && ok(t)) return
            Thread.sleep(50)
        }
    }

    // ── 視窗 ─────────────────────────────

    private fun add(
        pkg: String,
        task: Int,
        pinned: Boolean,
        asMain: Boolean,
        user: Int = 0,
        component: String? = null,
        userTag: String? = null,
        preferredSlot: Int = -1
    ) {
        val pl = plan ?: return
        val maxTotal = Hub.layout.maxPanes
        var insertAt = -1
        var assignSlot = -1
        if (Hub.layout.equal) {
            if (panes.size >= maxTotal) {
                // 滿了：均分模式替換有綠點的那一格（原位取代，不移動其他視窗）
                val out = activePane() ?: panes.lastOrNull() ?: return
                assignSlot = slotOf(out)
                insertAt = panes.indexOf(out)
                val wasSwitching = switching
                switching = true
                close(out)
                switching = wasSwitching
            } else {
                assignSlot = if (preferredSlot in 0 until maxTotal && paneAt(preferredSlot) == null) {
                    preferredSlot
                } else {
                    firstEmptySlot(maxTotal) ?: panes.size
                }
            }
        } else if (panes.size >= maxTotal) {
            // 小窗模式換掉最後一個沒固定的小窗
            val out = panes.drop(1).lastOrNull { !it.pinned }
            out ?: return Hub.toast("小窗都固定住了，請先移除一個").let {}
            close(out)
        }
        val tag = userTag ?: AppRef.userTag(user)
        val p = Pane(pkg, task, pinned, user, component, tag).apply {
            if (Hub.layout.equal) slot = assignSlot
        }
        Hub.load.execute {
            val d = runCatching { packageManager.getApplicationIcon(pkg) }.getOrNull()
            Hub.ui.post { p.icon.setImageDrawable(d) }
        }
        p.pin.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFFBBF24.toInt()) }
        p.view.apply {
            setBackgroundColor(0xFF1C252C.toInt())
            addView(p.icon, FrameLayout.LayoutParams(Hub.dp(96), Hub.dp(96), Gravity.CENTER))
            addView(p.tex, FrameLayout.LayoutParams(-1, -1))
            addView(p.pin, FrameLayout.LayoutParams(Hub.dp(36), Hub.dp(36), Gravity.TOP or Gravity.END).apply {
                topMargin = Hub.dp(20); marginEnd = Hub.dp(20)
            })
            pivotX = 0f; pivotY = 0f
            clipToOutline = true
            contentDescription = label(pkg)
        }
        p.tex.isOpaque = false
        p.tex.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) = start(p, st, w, h)
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                val dpi = resources.displayMetrics.densityDpi
                Hub.io.execute { if (p.display > 0) runCatching { Hub.remote?.resize(p.display, w, h, dpi) } }
            }
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture) = true
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) { p.rendered = true }
        }
        if (!Hub.layout.equal) p.view.setOnTouchListener(SmallTouch(p))
        val toggleMedia = {
            media = media + (p.pkg to (media[p.pkg] != true)); marks()
            Hub.io.execute { runCatching { Hub.remote?.toggleMedia(p.pkg) }; Thread.sleep(500); readMedia() }
        }
        p.play.apply {
            textSize = 15f; gravity = Gravity.CENTER; setTextColor(Color.WHITE); includeFontPadding = false; visibility = View.GONE
            background = android.graphics.drawable.InsetDrawable(
                GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xCC11171C.toInt()) }, Hub.dp(6))
            setOnClickListener { toggleMedia() }
        }
        root.addView(p.view, FrameLayout.LayoutParams(pl.main.w, pl.main.h))
        root.addView(p.play, FrameLayout.LayoutParams(Hub.dp(48), Hub.dp(48)))
        when {
            asMain -> panes.add(0, p)
            insertAt in 0..panes.size -> panes.add(insertAt, p)
            else -> panes.add(p)
        }
        if (Hub.layout.equal) panes.sortBy { slotOf(it) }
        if (asMain || insertAt >= 0 || preferredSlot >= 0 || focused == null) focused = p
        val idx = slotOf(p)
        if (Hub.layout.equal) {
            val s = pl.paneBox(idx) ?: pl.main
            p.view.x = s.l.toFloat(); p.view.y = s.t.toFloat()
            p.view.scaleX = 0.92f; p.view.scaleY = 0.92f; p.view.alpha = 0f
        } else if (asMain) {
            // 目前的 App：從全螢幕縮進主視窗
            p.view.x = 0f; p.view.y = 0f
            p.view.scaleX = root.width.toFloat() / pl.main.w; p.view.scaleY = root.height.toFloat() / pl.main.h
        } else {
            val s = pl.slots[(panes.size - 2).coerceIn(0, pl.slots.size - 1)]
            p.view.x = s.l - s.w.toFloat(); p.view.y = s.t.toFloat()
            p.view.scaleX = pl.scale; p.view.scaleY = pl.scale; p.view.alpha = 0f
        }
        if (!switching) relayout(true)
    }

    private fun start(p: Pane, st: SurfaceTexture, w: Int, h: Int) {
        val dpi = resources.displayMetrics.densityDpi
        val sf = Surface(st); p.surface = sf
        // 若虛擬螢幕早已存在（例如從背景返回時重建了 TextureView），直接重接畫面避免重複建立虛擬螢幕
        if (p.display > 0) {
            Hub.io.execute {
                if (!p.closed && !leaving) runCatching { Hub.remote?.attach(p.display, sf) }
            }
            return
        }
        p.rendered = false
        p.retried = false
        // 單獨補開一格時立即啟動；整批開啟群組時才依序錯開避免卡在啟動圖示
        val wait = launchingCount * 550L
        launchingCount++
        Hub.ui.postDelayed({
            if (!p.closed && !leaving) launch(p, sf, w, h, dpi)
            else finishLaunchStep()
        }, wait)
    }

    private fun finishLaunchStep() {
        launchingCount = (launchingCount - 1).coerceAtLeast(0)
        if (launchingCount == 0 && !leaving && picker == null) {
            focusedDisplay = -1
            focusMain()
        }
    }

    /** 背景執行緒呼叫：重新掃描其他使用者並快取分身標籤與啟動元件 */
    private fun refreshCloneCache(): List<UserAppEntry> {
        val rawClones = runCatching { UserParser.readUserApps(Hub.remote?.userApps().orEmpty()) }
            .getOrDefault(emptyList())
            .filter { it.user != 0 && it.pkg != packageName }
        val userTags = AppRef.buildUserTags(rawClones.map { UserAccount(it.user, it.userName) })
        if (userTags.isNotEmpty()) Hub.userTags = userTags
        val comps = LinkedHashMap<String, String>()
        rawClones.forEach { e -> comps[AppRef.id(e.pkg, e.user)] = e.component }
        Hub.userComponents = comps
        return rawClones
    }

    private fun launchAppCommand(
        r: IRemote,
        pkg: String,
        user: Int,
        displayId: Int,
        component: String?,
        withCategory: Boolean = false
    ): String {
        if (displayId <= 0) return "Error: invalid displayId=$displayId"
        val cachedComp = component ?: Hub.userComponents[AppRef.id(pkg, user)]
        val c = cachedComp
            ?: if (user == 0) packageManager.getLaunchIntentForPackage(pkg)?.component?.flattenToString()
            else {
                val res = r.exec("cmd package resolve-activity --brief --user $user -a android.intent.action.MAIN -c android.intent.category.LAUNCHER $pkg")
                UserParser.parseActivities(res).firstOrNull()?.second
            }
        if (c.isNullOrBlank()) return "Error: no launch intent for $pkg@$user"

        // 先試多路徑啟動（會自動偵測並記住能繞過 com.zui.resolver 的方法）
        if (!withCategory) {
            val laRes = runCatching { r.startMain(pkg, c, user, displayId) }.getOrElse { "ERR:$it" }
            Hub.logGroup("startMain[$pkg@$user d=$displayId]: $laRes")
            if (laRes.startsWith("OK:") || laRes.startsWith("RESOLVER:")) return laRes
        }

        // 退回 am start
        val actionPart = if (withCategory) "-a android.intent.action.MAIN -c android.intent.category.LAUNCHER " else ""
        val cmd = "am start --user $user --display $displayId $actionPart-f 0x10200000 -n '$c'"
        val out = r.exec(cmd)
        Hub.logGroup("cmd[$pkg@$user d=$displayId]: $cmd => ${out.replace('\n', ' ').take(160)}")
        return out
    }

    private fun waitTaskOnDisplay(displayId: Int, timeoutMs: Long, preferPkg: String? = null): TaskInfo? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        var fallback: TaskInfo? = null
        while (SystemClock.uptimeMillis() < deadline) {
            val onDisp = Hub.tasks().filter { it.display == displayId }
            val exact = if (preferPkg != null) onDisp.firstOrNull { it.pkg == preferPkg } else onDisp.firstOrNull()
            if (exact != null) return exact
            if (fallback == null && onDisp.isNotEmpty()) fallback = onDisp.first()
            Thread.sleep(150)
        }
        return fallback
    }

    private fun launch(p: Pane, sf: Surface, w0: Int, h0: Int, dpi: Int) {
        // 等的時候大小可能變了，取最新的有效尺寸
        val w = maxOf(p.tex.width, w0).coerceAtLeast(1)
        val h = maxOf(p.tex.height, h0).coerceAtLeast(1)
        Hub.io.execute {
            if (p.closed || leaving) { Hub.ui.post { finishLaunchStep() }; return@execute }
            try {
                val r = Hub.remote ?: throw IllegalStateException("Shizuku 斷線")
                var curSurface = sf
                var createdId = -1
                var lastErr: Throwable? = null
                for (attempt in 1..3) {
                    if (p.closed || leaving) { Hub.ui.post { finishLaunchStep() }; return@execute }
                    if (!curSurface.isValid) {
                        val freshSt = p.tex.surfaceTexture
                        if (freshSt != null && p.tex.isAvailable) {
                            curSurface = Surface(freshSt)
                            p.surface = curSurface
                        }
                    }
                    val cw = maxOf(p.tex.width, w).coerceAtLeast(1)
                    val ch = maxOf(p.tex.height, h).coerceAtLeast(1)
                    val res = runCatching { r.create(curSurface, cw, ch, dpi) }
                    val id = res.getOrDefault(-1)
                    if (id > 0) {
                        createdId = id
                        break
                    }
                    lastErr = res.exceptionOrNull()
                    Hub.logGroup("createRetry[${p.key()} #$attempt]: id=$id rv=${Hub.remoteVer} valid=${curSurface.isValid} ${cw}x$ch err=${lastErr?.message}")
                    Log.w("Workbench", "create retry #$attempt for ${p.key()}: id=$id err=$lastErr")
                    Thread.sleep(320L * attempt)
                }
                if (createdId <= 0) {
                    throw IllegalStateException(
                        lastErr?.message ?: "虛擬螢幕編號異常：$createdId（rv=${Hub.remoteVer}）"
                    )
                }
                p.display = createdId
                p.born = SystemClock.uptimeMillis()
                val isSecure = AppRef.isSecureFolder(p.user) || p.userTag?.startsWith("安全") == true
                if (isSecure && runCatching { r.isUserLocked(p.user) }.getOrDefault(false)) {
                    Hub.logGroup("locked[${p.key()}]: secure folder locked")
                    throw IllegalStateException("安全資料夾尚未解鎖（虛擬視窗無法顯示解鎖畫面），請先在主畫面解鎖後再開啟")
                }
                // 從群組啟動且分身尚未有 component 快取時，先同步補掃一次
                if (p.user != 0 && p.component == null && Hub.userComponents[p.key()] == null) {
                    refreshCloneCache()
                }
                val comp = p.component ?: Hub.userComponents[p.key()]
                if (comp != null) p.component = comp
                val existing = if (p.task > 0 && p.task !in claimedTasks) p.task else
                    Hub.tasks().firstOrNull {
                        it.id !in claimedTasks && it.pkg == p.pkg && it.user == p.user && it.type == "standard" &&
                            (it.display == 0 || it.display in parked)
                    }?.id ?: -1
                if (existing > 0) claimedTasks += existing
                var out = if (existing > 0) {
                    val mv = r.exec("am display move-stack $existing ${p.display}")
                    Hub.logGroup("move[${p.key()} t=$existing -> d=${p.display}]: ${mv.replace('\n', ' ').take(120)}")
                    mv
                } else launchAppCommand(r, p.pkg, p.user, p.display, p.component, false)
                if (out.contains("Error") || out.contains("Exception")) {
                    Log.w("Workbench", "${p.key()}: $out")
                    if (existing <= 0) {
                        out = launchAppCommand(r, p.pkg, p.user, p.display, p.component, true)
                        if (out.contains("Error") || out.contains("Exception")) Log.w("Workbench", "${p.key()} fallback: $out")
                    }
                }

                // 確認工作真的落到這個虛擬螢幕；move-stack 失敗時自動退回 am start
                val isColdOwner = p.user == 0 && existing <= 0
                var landed = waitTaskOnDisplay(p.display, if (existing > 0) 900L else if (isColdOwner) 2200L else 1500L, p.pkg)
                if (landed == null && existing > 0 && !p.closed && !leaving) {
                    claimedTasks -= existing
                    Log.w("Workbench", "${p.key()}: move-stack miss, fallback am start")
                    out = launchAppCommand(r, p.pkg, p.user, p.display, p.component, false)
                    if (out.contains("Error") || out.contains("Exception")) {
                        out = launchAppCommand(r, p.pkg, p.user, p.display, p.component, true)
                    }
                    if (out.contains("Error") || out.contains("Exception")) Log.w("Workbench", "${p.key()} retry: $out")
                    landed = waitTaskOnDisplay(p.display, 1800L, p.pkg)
                }
                if (landed != null) {
                    claimedTasks += landed.id
                    Hub.logGroup("landed[${p.key()}]: d=${landed.display} t=${landed.id} pkg=${landed.pkg} user=${landed.user}")
                    if (isSecure && AppRef.isLockScreenPkg(p.pkg, landed.pkg)) {
                        Hub.logGroup("lockScreen[${p.key()}]: landed=${landed.pkg}")
                        Hub.toast("安全資料夾尚未解鎖（虛擬視窗無法顯示解鎖畫面），請先在主畫面解鎖後再開啟")
                    }
                } else {
                    Hub.logGroup("landed[${p.key()}]: NONE d=${p.display}")
                }
                // 僅在沒有其他視窗已佔用 (pkg, landed.user) 且不是把分身誤覆蓋回 0 時才同步 userId
                if (landed != null && landed.pkg == p.pkg && landed.user != p.user) {
                    val alreadyUsed = panes.any { it !== p && it.pkg == p.pkg && it.user == landed.user }
                    val downgradeCloneToOwner = p.user != 0 && landed.user == 0
                    if (!alreadyUsed && !downgradeCloneToOwner) {
                        Log.i("Workbench", "sync user ${p.pkg}: ${p.user} -> ${landed.user}")
                        p.user = landed.user
                        p.userTag = Hub.userTagOf(landed.user)
                    } else {
                        Log.w("Workbench", "skip sync user ${p.key()} -> ${landed.user} (used=$alreadyUsed)")
                    }
                }
                if (landed != null && !p.closed && !leaving) {
                    // 啟動期間短暫把焦點給這個視窗，讓 App 完成初始化離開啟動圖示
                    runCatching { r.front(landed.id); r.focusDisplay(p.display) }
                    Thread.sleep(if (isColdOwner) 500 else 350)
                }
                // 5.5 秒後檢查是否還卡在啟動圖示（避免打斷冷啟動中的 Unity 遊戲）
                Hub.ui.postDelayed({ verifyLaunched(p, dpi) }, 5500)
                Hub.ui.post { finishLaunchStep() }
            } catch (e: Throwable) {
                Log.e("Workbench", "start ${p.key()}", e)
                Hub.toast("${paneLabel(p)} 打不開：${e.message}")
                Hub.ui.post { finishLaunchStep(); close(p) }
            }
        }
    }

    /** 啟動後檢查是否真的有畫面出來；若還卡在啟動圖示就重送尺寸、拉到前景並短暫聚焦一次。 */
    private fun verifyLaunched(p: Pane, dpi: Int) {
        if (p.closed || leaving || p.display <= 0 || p.retried || p.rendered) return
        p.retried = true
        val w = p.tex.width.coerceAtLeast(1)
        val h = p.tex.height.coerceAtLeast(1)
        Hub.io.execute {
            if (p.closed || leaving || p.display <= 0 || p.rendered) return@execute
            val r = Hub.remote ?: return@execute
            val t = Hub.tasks().firstOrNull { it.display == p.display }
            Log.w("Workbench", "watchdog ${p.key()} task=${t?.id} rendered=${p.rendered}")
            if (t == null) {
                val stray = Hub.tasks().firstOrNull {
                    it.pkg == p.pkg && it.user == p.user && it.type == "standard" && it.display == 0
                }
                if (stray != null) {
                    r.exec("am display move-stack ${stray.id} ${p.display}")
                    waitTaskOnDisplay(p.display, 1000L, p.pkg)?.let { nt ->
                        runCatching { r.front(nt.id); r.focusDisplay(p.display) }
                    }
                } else {
                    launchAppCommand(r, p.pkg, p.user, p.display, p.component)
                    waitTaskOnDisplay(p.display, 1500L, p.pkg)?.let { nt ->
                        runCatching { r.front(nt.id); r.focusDisplay(p.display) }
                    }
                }
            } else {
                runCatching { r.resize(p.display, w, h, dpi) }
                runCatching { r.front(t.id); r.focusDisplay(p.display) }
            }
            Hub.ui.postDelayed({
                if (!leaving && picker == null && launchingCount == 0) {
                    focusedDisplay = -1
                    focusMain()
                }
            }, 600)
        }
    }

    /** 從工作台拿掉，App 留在背景。 */
    private fun close(p: Pane) {
        if (p.closed) return
        if (peek === p) endPeek(false)
        p.closed = true
        p.glass?.remove(); p.glass = null
        p.touchStream.reset()
        root.removeView(p.play)
        val wasMain = panes.firstOrNull() === p
        val wasFocused = focused === p
        panes.remove(p)
        if (wasFocused) { focused = panes.minByOrNull { slotOf(it) }; focusedDisplay = focused?.display ?: -1 }
        p.view.setOnTouchListener(null)
        p.view.isClickable = false
        p.view.isFocusable = false
        p.view.animate().cancel()
        val a = p.view.animate().alpha(0f).setDuration(180)
        when {
            Hub.layout.equal -> a.scaleX(0.9f).scaleY(0.9f)
            plan?.side == true -> a.translationXBy(-Hub.dp(120).toFloat())
            else -> a.translationYBy(-Hub.dp(120).toFloat())
        }
        a.withEndAction { root.removeView(p.view) }.start()
        val id = p.display
        if (id > 0) { parked += id; Hub.io.execute { runCatching { Hub.remote?.park(id) }; runCatching { p.surface?.release() } } }
        if (switching) return
        if (panes.isEmpty()) { if (!leaving) finish(); return }
        relayout(true)
        if (wasMain || wasFocused) focusMain()
    }

    private var switching = false

    /** 換成指定的工作組：先套用該組記錄的佈局，已經開著的留著用，其他的收起來。 */
    private fun load(g: Group) {
        closePicker()
        val mode = if (g.layout != null) {
            val m = LayoutMode.fromId(g.layout, Hub.side)
            if (Hub.layout != m) {
                Hub.layout = m
                scroll = 0f
                Log.i("Workbench", "group layout ${m.id}")
            }
            m
        } else Hub.layout
        // 保留空格位置（AppRef.EMPTY = "_"），關閉某個視窗後重開群組也不會遞補
        val entries = if (mode.equal) {
            val seen = mutableSetOf<String>()
            g.apps.take(mode.maxPanes).mapIndexedNotNull { slotIdx, raw ->
                if (AppRef.isEmpty(raw)) return@mapIndexedNotNull null
                val k = AppRef.parse(raw)
                if (k.user == 0 && packageManager.getLaunchIntentForPackage(k.pkg) == null) return@mapIndexedNotNull null
                if (!seen.add(AppRef.id(k.pkg, k.user))) return@mapIndexedNotNull null
                slotIdx to k
            }
        } else {
            g.apps.map { it }.filter { !AppRef.isEmpty(it) }.map { AppRef.parse(it) }
                .filter { k -> k.user != 0 || packageManager.getLaunchIntentForPackage(k.pkg) != null }
                .distinctBy { AppRef.id(it.pkg, it.user) }.take(mode.maxPanes)
                .mapIndexed { idx, k -> idx to k }
        }
        val want = entries.map { it.second }
        if (want.isEmpty()) { Hub.toast("這組的 App 都已經移除了"); if (panes.isEmpty()) finish(); return }
        claimedTasks.clear()
        Hub.lastGroupDiag = ""
        Hub.logGroup("group=${g.name} raw=${g.apps} want=${entries.map { (s, k) -> "$s:${AppRef.format(k.pkg, k.user, k.pinned)}" }} mode=${mode.id}")
        switching = true
        // 先套用新佈局的 plan，讓新建立的視窗直接以目標尺寸啟動，避免啟動中反覆 resize 卡住
        if (root.width > 0 && root.height > 0) {
            plan = Plan(area(), mode != LayoutMode.TOP, gapFor(mode), 0, Hub.ratio, (want.size - 1).coerceAtLeast(0), 0f, mode)
        }
        val keys = want.map { AppRef.id(it.pkg, it.user) }
        panes.toList().filter { it.key() !in keys }.forEach { close(it) }
        panes.forEach { p ->
            if (mode.equal) p.view.setOnTouchListener(null) else p.view.setOnTouchListener(SmallTouch(p))
            p.touchStream.reset()
        }
        entries.forEach { (slotIdx, k) ->
            val old = panes.firstOrNull { it.pkg == k.pkg && it.user == k.user }
            if (old != null) {
                old.pinned = k.pinned
                if (mode.equal) old.slot = slotIdx
            } else {
                add(k.pkg, -1, k.pinned, false, k.user, Hub.userComponents[AppRef.id(k.pkg, k.user)], Hub.userTagOf(k.user), if (mode.equal) slotIdx else -1)
            }
        }
        if (mode.equal) normalizeSlots() else panes.sortBy { keys.indexOf(it.key()) }
        focused = panes.minByOrNull { slotOf(it) }
        switching = false
        relayout(true); focusMain(); saveGroup()
        val nonEmptyCount = g.apps.count { !AppRef.isEmpty(it) }
        if (want.size < nonEmptyCount) Hub.toast(
            if (nonEmptyCount > mode.maxPanes) "這個佈局最多顯示 ${mode.maxPanes} 個，已打開前 ${mode.maxPanes} 個"
            else "有些 App 已經移除，只打開剩下的"
        )
        Log.i("Workbench", "group ${g.name} [${mode.id}]")
    }

    private fun switchLayout(m: LayoutMode) {
        if (Hub.layout == m) return
        Hub.layout = m
        scroll = 0f
        if (m.equal && panes.size > m.maxPanes) {
            switching = true
            panes.drop(m.maxPanes).toList().forEach { close(it) }
            switching = false
            Hub.toast("這個佈局最多顯示 ${m.maxPanes} 個視窗，已收起多出的視窗")
        }
        panes.forEach { p ->
            if (m.equal) p.view.setOnTouchListener(null) else p.view.setOnTouchListener(SmallTouch(p))
            p.touchStream.reset()
        }
        if (m.equal) normalizeSlots()
        if (focused !in panes) focused = panes.minByOrNull { slotOf(it) }
        relayout(true)
        focusMain()
        Log.i("Workbench", "mode ${m.id}")
    }

    private fun makeMain(i: Int) {
        if (i !in 1 until panes.size) return
        val a = panes[0]; panes[0] = panes[i]; panes[i] = a
        focused = panes[0]
        relayout(true)
        focusMain()
    }

    private fun focusPane(p: Pane?) {
        focused = p
        if (p != null && p.display > 0) {
            focusedDisplay = p.display
            runCatching { Hub.remote?.focusDisplay(p.display) }
        }
        placeActiveDot()
    }

    /** 在目前被選取／焦點視窗（•••「移除這個視窗」的對象）上緣中央顯示綠點。 */
    private fun placeActiveDot() {
        if (!::activeDot.isInitialized) return
        val pl = plan
        val cur = activePane()
        val idx = if (cur != null) slotOf(cur) else -1
        val b = if (pl != null && idx >= 0) pl.paneBox(idx) else null
        if (leaving || peek != null || b == null || panes.size < 2) {
            activeDot.visibility = View.GONE
            return
        }
        val sz = Hub.dp(9)
        activeDot.x = b.l + (b.w - sz) / 2f
        activeDot.y = (b.t + Hub.dp(2)).toFloat()
        activeDot.visibility = View.VISIBLE
        activeDot.bringToFront()
    }

    private fun focusMain() = focusPane(activePane())

    private fun area(): Box {
        // 直／橫向皆直接從螢幕上緣 0 開始（不保留狀態列與挖孔條帶），避免直向上緣留黑
        val i = root.rootWindowInsets?.getInsets(WindowInsets.Type.navigationBars()) ?: Insets.NONE
        return Box(i.left, 0, root.width - i.right, root.height - i.bottom)
    }

    private fun round(k: Float) = object : ViewOutlineProvider() {
        override fun getOutline(v: View, o: Outline) {
            val r = if (Hub.layout.equal) 0f else Hub.dp(6) / k
            o.setRoundRect(0, 0, v.width, v.height, r)
        }
    }

    /** 邊緣 0px 無邊框，只保留中央極細分隔線。 */
    private fun gapFor(mode: LayoutMode) = Hub.dp(if (mode.equal) 2 else 4)

    private fun relayout(anim: Boolean) {
        if (root.width <= 0 || root.height <= 0 || leaving) return
        endPeek(false)
        val mode = Hub.layout
        val pl = Plan(area(), mode != LayoutMode.TOP, gapFor(mode), 0, Hub.ratio, (panes.size - 1).coerceAtLeast(0), scroll, mode)
        plan = pl; scroll = pl.scroll
        if (mode.equal) normalizeSlots()
        if (focused !in panes) focused = panes.minByOrNull { slotOf(it) }

        panes.forEach { p ->
            val i = slotOf(p)
            val s = pl.paneBox(i) ?: pl.main
            val k = if (mode.equal || i == 0) 1f else pl.scale
            val lp = p.view.layoutParams
            if (lp.width != pl.main.w || lp.height != pl.main.h) {
                lp.width = pl.main.w; lp.height = pl.main.h; p.view.layoutParams = lp
            }
            // 圓角跟著縮放補正，大小窗看起來一樣圓
            p.view.outlineProvider = round(k)
            p.view.invalidateOutline()
            p.pin.visibility = if (!mode.equal && p.pinned && i > 0) View.VISIBLE else View.GONE
            p.view.animate().cancel()
            if (anim) p.view.animate().x(s.l.toFloat()).y(s.t.toFloat()).scaleX(k).scaleY(k).alpha(1f)
                .setDuration(300).setInterpolator(ease).start()
            else p.view.apply { x = s.l.toFloat(); y = s.t.toFloat(); scaleX = k; scaleY = k; alpha = 1f }
        }

        if (mode.equal) {
            plus.visibility = View.GONE
            grip.visibility = View.GONE
        } else {
            panes.firstOrNull()?.view?.bringToFront()
            val free = pl.slots.getOrNull((panes.size - 1).coerceAtLeast(0))
            plus.visibility = if (free == null) View.GONE else View.VISIBLE
            if (free != null) {
                plus.alpha = 1f
                plus.isClickable = true
                plus.isEnabled = true
                plus.layoutParams = FrameLayout.LayoutParams(free.w, free.h)
                plus.x = free.l.toFloat(); plus.y = free.t.toFloat()
                plus.bringToFront()
            }
            grip.place(pl)
        }
        marks()
        placeActiveDot()
        picker?.bringToFront()
        syncGlasses(pl)
        val freeInfo = if (mode.equal) "empty=${(0 until mode.maxPanes).filter { paneAt(it) == null }}"
            else "plus=" + (pl.slots.getOrNull((panes.size - 1).coerceAtLeast(0)) ?: "none")
        Log.i("Workbench", "layout[${mode.id}] " + panes.joinToString(";") { p -> "${p.key()}@${slotOf(p)}=${pl.paneBox(slotOf(p))}" } + ";$freeInfo")
    }

    private fun syncGlasses(pl: Plan) {
        if (!root.isAttachedToWindow) return
        val equal = pl.mode.equal
        val showOverlay = picker == null && peek == null && !leaving
        val exitOwnerSlot = if (equal) (panes.maxOfOrNull { slotOf(it) } ?: -1) else 0
        var addedNew = false
        panes.forEach { p ->
            val i = slotOf(p)
            val need = equal || i == 0
            val b = pl.paneBox(i)
            if (!need || b == null) {
                p.glass?.remove(); p.glass = null
                p.touchStream.reset()
                return@forEach
            }
            val g = p.glass ?: Glass(p).also { p.glass = it; addedNew = true }
            g.exitCorner = (i == exitOwnerSlot)
            g.place(b)
            g.show(showOverlay)
        }
        // 角落退出提示弧線只掛在擁有 exitCorner 的 Glass 上
        if (::cornerMark.isInitialized) {
            val markOwner = paneAt(exitOwnerSlot)?.glass
            if (markOwner != null) markOwner.attachCornerMark()
            else (cornerMark.parent as? ViewGroup)?.removeView(cornerMark)
        }

        // 均分模式的空格「＋」也用獨立 Panel 視窗：哪一格被移除了就在哪一格原位顯示「＋」
        while (emptyPlus.size < pl.mode.maxPanes) emptyPlus += PlusOverlay(emptyPlus.size)
        emptyPlus.forEachIndexed { idx, ov ->
            val b = if (equal && paneAt(idx) == null) pl.paneBox(idx) else null
            if (b != null) {
                if (!ov.added) addedNew = true
                ov.place(b)
                ov.show(showOverlay)
            } else {
                ov.remove()
            }
        }

        // 左上角懸浮「•••」選單按鈕，永遠疊在所有 Glass 與「＋」之上，不佔用 App 標題列空間
        val m = menuOverlay ?: MenuOverlay().also { menuOverlay = it }
        m.place(pl.area, addedNew)
        m.show(showOverlay)
    }

    private fun showGlasses(on: Boolean) {
        panes.forEach { it.glass?.show(on) }
        emptyPlus.forEach { it.show(on) }
        menuOverlay?.show(on)
    }

    private fun clearGlasses() {
        panes.forEach { p -> p.glass?.remove(); p.glass = null; p.touchStream.reset() }
        emptyPlus.forEach { it.remove() }
        menuOverlay?.remove(); menuOverlay = null
        if (::cornerMark.isInitialized) (cornerMark.parent as? ViewGroup)?.removeView(cornerMark)
    }

    /** 均分模式空格的「＋」按鈕（獨立 Panel 視窗，與 Glass 同層確保移除視窗後一定可點擊）。 */
    private inner class PlusOverlay(private val slotIdx: Int) {
        private val v = TextView(this@WorkbenchActivity).apply {
            text = "＋"; textSize = 32f; gravity = Gravity.CENTER; setTextColor(0xCCFFFFFF.toInt())
            background = GradientDrawable().apply { setColor(0xFF1A232A.toInt()) }
            contentDescription = "加入 App"
            setOnClickListener {
                Log.i("Workbench", "emptyPlus[$slotIdx] click panes=${panes.size} picker=${picker != null}")
                showPicker(slotIdx)
            }
        }
        private val lp = WindowManager.LayoutParams(
            1, 1, WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START; token = window.decorView.windowToken; fitInsetsTypes = 0
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        var added = false
            private set

        fun place(b: Box) {
            val changed = !added || lp.width != b.w || lp.height != b.h || lp.x != b.l || lp.y != b.t
            lp.width = b.w; lp.height = b.h; lp.x = b.l; lp.y = b.t
            if (added) {
                if (changed) runCatching { windowManager.updateViewLayout(v, lp); v.requestLayout(); v.invalidate() }
                    .onFailure { Log.w("Workbench", "plusOverlay[$slotIdx] update: $it") }
            } else {
                v.visibility = View.VISIBLE
                added = runCatching { windowManager.addView(v, lp) }
                    .onFailure { Log.w("Workbench", "plusOverlay[$slotIdx] add: $it") }.isSuccess
            }
        }
        fun show(on: Boolean) { if (added) v.visibility = if (on) View.VISIBLE else View.GONE }
        fun remove() {
            if (!added) return
            added = false
            v.visibility = View.GONE
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            runCatching { windowManager.updateViewLayout(v, lp) }
            runCatching { windowManager.removeViewImmediate(v) }
                .onFailure { Log.w("Workbench", "plusOverlay[$slotIdx] remove: $it") }
            lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
    }

    /** 左上角懸浮重疊的「•••」選單按鈕（獨立 Panel 視窗，疊在 App 與 Glass 上方）。 */
    private inner class MenuOverlay {
        private val v = TextView(this@WorkbenchActivity).apply {
            text = "•••"; textSize = 16f; gravity = Gravity.CENTER; setTextColor(0xE6FFFFFF.toInt())
            includeFontPadding = false; contentDescription = "選單"
            background = GradientDrawable().apply {
                setColor(0x8811171C.toInt())
                setStroke(Hub.dp(1), 0x33FFFFFF)
                cornerRadius = Hub.dp(14).toFloat()
            }
            setOnClickListener { mainMenu() }
        }
        private val lp = WindowManager.LayoutParams(
            Hub.dp(44), Hub.dp(28), WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START; token = window.decorView.windowToken; fitInsetsTypes = 0
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        private var added = false

        fun place(a: Box, readdOnTop: Boolean) {
            lp.x = a.l + Hub.dp(6)
            lp.y = a.t + Hub.dp(6)
            if (readdOnTop && added) {
                runCatching { windowManager.removeViewImmediate(v) }
                added = false
            }
            if (added) runCatching { windowManager.updateViewLayout(v, lp) }
            else added = runCatching { windowManager.addView(v, lp) }
                .onFailure { Log.w("Workbench", "menuOverlay: $it") }.isSuccess
        }
        fun show(on: Boolean) { v.visibility = if (on) View.VISIBLE else View.GONE }
        fun remove() { if (added) runCatching { windowManager.removeViewImmediate(v) }; added = false }
    }

    /** 主視窗裡的 App 被關掉，或被別的地方叫走時，把空的視窗收掉。 */
    private val poll = object : Runnable {
        override fun run() { check(); if (!leaving) { Hub.io.execute { readMedia() }; Hub.ui.postDelayed(this, 2000) } }
    }

    private fun check() {
        if (leaving) return
        val snap = panes.toList()
        Hub.io.execute {
            if (Hub.remote == null) {
                Hub.ui.post { Hub.toast("Shizuku 斷線了，工作台已結束"); finish() }
                return@execute
            }
            val t = Hub.tasks()
            if (t.isNotEmpty()) parked.filter { d -> t.none { it.display == d } }.forEach { d ->
                parked -= d; runCatching { Hub.remote?.release(d) }
            }
            Hub.ui.post {
                if (leaving || t.isEmpty()) return@post
                val now = SystemClock.uptimeMillis()
                snap.filter { p -> !p.closed && p.display > 0 && now - p.born > 5000 && t.none { it.display == p.display } }
                    .forEach { close(it) }
            }
        }
    }

    // ── 觸控 ─────────────────────────────

    /**
     * 蓋在視窗上的透明玻璃，把觸控（含多重觸控）原封不動轉給裡面的 App。
     * 用不搶焦點且含 FLAG_SPLIT_TOUCH 的子視窗：
     * - 打字時鍵盤不會一碰就收起來；
     * - 田字型／皿字型下，不同手指可以同時操作不同視窗，同一視窗內也支援多指手勢。
     */
    private inner class Glass(val pane: Pane) {
        var exitCorner = false
        private val v = object : FrameLayout(this@WorkbenchActivity) {
            private var hold: MotionEvent? = null
            private var corner = false
            override fun onTouchEvent(e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        corner = exitCorner && e.x > width - Hub.dp(40) && e.y > height - Hub.dp(40)
                        if (corner) {
                            hold?.recycle()
                            hold = MotionEvent.obtain(e)
                            return true
                        }
                        if (Hub.layout.equal && pane.display > 0 && focusedDisplay != pane.display) focusPane(pane)
                        send(e, pane); return true
                    }
                    MotionEvent.ACTION_POINTER_DOWN -> {
                        // 角落按住時又放下第二根手指：當成正常多重觸控放行，不誤觸退出
                        if (corner) {
                            corner = false
                            if (Hub.layout.equal && pane.display > 0 && focusedDisplay != pane.display) focusPane(pane)
                            hold?.let { h -> send(h, pane); h.recycle() }; hold = null
                        }
                        send(e, pane); return true
                    }
                    else -> {
                        if (!corner) { send(e, pane); return true }
                        val h = hold ?: return true
                        when (e.actionMasked) {
                            // 角落往外滑：退出；往內滑：當一般觸控放行
                            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                                val dx = e.x - h.x; val dy = e.y - h.y
                                if (hypot(dx, dy) > Hub.dp(12)) {
                                    hold = null
                                    if (dx + dy > 0) { h.recycle(); performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); exit() }
                                    else { corner = false; send(h, pane); h.recycle(); send(e, pane) }
                                } else if (e.actionMasked == MotionEvent.ACTION_UP) {
                                    corner = false; send(h, pane); h.recycle(); send(e, pane); hold = null
                                }
                            }
                            MotionEvent.ACTION_CANCEL -> { corner = false; h.recycle(); hold = null }
                        }
                        return true
                    }
                }
            }
        }
        private val lp = WindowManager.LayoutParams(
            1, 1, WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_SPLIT_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; token = window.decorView.windowToken; fitInsetsTypes = 0
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }
        private var added = false

        fun attachCornerMark() {
            if (cornerMark.parent === v) return
            (cornerMark.parent as? ViewGroup)?.removeView(cornerMark)
            v.addView(cornerMark, FrameLayout.LayoutParams(Hub.dp(26), Hub.dp(26), Gravity.BOTTOM or Gravity.END))
        }

        fun place(b: Box) {
            val changed = !added || lp.width != b.w || lp.height != b.h || lp.x != b.l || lp.y != b.t
            lp.width = b.w; lp.height = b.h; lp.x = b.l; lp.y = b.t
            if (added) {
                if (changed) runCatching { windowManager.updateViewLayout(v, lp); v.requestLayout(); v.invalidate() }
                    .onFailure { Log.w("Workbench", "glass update: $it") }
            } else {
                v.visibility = View.VISIBLE
                added = runCatching { windowManager.addView(v, lp) }
                    .onFailure { Log.w("Workbench", "glass: $it") }.isSuccess
            }
        }
        fun show(on: Boolean) { v.visibility = if (on) View.VISIBLE else View.GONE }
        fun remove() {
            if (!added) { v.removeAllViews(); return }
            added = false
            v.visibility = View.GONE
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            runCatching { windowManager.updateViewLayout(v, lp) }
            runCatching { windowManager.removeViewImmediate(v) }
                .onFailure { Log.w("Workbench", "glass remove: $it") }
            v.removeAllViews()
        }
    }

    /** ox、oy、k：視窗左上角和縮放，把手指位置換算成 App 裡的位置，並透過 TouchStream 正規化多重觸控 ID */
    private fun send(e: MotionEvent, p: Pane? = panes.firstOrNull(), ox: Float = 0f, oy: Float = 0f, k: Float = 1f) {
        if (p == null || p.display <= 0) return
        val rawIds = IntArray(e.pointerCount) { i -> e.getPointerId(i) }
        val frames = p.touchStream.feed(e.actionMasked, e.actionIndex, e.eventTime, rawIds)
        for (f in frames) {
            val n = f.ids.size
            val pr: Array<MotionEvent.PointerProperties>
            val co: Array<MotionEvent.PointerCoords>
            if (f.useLastCoords && p.lastProps.isNotEmpty() && p.lastCoords.isNotEmpty()) {
                val count = minOf(n, p.lastProps.size, p.lastCoords.size)
                pr = Array(count) { i -> MotionEvent.PointerProperties().apply { copyFrom(p.lastProps[i]); id = f.ids[i] } }
                co = Array(count) { i -> MotionEvent.PointerCoords().apply { copyFrom(p.lastCoords[i]) } }
            } else {
                pr = Array(n) { i ->
                    val src = f.srcIndices[i].coerceIn(0, e.pointerCount - 1)
                    MotionEvent.PointerProperties().also { e.getPointerProperties(src, it); it.id = f.ids[i] }
                }
                co = Array(n) { i ->
                    val src = f.srcIndices[i].coerceIn(0, e.pointerCount - 1)
                    MotionEvent.PointerCoords().also {
                        e.getPointerCoords(src, it)
                        it.x = (e.getX(src) - ox) / k
                        it.y = (e.getY(src) - oy) / k
                    }
                }
            }
            if (pr.isEmpty()) continue
            val m = MotionEvent.obtain(
                f.downTime, f.eventTime, f.action, pr.size, pr, co, e.metaState, e.buttonState,
                1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0
            )
            runCatching { Hub.remote?.touch(p.display, m) }
            m.recycle()
            when (f.action and MotionEvent.ACTION_MASK) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_MOVE -> {
                    p.lastProps = pr; p.lastCoords = co
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    val upIdx = (f.action and MotionEvent.ACTION_POINTER_INDEX_MASK) shr MotionEvent.ACTION_POINTER_INDEX_SHIFT
                    p.lastProps = pr.filterIndexed { i, _ -> i != upIdx }.toTypedArray()
                    p.lastCoords = co.filterIndexed { i, _ -> i != upIdx }.toTypedArray()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    p.lastProps = emptyArray(); p.lastCoords = emptyArray()
                }
            }
        }
    }

    /** 小窗：點一下換到主位、往左（或往上）滑移除、長按拖動或叫出選單。 */
    private inner class SmallTouch(val p: Pane) : View.OnTouchListener {
        /** 順著小窗那一排滑：小窗太大、一排放不下時用來捲動 */
        private var pan = false; private var from = 0f; private var last = 0f; private var lastT = 0L; private var speed = 0f
        private var x0 = 0f; private var y0 = 0f; private var vx = 0f; private var vy = 0f
        private var drag = false; private var moved = false; private var swipe = false; private var down = false
        private val slop = ViewConfiguration.get(this@WorkbenchActivity).scaledTouchSlop
        private val long = Runnable {
            if (!down || moved) return@Runnable
            drag = true
            p.play.visibility = View.GONE
            p.view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            p.view.bringToFront()
            val k = plan!!.scale * 1.08f
            p.view.animate().scaleX(k).scaleY(k).setDuration(120).start()
        }

        private fun track(pl: Plan, dx: Float, dy: Float) {
            if (moved || hypot(dx, dy) <= slop) return
            moved = true; Hub.ui.removeCallbacks(long); p.play.visibility = View.GONE
            swipe = !drag && (if (pl.side) dx < 0 && abs(dx) > abs(dy) else dy < 0 && abs(dy) > abs(dx))
            pan = !drag && !swipe && pl.maxScroll > 0 && (if (pl.side) abs(dy) > abs(dx) else abs(dx) > abs(dy))
            if (pan) panes.forEach { it.play.visibility = View.GONE }
        }

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            val pl = plan ?: return true
            val at = panes.indexOf(p)
            if (at <= 0) return true
            val dx = e.rawX - x0; val dy = e.rawY - y0
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    x0 = e.rawX; y0 = e.rawY; vx = v.x; vy = v.y
                    drag = false; moved = false; swipe = false; down = true
                    pan = false; from = scroll; last = if (pl.side) e.rawY else e.rawX; lastT = e.eventTime; speed = 0f
                    Hub.ui.postDelayed(long, 380)
                }
                MotionEvent.ACTION_MOVE -> {
                    track(pl, dx, dy)
                    if (drag) { v.x = vx + dx; v.y = vy + dy }
                    else if (pan) {
                        val at1 = if (pl.side) e.rawY else e.rawX
                        val dt = (e.eventTime - lastT).coerceAtLeast(1)
                        speed = speed * 0.4f + (last - at1) / dt * 0.6f; last = at1; lastT = e.eventTime
                        slide(from - if (pl.side) dy else dx)
                    }
                    else if (swipe) {
                        val d = if (pl.side) minOf(dx, 0f) else minOf(dy, 0f)
                        if (pl.side) v.x = vx + d else v.y = vy + d
                        v.alpha = 1f - minOf(0.7f, abs(d) / pl.slots[0].w)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    down = false; Hub.ui.removeCallbacks(long)
                    track(pl, dx, dy) // 滑很快時可能沒收到中間的移動，放開時再算一次
                    val up = e.actionMasked == MotionEvent.ACTION_UP
                    when {
                        pan -> {
                            // 放開後順著手指的速度再滑一小段
                            val still = e.eventTime - lastT > 80
                            scroll = (from - (if (pl.side) dy else dx) + if (still) 0f else speed * 180f)
                            relayout(true)
                            Log.i("Workbench", "scroll ${scroll.toInt()}/${plan?.maxScroll}")
                        }
                        up && drag && !moved -> { relayout(true); smallMenu(p) }
                        up && drag -> {
                            if (pl.main.has(e.rawX, e.rawY)) makeMain(at) else {
                                val to = pl.slots.indices.minBy { i ->
                                    val s = pl.slots[i]; hypot(e.rawX - (s.l + s.r) / 2f, e.rawY - (s.t + s.b) / 2f)
                                }.plus(1).coerceAtMost(panes.size - 1)
                                panes.remove(p); panes.add(to, p); relayout(true)
                            }
                        }
                        up && swipe && abs(if (pl.side) dx else dy) > (if (pl.side) pl.slots[0].w else pl.slots[0].h) / 3 -> close(p)
                        up && !moved -> makeMain(at)
                        else -> relayout(true)
                    }
                }
            }
            return true
        }
    }

    // ── 小窗播放鍵 ─────────────────────────────

    private var media = mapOf<String, Boolean>()

    /** 背景執行緒用 */
    private fun readMedia() {
        val s = runCatching { Hub.remote?.media() }.getOrNull() ?: return
        val m = MediaParser.marks(s)
        Hub.ui.post { if (!leaving && m != media) { media = m; marks() } }
    }

    /** 正在播或暫停中的 App，小窗模式下右下角會顯示按鈕。 */
    private fun marks() {
        val pl = plan ?: return
        val equal = pl.mode.equal
        panes.forEachIndexed { i, p ->
            val on = media[p.pkg]
            if (equal || i == 0 || on == null || leaving || peek != null) { p.play.visibility = View.GONE; return@forEachIndexed }
            val s = pl.slots[i - 1]
            p.play.text = if (on) "❚❚" else "▶"
            p.play.contentDescription = (if (on) "暫停 " else "播放 ") + label(p.pkg)
            p.play.x = (s.r - Hub.dp(48)).toFloat(); p.play.y = (s.b - Hub.dp(48)).toFloat()
            p.play.visibility = View.VISIBLE; p.play.bringToFront()
        }
        picker?.bringToFront()
    }

    // ── 放大操作：小窗先放大來用，不跟主視窗換位 ─────────────────────────────

    private var peek: Pane? = null
    private var peekDim: View? = null
    private var peekCap: View? = null

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun startPeek(p: Pane) {
        val pl = plan ?: return
        if (peek != null || picker != null || p.closed || panes.indexOf(p) < 1) return
        peek = p
        showGlasses(false); chip?.remove()
        val dim = FrameLayout(this).apply {
            setBackgroundColor(0x99000000.toInt())
        }
        val a = pl.area
        val k = minOf(a.w * 0.72f / pl.main.w, (a.h - Hub.dp(64)) * 0.86f / pl.main.h)
        val w = pl.main.w * k; val h = pl.main.h * k
        val x = a.l + (a.w - w) / 2; val y = a.t + Hub.dp(48) + (a.h - Hub.dp(48) - h) / 2
        dim.addView(label("${label(p.pkg)}　點外面就縮回去", 15f).apply { gravity = Gravity.CENTER },
            FrameLayout.LayoutParams(-1, Hub.dp(40)).apply { topMargin = (y - Hub.dp(44)).toInt() })
        root.addView(dim, FrameLayout.LayoutParams(-1, -1)); peekDim = dim
        dim.alpha = 0f; dim.animate().alpha(1f).setDuration(160).start()
        marks()
        p.view.bringToFront()
        p.pin.visibility = View.GONE
        p.view.outlineProvider = round(k); p.view.invalidateOutline()
        p.view.animate().cancel()
        p.view.animate().x(x).y(y).scaleX(k).scaleY(k).alpha(1f).setDuration(260).setInterpolator(ease).start()
        // 最上面蓋一層收觸控：碰到視窗就轉給 App，碰到外面就縮回去
        val cap = View(this).apply { contentDescription = "結束放大操作" }
        var inside = false
        cap.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                inside = e.x >= x && e.x < x + w && e.y >= y && e.y < y + h
                Log.i("Workbench", "peekTouch ${p.display} $inside ${((e.x - x) / k).toInt()},${((e.y - y) / k).toInt()}")
            }
            if (inside) send(e, p, x, y, k) else if (e.actionMasked == MotionEvent.ACTION_UP) endPeek()
            true
        }
        root.addView(cap, FrameLayout.LayoutParams(-1, -1)); peekCap = cap
        if (p.display > 0) runCatching { Hub.remote?.focusDisplay(p.display) }
        Log.i("Workbench", "peek ${p.pkg}=${x.toInt()},${y.toInt()},${(x + w).toInt()},${(y + h).toInt()}")
    }

    private fun endPeek(back: Boolean = true) {
        val p = peek ?: return
        peek = null
        peekDim?.let { d -> d.animate().alpha(0f).setDuration(140).withEndAction { root.removeView(d) }.start() }; peekDim = null
        peekCap?.let { root.removeView(it) }; peekCap = null
        if (picker == null) showGlasses(true)
        if (back) { relayout(true); focusMain() }
    }

    // ── 調整大小：主視窗和小窗中間的拖把 ─────────────────────────────

    private inner class Grip : View(this@WorkbenchActivity) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private var hot = false
        private var last = 0L
        private val long get() = Hub.dp(120)
        private val thick get() = Hub.dp(30)

        init { contentDescription = "拖動調整大小" }

        fun place(pl: Plan) {
            visibility = if (panes.size > 1) VISIBLE else GONE
            layoutParams = FrameLayout.LayoutParams(if (pl.side) thick else long, if (pl.side) long else thick)
            // 主視窗上面蓋著一層玻璃，所以拖把要整條放在主視窗外面
            if (pl.side) { x = (pl.main.l - thick).toFloat(); y = pl.area.t + (pl.area.h - long) / 2f }
            else { x = pl.main.l + (pl.main.w - long) / 2f; y = (pl.main.t - thick).toFloat() }
            bringToFront()
        }

        override fun onDraw(c: Canvas) {
            val side = plan?.side ?: return
            val a = Hub.dp(if (hot) 6 else 4).toFloat(); val b = Hub.dp(if (hot) 72 else 48).toFloat()
            val m = gapFor(plan!!.mode) / 2f // 線的中心對齊兩邊中間的細縫
            val r = if (side) RectF(width - m - a / 2, (height - b) / 2, width - m + a / 2, (height + b) / 2)
                else RectF((width - b) / 2, height - m - a / 2, (width + b) / 2, height - m + a / 2)
            p.color = if (hot) 0xFFFBBF24.toInt() else 0xB3FFFFFF.toInt()
            c.drawRoundRect(r, a, a, p)
        }

        override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) {
            systemGestureExclusionRects = listOf(Rect(0, 0, width, height))
        }

        @android.annotation.SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val pl = plan ?: return true
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    hot = true; invalidate(); panes.forEach { it.play.visibility = GONE }
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    if (e.eventTime - last < 300) { hot = false; invalidate(); last = 0; set(Plan.DEFAULT); return true }
                    last = e.eventTime
                }
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!hot) return true
                    val gap = gapFor(pl.mode)
                    val at = Plan.ratioAt(pl.area, pl.side, gap, 0, if (pl.side) e.rawX else e.rawY)
                    val q = Plan(pl.area, pl.side, gap, 0, at, panes.size - 1, scroll)
                    if (e.actionMasked == MotionEvent.ACTION_MOVE) preview(q)
                    else {
                        hot = false; invalidate()
                        if (abs(q.main.l - pl.main.l) + abs(q.main.t - pl.main.t) > Hub.dp(6)) set(q.scale) else relayout(true)
                    }
                }
            }
            return true
        }

        private fun set(r: Float) {
            Hub.ratio = r; relayout(true)
            Log.i("Workbench", "ratio $r")
        }
    }

    /** 捲動小窗那一排，手指還沒放開，所以不用動畫。 */
    private fun slide(to: Float) {
        val mode = Hub.layout
        val q = Plan(area(), mode != LayoutMode.TOP, gapFor(mode), 0, Hub.ratio, panes.size - 1, to, mode)
        plan = q; scroll = q.scroll
        panes.forEachIndexed { i, p ->
            if (i == 0) return@forEachIndexed
            p.view.animate().cancel()
            p.view.x = q.slots[i - 1].l.toFloat(); p.view.y = q.slots[i - 1].t.toFloat()
        }
        q.slots.getOrNull(panes.size - 1)?.let { plus.x = it.l.toFloat(); plus.y = it.t.toFloat() }
    }

    /** 拖動時只縮放畫面，放開才真的改 App 的大小，不然 App 會一直重排。 */
    private fun preview(q: Plan) {
        panes.forEachIndexed { i, p ->
            val s = if (i == 0) q.main else q.slots.getOrNull(i - 1) ?: return@forEachIndexed
            p.view.animate().cancel()
            p.view.x = s.l.toFloat(); p.view.y = s.t.toFloat()
            p.view.scaleX = s.w / p.view.width.coerceAtLeast(1).toFloat(); p.view.scaleY = s.h / p.view.height.coerceAtLeast(1).toFloat()
        }
        plus.visibility = View.GONE
        if (q.side) grip.x = (q.main.l - grip.width).toFloat() else grip.y = (q.main.t - grip.height).toFloat()
    }

    // ── 跨視窗貼上：複製後跳出標籤，拖到哪就貼到哪 ─────────────────────────────

    private var chip: Chip? = null
    private var chipAt = 0L

    private fun showChip(mime: String) {
        if (leaving || panes.isEmpty() || peek != null || !Hub.showing) return
        // 複製一次系統有時會通知兩次
        if (chip != null && SystemClock.uptimeMillis() - chipAt < 1200) return
        chipAt = SystemClock.uptimeMillis()
        chip?.remove()
        chip = Chip(when {
            mime.startsWith("image/") -> "圖片"
            mime.startsWith("text/") -> "文字"
            else -> "內容"
        })
        Log.i("Workbench", "chip $mime")
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private inner class Chip(kind: String) {
        private val v = label("已複製$kind，拖到要貼上的視窗", 15f).apply {
            gravity = Gravity.CENTER; setPadding(Hub.dp(18), 0, Hub.dp(18), 0); setTextColor(0xFF2A2200.toInt())
            background = GradientDrawable().apply { setColor(0xFFFBBF24.toInt()); cornerRadius = Hub.dp(24).toFloat() }
        }
        private val lp = WindowManager.LayoutParams(
            -2, Hub.dp(44), WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; token = window.decorView.windowToken; fitInsetsTypes = 0 }
        private var x0 = 0f; private var y0 = 0f; private var px = 0; private var py = 0; private var moved = false
        private val gone = Runnable { remove() }

        init {
            v.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
            val pl = plan!!
            val m = if (pl.mode.equal) pl.area else pl.main
            lp.x = (m.l + (m.w - v.measuredWidth) / 2).coerceIn(0, (root.width - v.measuredWidth).coerceAtLeast(0))
            lp.y = maxOf(Hub.dp(4), if (pl.mode.equal) pl.area.t + Hub.dp(4) else m.t - Hub.dp(46)) // 放在視窗上緣外面，不擋 App 也不擋鍵盤
            v.setOnTouchListener { _, e -> touch(e); true }
            runCatching { windowManager.addView(v, lp) }
            Hub.ui.postDelayed(gone, 12000)
            Log.i("Workbench", "chipAt ${lp.x + v.measuredWidth / 2},${lp.y + Hub.dp(22)}")
        }

        private fun touch(e: MotionEvent) {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { Hub.ui.removeCallbacks(gone); x0 = e.rawX; y0 = e.rawY; px = lp.x; py = lp.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    if (hypot(e.rawX - x0, e.rawY - y0) > Hub.dp(10)) moved = true
                    if (moved) {
                        lp.x = (px + e.rawX - x0).toInt(); lp.y = (py + e.rawY - y0).toInt()
                        v.alpha = 0.85f; runCatching { windowManager.updateViewLayout(v, lp) }
                        mark(plan?.hit(e.rawX, e.rawY) ?: -1)
                    }
                }
                MotionEvent.ACTION_UP -> { mark(-1); if (moved) drop(e.rawX, e.rawY) else drop(-1f, -1f); remove() }
                MotionEvent.ACTION_CANCEL -> { mark(-1); remove() }
            }
        }

        /** 目前會貼到哪個視窗：把它稍微變亮 */
        private fun mark(i: Int) = panes.forEach { p ->
            val n = slotOf(p)
            p.view.foreground = if (n == i) GradientDrawable().apply {
                setStroke((Hub.dp(4) / (if (n == 0) 1f else plan!!.scale)).toInt(), 0xFFFBBF24.toInt())
                cornerRadius = Hub.dp(14) / (if (n == 0) 1f else plan!!.scale)
            } else null
        }

        private fun drop(x: Float, y: Float) {
            val pl = plan ?: return
            val fallback = if (pl.mode.equal) activePane()?.let { slotOf(it) } ?: 0 else 0
            val i = if (x < 0) fallback else pl.hit(x, y)
            val p = paneAt(i) ?: return
            if (p.display <= 0) return
            val b = pl.paneBox(i) ?: return
            val k = if (pl.mode.equal || i == 0) 1f else pl.scale
            runCatching { Hub.remote?.paste(p.display, if (x < 0) -1f else (x - b.l) / k, if (x < 0) -1f else (y - b.t) / k) }
            v.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            Log.i("Workbench", "paste ${p.pkg}")
        }

        fun remove() {
            Hub.ui.removeCallbacks(gone); runCatching { windowManager.removeViewImmediate(v) }
            if (chip === this) chip = null
        }
    }

    // ── 選單與選 App ─────────────────────────────

    private fun label(pkg: String) = runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    private fun paneLabel(p: Pane): String {
        val base = label(p.pkg)
        val tag = Hub.userTagOf(p.user) ?: p.userTag
        return if (tag != null) "$base（$tag）" else base
    }

    private fun smallMenu(p: Pane) {
        val pl = plan ?: return
        val i = panes.indexOf(p)
        if (i < 1) return
        val b = pl.slots[i - 1]
        menu(if (pl.side) b.r + Hub.dp(8) else b.l, if (pl.side) b.t else b.b + Hub.dp(8), listOf(
            "放大操作（不換位）" to { root.post { startPeek(p) } },
            (if (p.pinned) "取消固定" else "固定（不會被新 App 換掉）") to { p.pinned = !p.pinned; relayout(true); saveGroup() },
            "全螢幕打開" to { exit(panes.indexOf(p)) },
            "移除" to { close(p) }
        ))
    }

    private fun layoutMenu(x: Int, y: Int) {
        val cur = Hub.layout
        menu(x, y, LayoutMode.entries.map { m ->
            ((if (cur == m) "✓ " else "") + m.label) to { switchLayout(m) }
        })
    }

    private fun swapMenu(x: Int, y: Int) {
        val cur = activePane() ?: return
        val fromSlot = slotOf(cur)
        if (fromSlot < 0 || panes.isEmpty()) return
        val targets = if (Hub.layout.equal) {
            (0 until Hub.layout.maxPanes).filter { it != fromSlot }.map { s ->
                val other = paneAt(s)
                if (other != null) {
                    "與第 ${s + 1} 格「${paneLabel(other)}」互換" to {
                        other.slot = fromSlot; cur.slot = s
                        panes.sortBy { slotOf(it) }
                        relayout(true); focusMain()
                    }
                } else {
                    "移到第 ${s + 1} 格（空）" to {
                        cur.slot = s
                        panes.sortBy { slotOf(it) }
                        relayout(true); focusMain()
                    }
                }
            }
        } else {
            val from = panes.indexOf(cur)
            panes.mapIndexedNotNull { i, p ->
                if (i == from) null
                else "與第 ${i + 1} 格「${paneLabel(p)}」互換" to {
                    val tmp = panes[from]; panes[from] = panes[i]; panes[i] = tmp
                    relayout(true); focusMain()
                }
            }
        }
        menu(x, y, targets)
    }

    private fun mainMenu() {
        val pl = plan ?: return
        if (panes.isEmpty()) return
        val x = pl.area.l + Hub.dp(6)
        val y = pl.area.t + Hub.dp(38)
        val cur = activePane()
        menu(x, y, listOfNotNull(
            "切換佈局…" to { root.post { layoutMenu(x, y) } },
            "加入 App" to { showPicker() },
            "工作組" to { root.post { showGroups() } },
            if (Hub.layout.equal && panes.isNotEmpty()) "交換／移動視窗位置…" to { root.post { swapMenu(x, y) } } else null,
            "全螢幕" to { exit() },
            ((if (Hub.together) "✓ " else "") + "可以同時播放") to { Hub.setTogether(!Hub.together) },
            if (fast) (((if (Hub.saver) "✓ " else "") + "省電（畫面 60Hz）") to { Hub.saver = !Hub.saver; calm() }) else null,
            cur?.let { p -> "移除這個視窗（${paneLabel(p)}）" to { close(p) } }
        ))
    }

    private fun cardBox() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; isClickable = true
        background = GradientDrawable().apply { setColor(0xFF26323B.toInt()); cornerRadius = Hub.dp(20).toFloat() }
        val q = Hub.dp(18); setPadding(q, q, q, q)
    }

    private fun label(s: String, size: Float, color: Int = Color.WHITE) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); gravity = Gravity.CENTER_VERTICAL
    }

    private fun showGroups() {
        if (picker != null) return
        val dim = FrameLayout(this).apply { tag = "menu"; setBackgroundColor(0x99000000.toInt()); setOnClickListener { closePicker() } }
        val card = cardBox()
        card.addView(label("工作組", 20f).apply { setPadding(Hub.dp(6), 0, 0, Hub.dp(8)) })
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val all = Groups.all
        if (all.isEmpty()) list.addView(label("還沒有存過。把常用的 App 排好，再按下面存起來，之後一按就全開。", 15f, 0xFFB6C2CA.toInt())
            .apply { setPadding(Hub.dp(6), Hub.dp(6), Hub.dp(6), Hub.dp(12)) })
        all.forEach { g ->
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(Hub.dp(14), Hub.dp(10), Hub.dp(6), Hub.dp(10))
                background = GradientDrawable().apply { setColor(0x1FFFFFFF); cornerRadius = Hub.dp(14).toFloat() }
                contentDescription = "打開 ${g.name}"
                setOnClickListener { closePicker(); load(g) }
            }
            val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val titleRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            titleRow.addView(label(g.name, 17f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END },
                LinearLayout.LayoutParams(0, -2, 1f))
            if (g.layout != null) {
                val m = LayoutMode.fromId(g.layout, Hub.side)
                titleRow.addView(label(m.label, 12f, 0xFFFBBF24.toInt()).apply {
                    background = GradientDrawable().apply { setColor(0x26FBBF24); cornerRadius = Hub.dp(8).toFloat() }
                    setPadding(Hub.dp(7), Hub.dp(2), Hub.dp(7), Hub.dp(2))
                }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = Hub.dp(6) })
            }
            left.addView(titleRow)
            val icons = LinearLayout(this).apply { setPadding(0, Hub.dp(6), 0, 0) }
            g.apps.forEach { raw ->
                if (AppRef.isEmpty(raw)) {
                    icons.addView(View(this).apply {
                        background = GradientDrawable().apply {
                            setColor(0x14FFFFFF)
                            setStroke(Hub.dp(1), 0x33FFFFFF)
                            cornerRadius = Hub.dp(5).toFloat()
                        }
                    }, LinearLayout.LayoutParams(Hub.dp(26), Hub.dp(26)).apply { marginEnd = Hub.dp(6) })
                    return@forEach
                }
                val k = AppRef.parse(raw)
                val iconBox = FrameLayout(this)
                iconBox.addView(ImageView(this).apply {
                    setImageDrawable(runCatching { packageManager.getApplicationIcon(k.pkg) }.getOrNull())
                }, FrameLayout.LayoutParams(-1, -1))
                val tag = Hub.userTagOf(k.user)
                if (tag != null) {
                    iconBox.addView(TextView(this).apply {
                        text = tag.take(3); textSize = 7f; setTextColor(0xFF2A2200.toInt())
                        gravity = Gravity.CENTER; includeFontPadding = false
                        setPadding(Hub.dp(2), 0, Hub.dp(2), 0)
                        background = GradientDrawable().apply { setColor(0xFFFBBF24.toInt()); cornerRadius = Hub.dp(4).toFloat() }
                    }, FrameLayout.LayoutParams(-2, Hub.dp(11), Gravity.BOTTOM or Gravity.END))
                }
                icons.addView(iconBox, LinearLayout.LayoutParams(Hub.dp(26), Hub.dp(26)).apply { marginEnd = Hub.dp(6) })
            }
            left.addView(icons)
            row.addView(left, LinearLayout.LayoutParams(0, -2, 1f))
            fun act(s: String, c: Int, f: (TextView) -> Unit) = row.addView(label(s, 14f, c).apply {
                gravity = Gravity.CENTER; setPadding(Hub.dp(12), 0, Hub.dp(12), 0); setOnClickListener { f(this) }
            }, LinearLayout.LayoutParams(-2, Hub.dp(48)))
            act("放到桌面", 0xFF86EFAC.toInt()) {
                closePicker()
                if (!Groups.pin(g)) Hub.toast("桌面不支援，請改成長按「FiveApp」的圖示來選")
            }
            act("刪除", 0xFFFCA5A5.toInt()) { v ->
                if (v.text == "刪除") v.text = "確定？" else { Groups.delete(g.name); closePicker(); root.postDelayed({ showGroups() }, 160) }
            }
            list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Hub.dp(8) })
        }
        card.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(-1, -2, 1f))
        card.addView(label("＋ 把目前這組存起來", 16f, 0xFFFBBF24.toInt()).apply {
            gravity = Gravity.CENTER; setOnClickListener { closePicker(); root.postDelayed({ nameGroup() }, 160) }
        }, LinearLayout.LayoutParams(-1, Hub.dp(48)))
        dim.addView(card, FrameLayout.LayoutParams(minOf(root.width * 8 / 10, Hub.dp(480)), -2, Gravity.CENTER).apply {
            topMargin = Hub.dp(40); bottomMargin = Hub.dp(40)
        })
        openLayer(dim)
    }

    private fun nameGroup() {
        if (picker != null || panes.isEmpty()) return
        val dim = FrameLayout(this).apply { setBackgroundColor(0x99000000.toInt()); setOnClickListener { closePicker() } }
        val card = cardBox()
        card.addView(label("幫這組取個名字", 20f).apply { setPadding(Hub.dp(6), 0, 0, Hub.dp(12)) })
        val box = EditText(this).apply {
            setText(panes.take(2).joinToString("＋") { paneLabel(it) }.take(20)); textSize = 17f; setTextColor(Color.WHITE)
            background = GradientDrawable().apply { setColor(0x1FFFFFFF); cornerRadius = Hub.dp(24).toFloat() }
            setPadding(Hub.dp(20), 0, Hub.dp(20), 0); isSingleLine = true; setSelectAllOnFocus(true)
            filters = arrayOf(android.text.InputFilter.LengthFilter(20))
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE or
                android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
        }
        fun save() {
            val n = GroupText.clean(box.text.toString())
            if (n.isEmpty()) return Hub.toast("請先輸入名字").let {}
            val again = Groups.find(n) != null
            val saveList = if (Hub.layout.equal) {
                (0 until Hub.layout.maxPanes).map { s -> paneAt(s)?.saveKey() ?: AppRef.EMPTY }
                    .dropLastWhile { AppRef.isEmpty(it) }
            } else {
                panes.map { it.saveKey() }
            }
            Groups.save(Group(n, saveList, Hub.layout.id))
            Hub.logGroup("saveGroup=$n keys=$saveList layout=${Hub.layout.id}")
            closePicker()
            Hub.toast(if (again) "已更新「$n」" else "已存成「$n」")
        }
        box.setOnEditorActionListener { _, _, _ -> save(); true }
        card.addView(box, LinearLayout.LayoutParams(-1, Hub.dp(48)))
        val r = LinearLayout(this).apply { gravity = Gravity.END; setPadding(0, Hub.dp(10), 0, 0) }
        r.addView(label("取消", 16f).apply { gravity = Gravity.CENTER; setOnClickListener { closePicker() } },
            LinearLayout.LayoutParams(Hub.dp(80), Hub.dp(48)))
        r.addView(label("儲存", 16f, 0xFFFBBF24.toInt()).apply { gravity = Gravity.CENTER; setOnClickListener { save() } },
            LinearLayout.LayoutParams(Hub.dp(80), Hub.dp(48)))
        card.addView(r)
        // 放在上半部，鍵盤才不會蓋到
        dim.addView(card, FrameLayout.LayoutParams(minOf(root.width * 8 / 10, Hub.dp(440)), -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
            .apply { topMargin = root.height / 10 })
        openLayer(dim)
    }

    private fun menu(x: Int, y: Int, items: List<Pair<String, () -> Unit>>) {
        if (picker != null) return
        val layer = FrameLayout(this).apply { tag = "menu"; setOnClickListener { closePicker() } }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; elevation = Hub.dp(12).toFloat()
            background = GradientDrawable().apply { setColor(0xFF33424D.toInt()); cornerRadius = Hub.dp(14).toFloat() }
            clipToOutline = true
        }
        val tv = android.util.TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
        items.forEach { (t, f) ->
            card.addView(TextView(this).apply {
                text = t; textSize = 16f; setTextColor(Color.WHITE); gravity = Gravity.CENTER_VERTICAL
                setPadding(Hub.dp(18), 0, Hub.dp(18), 0); setBackgroundResource(tv.resourceId)
                setOnClickListener { closePicker(); f() }
            }, LinearLayout.LayoutParams(-1, Hub.dp(50)))
        }
        val w = Hub.dp(240)
        layer.addView(card, FrameLayout.LayoutParams(w, -2).apply {
            leftMargin = x.coerceIn(0, root.width - w); topMargin = y.coerceIn(0, root.height - Hub.dp(50) * items.size)
        })
        openLayer(layer)
    }

    private fun openLayer(v: View) {
        root.addView(v, FrameLayout.LayoutParams(-1, -1))
        picker = v
        showGlasses(false)
        v.alpha = 0f; v.animate().alpha(1f).setDuration(140).start()
    }

    private class Item(
        val pkg: String,
        val name: String,
        val icon: android.graphics.drawable.Drawable,
        val user: Int = 0,
        val userTag: String? = null,
        val component: String? = null
    ) {
        fun key() = AppRef.id(pkg, user)
        fun displayName() = if (userTag != null) "$name（$userTag）" else name
    }

    private fun showPicker(targetSlot: Int = -1) {
        if (picker != null) return
        val dim = FrameLayout(this).apply { setBackgroundColor(0x99000000.toInt()); setOnClickListener { closePicker() } }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; isClickable = true
            background = GradientDrawable().apply { setColor(0xFF26323B.toInt()); cornerRadius = Hub.dp(20).toFloat() }
            val q = Hub.dp(18); setPadding(q, q, q, q)
        }
        val search = EditText(this).apply {
            hint = "搜尋 App"; textSize = 17f; setTextColor(Color.WHITE); setHintTextColor(0x99FFFFFF.toInt())
            background = GradientDrawable().apply { setColor(0x1FFFFFFF); cornerRadius = Hub.dp(24).toFloat() }
            setPadding(Hub.dp(20), 0, Hub.dp(20), 0)
            isSingleLine = true
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH or
                android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
        }
        card.addView(search, LinearLayout.LayoutParams(-1, Hub.dp(48)).apply { bottomMargin = Hub.dp(12) })
        val notice = TextView(this).apply {
            textSize = 13f; setTextColor(0xFFFDE68A.toInt()); visibility = View.GONE
            background = GradientDrawable().apply { setColor(0x26FBBF24); cornerRadius = Hub.dp(10).toFloat() }
            setPadding(Hub.dp(12), Hub.dp(8), Hub.dp(12), Hub.dp(8))
            setOnClickListener { openSecureFolderToUnlock() }
        }
        card.addView(notice, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Hub.dp(10) })
        val none = TextView(this).apply {
            text = "找不到這個 App"; textSize = 16f; setTextColor(0xB3FFFFFF.toInt()); gravity = Gravity.CENTER
        }
        val grid = GridView(this).apply {
            columnWidth = Hub.dp(92); numColumns = GridView.AUTO_FIT; stretchMode = GridView.STRETCH_SPACING_UNIFORM
            verticalSpacing = Hub.dp(14); isVerticalScrollBarEnabled = false
        }
        val body = FrameLayout(this)
        body.addView(grid, FrameLayout.LayoutParams(-1, -1))
        body.addView(none, FrameLayout.LayoutParams(-1, Hub.dp(80)))
        none.visibility = View.GONE
        card.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        // 鍵盤跳出來時，把清單縮短到鍵盤上面，結果才不會被蓋住
        fun size(ins: WindowInsets?): FrameLayout.LayoutParams {
            val bars = ins?.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()) ?: Insets.NONE
            val ime = ins?.getInsets(WindowInsets.Type.ime())?.bottom ?: 0
            val top = bars.top + Hub.dp(12)
            val room = root.height - top - maxOf(ime, bars.bottom) - Hub.dp(12)
            val h = if (ime > bars.bottom) room else minOf(room, Hub.dp(620))
            return FrameLayout.LayoutParams(minOf(root.width * 8 / 10, Hub.dp(720)), h, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
                .apply { topMargin = top + (room - h) / 2 }
        }
        dim.addView(card, size(root.rootWindowInsets))
        dim.setOnApplyWindowInsetsListener { _, i -> card.layoutParams = size(i); i }
        openLayer(dim)
        val used = panes.map { it.key() }.toSet()
        Thread {
            val recent = Hub.tasks().map { AppRef.id(it.pkg, it.user) }.distinct()
            val mainList = packageManager.queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
            ).asSequence().map { it.activityInfo.applicationInfo }.distinctBy { it.packageName }
                .filter { it.packageName != packageName }
                .map { Item(it.packageName, it.loadLabel(packageManager).toString(), it.loadIcon(packageManager), 0) }
                .toList()
            val mainByPkg = mainList.associateBy { it.pkg }
            val fallbackIcon = getDrawable(android.R.drawable.sym_def_app_icon)!!
            val rawClones = refreshCloneCache()
            val uDiag = runCatching { Hub.remote?.userDiag().orEmpty() }.getOrDefault("")

            // 額外從 App 自身程序的 LauncherApps 讀取可見的設定檔（例如工作設定檔／部分安全空間）並保留原圖示
            val profileIcons = LinkedHashMap<String, android.graphics.drawable.Drawable>()
            val selfClones = ArrayList<UserAppEntry>()
            runCatching {
                val la = getSystemService(Context.LAUNCHER_APPS_SERVICE) as android.content.pm.LauncherApps
                val myUh = android.os.Process.myUserHandle()
                la.profiles.forEach { uh ->
                    if (uh == myUh) return@forEach
                    val uid = runCatching { uh.javaClass.getMethod("getIdentifier").invoke(uh) as Int }.getOrNull() ?: return@forEach
                    if (uid == 0) return@forEach
                    val uname = if (uid == 150) "Secure Folder" else ""
                    la.getActivityList(null, uh).forEach { info ->
                        val pkg = info.applicationInfo.packageName
                        if (pkg == packageName) return@forEach
                        val comp = info.componentName.flattenToString()
                        val lbl = info.label?.toString().orEmpty()
                        selfClones += UserAppEntry(uid, uname, pkg, comp, lbl)
                        runCatching { info.getBadgedIcon(0) }.getOrNull()?.let { profileIcons.putIfAbsent(AppRef.id(pkg, uid), it) }
                    }
                }
            }
            val mergedClones = (rawClones + selfClones).distinctBy { AppRef.id(it.pkg, it.user) }
            val userTags = AppRef.buildUserTags(mergedClones.map { UserAccount(it.user, it.userName) }).also {
                if (it.isNotEmpty()) Hub.userTags = it
            }
            val mergedComps = LinkedHashMap<String, String>(Hub.userComponents)
            mergedClones.forEach { e -> mergedComps.putIfAbsent(AppRef.id(e.pkg, e.user), e.component) }
            Hub.userComponents = mergedComps

            val cloneList = mergedClones.map { e ->
                val base = mainByPkg[e.pkg]
                val key = AppRef.id(e.pkg, e.user)
                val name = base?.name ?: e.label.ifBlank { e.pkg.substringAfterLast('.') }
                val icon = profileIcons[key]
                    ?: base?.icon
                    ?: runCatching { packageManager.getApplicationIcon(e.pkg) }.getOrNull()
                    ?: fallbackIcon
                val tag = userTags[e.user] ?: AppRef.userTag(e.user, e.userName)
                Item(e.pkg, name, icon, e.user, tag, e.component)
            }
            val list = (mainList + cloneList)
                .filter { it.key() !in used }
                .distinctBy { it.key() }
                .sortedWith(compareBy(
                    { i -> recent.indexOf(i.key()).let { if (it < 0) 999 else it } },
                    { it.name },
                    { it.user }
                ))
            val secureNotice = secureFolderNotice(uDiag, mergedClones)
            Hub.lastCloneDiag = "users=$userTags used=$used panes=${panes.map { it.key() }} rawClones=${rawClones.size} selfClones=${selfClones.size} shown=${list.size}" +
                if (uDiag.isNotBlank()) "\n$uDiag" else ""
            Log.i("Workbench", "picker ${Hub.lastCloneDiag}")
            Hub.ui.post {
                if (picker !== dim) return@post
                if (secureNotice != null) {
                    notice.text = secureNotice
                    notice.visibility = View.VISIBLE
                } else {
                    notice.visibility = View.GONE
                }
                fun filter() {
                    val hit = search(list, search.text.toString())
                    grid.adapter = Apps(hit)
                    none.visibility = if (hit.isEmpty()) View.VISIBLE else View.GONE
                }
                search.addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(s: android.text.Editable?) = filter()
                })
                filter()
            }
        }.start()
        fun choose(i: Int) {
            val it = grid.adapter?.takeIf { a -> i < a.count }?.getItem(i) as? Item ?: return
            closePicker()
            openNew(it.pkg, it.user, it.component, it.userTag, targetSlot)
        }
        grid.setOnItemClickListener { _, _, i, _ -> choose(i) }
        // 按鍵盤上的「搜尋」直接開第一個
        search.setOnEditorActionListener { _, _, _ -> if (search.text.isNotBlank()) choose(0); true }
        // 外接鍵盤的 Enter：輸入法有時會吃掉「按下」，所以看「放開」
        search.setOnKeyListener { _, k, e ->
            if (k != KeyEvent.KEYCODE_ENTER && k != KeyEvent.KEYCODE_NUMPAD_ENTER) return@setOnKeyListener false
            if (e.action == KeyEvent.ACTION_UP && search.text.isNotBlank()) choose(0)
            true
        }
    }

    private fun openSecureFolderToUnlock() {
        val sfIntent = packageManager.getLaunchIntentForPackage("com.samsung.knox.securefolder")
            ?: Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage("com.samsung.knox.securefolder")
        sfIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { startActivity(sfIntent) }.isSuccess) {
            closePicker()
            return
        }
        Hub.io.execute {
            val out = runCatching {
                Hub.remote?.exec("am start --user 0 --display 0 -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p com.samsung.knox.securefolder")
            }.getOrNull().orEmpty()
            if (out.contains("Error", true) || out.contains("Exception", true) || out.isBlank()) {
                Hub.toast("請回到主畫面手動開啟並解鎖安全資料夾")
            } else {
                Hub.ui.post { closePicker() }
            }
        }
    }

    private fun secureFolderNotice(uDiag: String, found: List<UserAppEntry>): String? {
        if (uDiag.isBlank()) return null
        val line = uDiag.lines().firstOrNull { it.contains("secure=true") && it.contains("count=0") } ?: return null
        val uid = Regex("""u=(\d+)""").find(line)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        if (found.any { it.user == uid }) return null
        return when {
            line.contains("SecurityException", true) || line.contains("permission", true) || line.contains("Shell does not have", true) ->
                "偵測到安全資料夾（user $uid），但系統 Knox 限制 Shizuku 無法讀取其中 App（需 Root 權限；若已在主畫面解鎖仍顯示此訊息，請點主畫面「複製紀錄」確認）。"
            line.contains("quiet=true") || line.contains("unlocked=false") ->
                "偵測到安全資料夾（user $uid）目前處於鎖定狀態，虛擬視窗無法顯示解鎖畫面；點此先到主畫面解鎖（建議設為只解鎖一次）。"
            else ->
                "偵測到安全資料夾（user $uid），但未讀到可啟動 App（請先在主畫面解鎖安全資料夾，或至主畫面點「複製紀錄」查看診斷）。"
        }
    }

    private fun search(all: List<Item>, text: String): List<Item> {
        val order = AppSearch.rank(all.map { it.displayName() to it.pkg }, text)
        return order.map { all[it] }
    }

    /** 新加的 App：小窗模式直接放主位；均分模式優先填入點擊的空格（否則第一個空格，滿 4 格替換綠點格）並聚焦。 */
    private fun openNew(pkg: String, user: Int = 0, component: String? = null, userTag: String? = null, targetSlot: Int = -1) {
        if (Hub.layout.equal) {
            val activeSlot = activePane()?.let { slotOf(it) } ?: 0
            val destSlot = when {
                panes.size >= Hub.layout.maxPanes -> activeSlot
                targetSlot in 0 until Hub.layout.maxPanes && paneAt(targetSlot) == null -> targetSlot
                else -> firstEmptySlot() ?: panes.size
            }
            add(pkg, -1, false, false, user, component, userTag, destSlot)
            focused = paneAt(destSlot) ?: panes.lastOrNull()
            focusMain()
            return
        }
        val had = panes.isNotEmpty()
        add(pkg, -1, false, true, user, component, userTag)
        if (had && panes.size > 2) { val prev = panes.removeAt(1); panes.add(prev); relayout(true) }
    }

    private fun closePicker() {
        val v = picker ?: return
        picker = null
        getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            .hideSoftInputFromWindow(root.windowToken, 0)
        root.findFocus()?.clearFocus()
        showGlasses(true)
        focusMain()
        v.animate().cancel()
        if (v.tag == "menu") {
            root.removeView(v)
        } else {
            v.isClickable = false
            v.animate().alpha(0f).setDuration(140).withEndAction { root.removeView(v) }.start()
        }
        if (panes.isEmpty()) root.post { if (panes.isEmpty() && !leaving) finish() }
    }

    private inner class Apps(val list: List<Item>) : BaseAdapter() {
        override fun getCount() = list.size
        override fun getItem(i: Int) = list[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, old: View?, parent: ViewGroup): View {
            val v = (old as? LinearLayout) ?: LinearLayout(this@WorkbenchActivity).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                val iconWrap = FrameLayout(context)
                iconWrap.addView(ImageView(context), FrameLayout.LayoutParams(Hub.dp(54), Hub.dp(54), Gravity.CENTER))
                iconWrap.addView(TextView(context).apply {
                    textSize = 9f; setTextColor(0xFF2A2200.toInt()); gravity = Gravity.CENTER; includeFontPadding = false
                    setPadding(Hub.dp(4), Hub.dp(1), Hub.dp(4), Hub.dp(1))
                    background = GradientDrawable().apply { setColor(0xFFFBBF24.toInt()); cornerRadius = Hub.dp(6).toFloat() }
                    visibility = View.GONE
                }, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END))
                addView(iconWrap, LinearLayout.LayoutParams(Hub.dp(56), Hub.dp(56)))
                addView(TextView(context).apply {
                    textSize = 13f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(0, Hub.dp(6), 0, 0)
                }, LinearLayout.LayoutParams(-1, -2))
            }
            val item = list[i]
            val wrap = v.getChildAt(0) as FrameLayout
            (wrap.getChildAt(0) as ImageView).setImageDrawable(item.icon)
            val badge = wrap.getChildAt(1) as TextView
            if (item.userTag != null) {
                badge.text = item.userTag
                badge.visibility = View.VISIBLE
            } else {
                badge.visibility = View.GONE
            }
            (v.getChildAt(1) as TextView).text = item.displayName()
            return v
        }
    }
}

package tw.local.workbench

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.util.Log
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

/**
 * 「設定」「檔案」會藏起一般懸浮窗，只有無障礙服務放的看得到，所以可以改由這裡放右下角的小圓弧。
 * 不接收事件、不讀畫面。開關由設定頁透過 Shizuku 處理。
 */
class CornerService : AccessibilityService() {
    private var v: Corner? = null

    override fun onServiceConnected() { now = this; Log.i("Workbench", "cornerService on"); Hub.changed() }
    override fun onUnbind(i: Intent?): Boolean { gone(); return false }
    override fun onDestroy() { gone(); super.onDestroy() }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    private fun gone() {
        corner(false)
        if (now === this) { now = null; Hub.changed() }
    }

    fun corner(on: Boolean): Boolean {
        val wm = getSystemService(WindowManager::class.java)
        if (!on) { v?.let { runCatching { wm.removeViewImmediate(it) } }; v = null; return true }
        if (v != null) return true
        val d = resources.displayMetrics.density
        val c = Corner(this, d) { Hub.onOpen?.invoke() }
        val ok = runCatching {
            wm.addView(c, Corner.params(d).apply {
                type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                fitInsetsTypes = android.view.WindowInsets.Type.systemBars() // 跟一般懸浮窗一樣，不要壓到底部手勢列
            })
        }.onFailure { Log.w("Workbench", "corner: $it") }.isSuccess
        if (ok) v = c
        return ok
    }

    companion object { @Volatile var now: CornerService? = null }
}

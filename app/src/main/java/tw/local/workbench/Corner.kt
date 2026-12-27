package tw.local.workbench

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import kotlin.math.hypot

/**
 * 右下角的小圓弧。平常由 Shizuku 那邊畫，這樣「設定」「檔案」這類會藏起懸浮窗的 App 也能用；
 * Shizuku 沒連上時由 App 自己畫。所以這裡不能用 Hub，只能用傳進來的密度。
 */
class Corner(c: Context, private val d: Float, private val fire: () -> Unit) : View(c) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private var x0 = 0f; private var y0 = 0f; private var fired = false

    override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) {
        systemGestureExclusionRects = listOf(Rect(0, 0, width, height))
    }

    // 一小段圓弧提示位置：深淺各畫一次，任何底色都看得到
    override fun onDraw(c: Canvas) {
        val m = 7 * d; val s = 30 * d
        paint.color = 0x40000000; paint.strokeWidth = 5 * d
        c.drawArc(width - m - s, height - m - s, width - m, height - m, 10f, 70f, false, paint)
        paint.color = 0xB3FFFFFF.toInt(); paint.strokeWidth = 3 * d
        c.drawArc(width - m - s, height - m - s, width - m, height - m, 10f, 70f, false, paint)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x0 = e.rawX; y0 = e.rawY; fired = false }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                val dx = x0 - e.rawX; val dy = y0 - e.rawY
                if (!fired && dx > 16 * d && hypot(dx, dy) > 36 * d) {
                    fired = true
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    fire()
                }
            }
        }
        return true
    }

    companion object {
        fun params(d: Float) = WindowManager.LayoutParams(
            (44 * d).toInt(), (44 * d).toInt(), WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.BOTTOM or Gravity.END; title = "工作台角落" }
    }
}

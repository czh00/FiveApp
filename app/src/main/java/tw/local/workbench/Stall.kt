package tw.local.workbench

import android.os.Looper
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 工作台開著時盯著主執行緒：卡住超過 1.5 秒就記下當時停在哪一行，
 * 這樣遇到「沒有回應」才查得出原因。只留在平板裡，使用者按「複製紀錄」才會拿出來。
 */
object Stall {
    private const val LIMIT = 1500L
    @Volatile private var on = false
    private var thread: Thread? = null
    private val file get() = File(Hub.app.filesDir, "stalls.txt")

    @Synchronized fun watch(want: Boolean) {
        on = want
        if (!want) { thread?.interrupt(); thread = null; return }
        if (thread?.isAlive == true) return
        thread = Thread({ loop() }, "stall-watch").apply { isDaemon = true; start() }
    }

    private fun loop() {
        val main = Looper.getMainLooper().thread
        try {
            while (on) {
                val answered = java.util.concurrent.CountDownLatch(1)
                val t0 = android.os.SystemClock.uptimeMillis()
                Hub.ui.post { answered.countDown() }
                if (!answered.await(LIMIT, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                    Log.w("Workbench", "stall begin")
                    val seen = LinkedHashMap<String, Int>()
                    do {
                        val s = main.stackTrace.take(28).joinToString("\n") { "  ${it.className}.${it.methodName}:${it.lineNumber}" }
                        seen[s] = (seen[s] ?: 0) + 1
                        // 先寫一次：真的被系統關掉的話，至少留得下第一筆
                        if (seen.size == 1 && seen[s] == 1) save(LIMIT, seen, "還沒恢復")
                    } while (!answered.await(400, java.util.concurrent.TimeUnit.MILLISECONDS) && on)
                    val ms = android.os.SystemClock.uptimeMillis() - t0
                    save(ms, seen, "已恢復")
                    Log.w("Workbench", "stall ${ms}ms " + seen.entries.sortedByDescending { it.value }.take(3)
                        .joinToString(" || ") { "x${it.value} " + it.key.replace("\n", " <") })
                }
                Thread.sleep(1500)
            }
        } catch (_: InterruptedException) {}
    }

    @Synchronized private fun save(ms: Long, seen: Map<String, Int>, end: String) = runCatching {
        val old = blocks().let { if (end == "已恢復") it.dropLast(1) else it }
        val head = "■ " + SimpleDateFormat("MM/dd HH:mm:ss", Locale.US).format(Date()) + " 畫面卡住 ${ms / 100 / 10f} 秒（$end）"
        val now = head + "\n" + seen.entries.sortedByDescending { it.value }.take(3).joinToString("\n") { "停在這裡 ${it.value} 次：\n${it.key}" }
        file.writeText((old + now).takeLast(6).joinToString("\n\n"))
    }

    private fun blocks() = runCatching { file.readText() }.getOrDefault("").split("\n\n").filter { it.isNotBlank() }

    @Synchronized fun recordCrash(thread: Thread, t: Throwable) = runCatching {
        val head = "■ " + SimpleDateFormat("MM/dd HH:mm:ss", Locale.US).format(Date()) + " 閃退（${thread.name}）"
        val trace = android.util.Log.getStackTraceString(t).lines().take(30).joinToString("\n")
        file.writeText((blocks() + "$head\n$trace").takeLast(6).joinToString("\n\n"))
    }

    fun installCrashHandler() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { th, e ->
            recordCrash(th, e)
            prev?.uncaughtException(th, e)
        }
    }

    @Synchronized fun report(): String = blocks().joinToString("\n\n")
}

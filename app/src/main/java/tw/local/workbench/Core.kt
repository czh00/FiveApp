package tw.local.workbench

/** 純計算，不碰 Android，方便自動測試。 */
data class Box(val l: Int, val t: Int, val r: Int, val b: Int) {
    override fun toString() = "$l,$t,$r,$b"
    val w get() = r - l
    val h get() = b - t
    fun has(x: Float, y: Float) = x >= l && x < r && y >= t && y < b
}

/**
 * 工作台的位置。小窗跟主視窗同比例，只是縮小，所以換位時 App 不用重新排版。
 * side = true：小窗在左邊；false：小窗在上面。
 * want 是使用者拖出來的大小；count 是目前有幾個小窗。
 * 特地拉大而一排放不下時不縮回去，改成可以滑動：scroll 是已經滑了多少，maxScroll 是最多能滑多少。
 */
class Plan(val area: Box, val side: Boolean, gap: Int, bar: Int, want: Float = DEFAULT, count: Int = 0, scroll: Float = 0f) {
    val scale: Float
    val main: Box
    val slots: List<Box>
    val maxScroll: Int
    val scroll: Float

    init {
        // 沒放大時多留一格給「＋」；特地拉大的話就不留，改從選單加 App
        val big = want > DEFAULT + 0.01f
        val need = (if (big) count else count + 1).coerceIn(1, MAX_SMALL)
        fun fit(n: Int): Float = if (side) { val mh = area.h - bar - gap; (area.h - gap * (n + 1f)) / (n * mh) }
            else { val mw = area.w - 2 * gap; (area.w - gap * (n + 1f)) / (n * mw) }
        val s = want.coerceIn(MIN, MAX).let { if (big) maxOf(minOf(it, fit(1)), minOf(DEFAULT, fit(need))) else minOf(it, fit(need)) }
        val n = (MAX_SMALL downTo need).firstOrNull { fit(it) >= s } ?: need
        scale = s
        if (side) {
            val mh = area.h - bar - gap
            val mw = ((area.w - 3 * gap) / (1 + s)).toInt()
            main = Box(area.r - gap - mw, area.t + bar, area.r - gap, area.t + bar + mh)
            val w = (mw * s).toInt(); val h = (mh * s).toInt()
            val all = h * n + gap * (n - 1)
            maxScroll = maxOf(0, all + 2 * gap - area.h)
            this.scroll = scroll.coerceIn(0f, maxScroll.toFloat())
            val top = if (maxScroll > 0) area.t + gap - this.scroll.toInt() else area.t + (area.h - all) / 2
            slots = (0 until n).map { i ->
                val t = top + i * (h + gap); Box(area.l + gap, t, area.l + gap + w, t + h)
            }
        } else {
            val mw = area.w - 2 * gap
            val mh = ((area.h - bar - 2 * gap) / (1 + s)).toInt()
            main = Box(area.l + gap, area.b - gap - mh, area.r - gap, area.b - gap)
            val w = (mw * s).toInt(); val h = (mh * s).toInt()
            val all = w * n + gap * (n - 1)
            maxScroll = maxOf(0, all + 2 * gap - area.w)
            this.scroll = scroll.coerceIn(0f, maxScroll.toFloat())
            val left = if (maxScroll > 0) area.l + gap - this.scroll.toInt() else area.l + (area.w - all) / 2
            slots = (0 until n).map { i ->
                val l = left + i * (w + gap); Box(l, area.t + gap, l + w, area.t + gap + h)
            }
        }
    }

    /** 這個位置（螢幕座標）落在哪個視窗：0 主視窗、1 起是小窗、-1 沒有 */
    fun hit(x: Float, y: Float): Int = if (main.has(x, y)) 0 else slots.indexOfFirst { it.has(x, y) }.let { if (it < 0) -1 else it + 1 }

    companion object {
        const val MAX_SMALL = 4
        const val DEFAULT = 0.22f
        const val MIN = 0.12f
        const val MAX = 0.5f

        /** 分隔線拖到 pos 時，小窗應該是主視窗的幾倍 */
        fun ratioAt(area: Box, side: Boolean, gap: Int, bar: Int, pos: Float): Float {
            val all = if (side) area.w - 3f * gap else area.h - bar - 2f * gap
            val small = if (side) pos - area.l - 1.5f * gap else pos - area.t - gap - bar / 2f
            val t = (small / all).coerceIn(0.01f, 0.45f)
            return (t / (1 - t)).coerceIn(MIN, MAX)
        }
    }
}

data class TaskInfo(
    val id: Int, val pkg: String, val display: Int, val visible: Boolean, val type: String
)

object TaskParser {
    private val rootRe = Regex("""RootTask id=.*?displayId=(\d+)""")
    private val typeRe = Regex("""mActivityType=(\w+)""")
    private val taskRe = Regex("""taskId=(\d+): ([^/\s]+)""")

    /** 解析 `am stack list`；每個螢幕裡，前面的在上層。 */
    fun parse(text: String): List<TaskInfo> {
        val out = ArrayList<TaskInfo>()
        var display = 0
        var type = "undefined"
        for (line in text.lines()) {
            rootRe.find(line)?.let { display = it.groupValues[1].toInt(); type = "undefined" }
            typeRe.find(line)?.let { type = it.groupValues[1] }
            val m = taskRe.find(line) ?: continue
            out += TaskInfo(m.groupValues[1].toInt(), m.groupValues[2], display, line.contains("visible=true"), type)
        }
        return out
    }

    /** 幫手直接傳回來的格式，跟 parse 的結果一樣，但不用另外開一個 am 程序。 */
    fun write(l: List<TaskInfo>) = l.joinToString("\n") { "${it.id},${it.pkg},${it.display},${if (it.visible) 1 else 0},${it.type}" }

    fun read(s: String): List<TaskInfo> = s.lines().mapNotNull { l ->
        val a = l.split(",")
        if (a.size != 5) null else TaskInfo(a[0].toIntOrNull() ?: return@mapNotNull null, a[1], a[2].toIntOrNull() ?: 0, a[3] == "1", a[4])
    }
}

/** 無障礙服務清單（用 : 隔開）加上自己，其他的原樣保留。 */
object Deep {
    fun add(old: String, me: String): String {
        val l = old.split(":").filter { it.isNotBlank() && it != "null" }
        val short = me.substringBefore("/") + "/" + me.substringAfter("/").removePrefix(me.substringBefore("/"))
        return (if (me in l || short in l) l else l + me).joinToString(":")
    }
}

/** 選 App 時的搜尋：名稱開頭符合的排最前面，再來是名稱裡有的，最後才比對套件名稱。 */
object AppSearch {
    private fun norm(s: String) = s.lowercase().filterNot { it.isWhitespace() }

    fun rank(apps: List<Pair<String, String>>, text: String): List<Int> {
        val q = norm(text)
        if (q.isEmpty()) return apps.indices.toList()
        return apps.indices.mapNotNull { i ->
            val name = norm(apps[i].first)
            val score = when {
                name.startsWith(q) -> 0
                name.contains(q) -> 1
                q.length >= 3 && apps[i].second.lowercase().contains(q) -> 2
                else -> return@mapNotNull null
            }
            i to score
        }.sortedBy { it.second }.map { it.first }
    }
}

/** 從 dumpsys media_session 讀出每個 App 的播放狀態。 */
object MediaParser {
    /** 「a.b=1,c.d=0」→ 哪些 App 正在播（true）或暫停中（false） */
    fun marks(s: String): Map<String, Boolean> = s.split(",").mapNotNull {
        val i = it.lastIndexOf('='); if (i <= 0) null else it.substring(0, i) to (it.substring(i + 1) == "1")
    }.toMap()

    private val pkgRe = Regex("""\bpackage=(\S+)""")
    private val stateRe = Regex("""state=PlaybackState \{state=(\w+)""")

    fun parse(text: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        var pkg: String? = null
        for (line in text.lines()) {
            pkgRe.find(line)?.let { pkg = it.groupValues[1] }
            val s = stateRe.find(line)?.groupValues?.get(1) ?: continue
            val p = pkg ?: continue
            // 舊系統只寫數字
            val name = when (s) { "3" -> "PLAYING"; "2" -> "PAUSED"; "6" -> "BUFFERING"; else -> s }
            if (out[p] != "PLAYING") out[p] = name
        }
        return out
    }
}

package tw.local.workbench

/** 純計算，不碰 Android，方便自動測試。 */
data class Box(val l: Int, val t: Int, val r: Int, val b: Int) {
    override fun toString() = "$l,$t,$r,$b"
    val w get() = r - l
    val h get() = b - t
    fun has(x: Float, y: Float) = x >= l && x < r && y >= t && y < b
}

/** 工作台佈局模式 */
enum class LayoutMode(val id: String, val label: String, val rows: Int = 0, val cols: Int = 0) {
    SIDE("side", "左側小窗"),
    TOP("top", "上方小窗"),
    STACK("stack", "2X1", 2, 1),
    GRID("grid", "2X2", 2, 2),
    COLUMNS("columns", "1X4", 1, 4);

    /** 均分多窗模式（所有視窗等大、無小窗、可同時多重觸控操作） */
    val equal get() = rows > 0 && cols > 0

    /** 這個模式最多能同時顯示幾個視窗 */
    val maxPanes get() = if (equal) rows * cols else Plan.MAX_SMALL + 1

    companion object {
        fun fromId(id: String?, sideFallback: Boolean = true): LayoutMode =
            entries.firstOrNull { it.id == id } ?: if (sideFallback) SIDE else TOP
    }
}

/**
 * 工作台的位置。
 * - SIDE / TOP：小窗跟主視窗同比例，只是縮小，所以換位時 App 不用重新排版。
 * - STACK（2X1）：上下兩格均分（適合直向手機），每個視窗獨立可操作，支援同時多重觸控。
 * - GRID（2X2）：四格均分，每個視窗獨立可操作，支援同時多重觸控。
 * - COLUMNS（1X4）：四直排均分，每個視窗獨立可操作，支援同時多重觸控。
 * want 是使用者拖出來的大小（僅 SIDE / TOP 使用）；count 是目前有幾個小窗。
 * 特地拉大而一排放不下時不縮回去，改成可以滑動：scroll 是已經滑了多少，maxScroll 是最多能滑多少。
 */
class Plan(
    val area: Box,
    val side: Boolean,
    gap: Int,
    bar: Int,
    want: Float = DEFAULT,
    count: Int = 0,
    scroll: Float = 0f,
    val mode: LayoutMode = if (side) LayoutMode.SIDE else LayoutMode.TOP
) {
    val scale: Float
    val main: Box
    val slots: List<Box>
    val maxScroll: Int
    val scroll: Float

    init {
        if (mode.equal) {
            scale = 1f
            maxScroll = 0
            this.scroll = 0f
            val outer = if (bar > 0) gap else 0
            val rows = mode.rows
            val cols = mode.cols
            val cw = ((area.w - gap * (cols - 1) - outer * 2) / cols).coerceAtLeast(1)
            val ch = ((area.h - bar * rows - gap * (rows - 1) - outer * 2) / rows).coerceAtLeast(1)
            val ox = area.l + (area.w - (cw * cols + gap * (cols - 1))) / 2
            val oy = area.t + (area.h - ((bar + ch) * rows + gap * (rows - 1))) / 2
            val cells = (0 until rows * cols).map { idx ->
                val col = idx % cols; val row = idx / cols
                val l = ox + col * (cw + gap)
                val t = oy + row * (bar + ch + gap) + bar
                Box(l, t, l + cw, t + ch)
            }
            main = cells.first()
            slots = cells.drop(1)
        } else {
            // 沒放大時多留一格給「＋」；特地拉大的話就不留，改從選單加 App
            val big = want > DEFAULT + 0.01f
            val need = (if (big) count else count + 1).coerceIn(1, MAX_SMALL)
            fun fit(n: Int): Float = if (side) { val mh = area.h - bar - gap; (area.h - gap * (n + 1f)) / (n * mh) }
                else { val mw = area.w - 2 * gap; (area.w - gap * (n + 1f)) / (n * mw) }
            val s = want.coerceIn(MIN, MAX).let { if (big) maxOf(minOf(it, fit(1)), minOf(DEFAULT, fit(need))) else minOf(it, fit(need)) }
            val n = (MAX_SMALL downTo need).firstOrNull { fit(it) >= s } ?: need
            scale = s
            val outer = if (bar > 0) gap else 0
            if (side) {
                val topPad = if (bar > 0) bar else 0
                val mh = area.h - topPad - outer
                val mw = ((area.w - outer * 2 - gap) / (1 + s)).toInt()
                main = Box(area.r - outer - mw, area.t + topPad, area.r - outer, area.t + topPad + mh)
                val w = (mw * s).toInt(); val h = (mh * s).toInt()
                val all = h * n + gap * (n - 1)
                maxScroll = maxOf(0, all + 2 * outer - area.h)
                this.scroll = scroll.coerceIn(0f, maxScroll.toFloat())
                val top = if (maxScroll > 0) area.t + outer - this.scroll.toInt() else area.t + (area.h - all) / 2
                slots = (0 until n).map { i ->
                    val t = top + i * (h + gap); Box(area.l + outer, t, area.l + outer + w, t + h)
                }
            } else {
                val mw = area.w - 2 * outer
                val mh = ((area.h - bar - outer - gap) / (1 + s)).toInt()
                main = Box(area.l + outer, area.b - outer - mh, area.r - outer, area.b - outer)
                val w = (mw * s).toInt(); val h = (mh * s).toInt()
                val all = w * n + gap * (n - 1)
                maxScroll = maxOf(0, all + 2 * outer - area.w)
                this.scroll = scroll.coerceIn(0f, maxScroll.toFloat())
                val left = if (maxScroll > 0) area.l + outer - this.scroll.toInt() else area.l + (area.w - all) / 2
                slots = (0 until n).map { i ->
                    val l = left + i * (w + gap); Box(l, area.t + outer, l + w, area.t + outer + h)
                }
            }
        }
    }

    /** 取得第 i 格的範圍（0..3 或主視窗+小窗）；超出範圍回傳 null */
    fun paneBox(i: Int): Box? = if (i == 0) main else slots.getOrNull(i - 1)

    /** 這個位置（螢幕座標）落在哪個視窗：0 主視窗、1 起是其他視窗、-1 沒有 */
    fun hit(x: Float, y: Float): Int = if (main.has(x, y)) 0 else slots.indexOfFirst { it.has(x, y) }.let { if (it < 0) -1 else it + 1 }

    companion object {
        const val MAX_SMALL = 4
        const val DEFAULT = 0.22f
        const val MIN = 0.12f
        const val MAX = 0.5f

        /** 分隔線拖到 pos 時，小窗應該是主視窗的幾倍 */
        fun ratioAt(area: Box, side: Boolean, gap: Int, bar: Int, pos: Float): Float {
            val all = if (side) area.w - (if (bar > 0) 3f else 1f) * gap else area.h - bar - (if (bar > 0) 2f else 1f) * gap
            val small = if (side) pos - area.l - (if (bar > 0) 1.5f else 0.5f) * gap else pos - area.t - (if (bar > 0) gap + bar / 2f else gap / 2f)
            val t = (small / all).coerceIn(0.01f, 0.45f)
            return (t / (1 - t)).coerceIn(MIN, MAX)
        }
    }
}

/**
 * 單一虛擬螢幕的觸控事件正規化：
 * 1. 多窗同時觸控時，把每個視窗的 pointerId 重新從 0 開始編號，避免只認 pointerId=0 的 App 異常。
 * 2. 保證 ACTION_DOWN / ACTION_POINTER_DOWN / ACTION_MOVE / ACTION_POINTER_UP / ACTION_UP / ACTION_CANCEL 狀態一致。
 * 純計算，不碰 Android，方便自動測試。
 */
class TouchStream {
    data class Frame(
        val downTime: Long,
        val eventTime: Long,
        val action: Int,
        val ids: IntArray,
        val srcIndices: IntArray,
        val useLastCoords: Boolean = false
    )

    private val idMap = LinkedHashMap<Int, Int>() // rawPointerId -> localPointerId (0-based)
    private var downTime = 0L

    fun reset() { idMap.clear(); downTime = 0L }

    fun activeCount() = idMap.size

    private fun allocId(rawId: Int): Int {
        idMap[rawId]?.let { return it }
        val used = idMap.values.toSet()
        var id = 0
        while (id in used) id++
        idMap[rawId] = id
        return id
    }

    /**
     * actionMasked: MotionEvent.actionMasked（0 DOWN, 1 UP, 2 MOVE, 3 CANCEL, 5 POINTER_DOWN, 6 POINTER_UP）
     * actionIndex: MotionEvent.actionIndex
     * rawIds: 這個 MotionEvent 裡每個 pointer 的 raw pointerId（依 index 順序）
     */
    fun feed(actionMasked: Int, actionIndex: Int, eventTime: Long, rawIds: IntArray): List<Frame> {
        val out = ArrayList<Frame>(2)
        if (rawIds.isEmpty()) return out
        when (actionMasked) {
            0 -> { // ACTION_DOWN
                if (idMap.isNotEmpty()) out += cancelFrame(eventTime, true)
                val raw = rawIds[0]
                downTime = eventTime
                val local = allocId(raw)
                out += Frame(downTime, eventTime, 0, intArrayOf(local), intArrayOf(0))
            }
            5 -> { // ACTION_POINTER_DOWN
                val idx = actionIndex.coerceIn(0, rawIds.lastIndex)
                val raw = rawIds[idx]
                if (idMap.isEmpty()) {
                    downTime = eventTime
                    val local = allocId(raw)
                    out += Frame(downTime, eventTime, 0, intArrayOf(local), intArrayOf(idx))
                } else {
                    allocId(raw)
                    val ids = IntArray(rawIds.size) { allocId(rawIds[it]) }
                    val src = IntArray(rawIds.size) { it }
                    val action = 5 or (idx shl 8)
                    out += Frame(downTime, eventTime, action, ids, src)
                }
            }
            2 -> { // ACTION_MOVE
                if (idMap.isEmpty()) return out
                val keptSrc = ArrayList<Int>(rawIds.size)
                val keptIds = ArrayList<Int>(rawIds.size)
                for (i in rawIds.indices) {
                    val local = idMap[rawIds[i]] ?: continue
                    keptSrc += i
                    keptIds += local
                }
                if (keptSrc.isNotEmpty()) {
                    out += Frame(downTime, eventTime, 2, keptIds.toIntArray(), keptSrc.toIntArray())
                }
            }
            6 -> { // ACTION_POINTER_UP
                if (idMap.isEmpty()) return out
                val idx = actionIndex.coerceIn(0, rawIds.lastIndex)
                val raw = rawIds[idx]
                if (raw !in idMap) return out
                if (idMap.size == 1 || rawIds.size == 1) {
                    val local = idMap.remove(raw)!!
                    out += Frame(downTime, eventTime, 1, intArrayOf(local), intArrayOf(idx))
                    downTime = 0L
                } else {
                    val keptSrc = ArrayList<Int>(rawIds.size)
                    val keptIds = ArrayList<Int>(rawIds.size)
                    var localActionIdx = 0
                    for (i in rawIds.indices) {
                        val local = idMap[rawIds[i]] ?: continue
                        if (i == idx) localActionIdx = keptSrc.size
                        keptSrc += i
                        keptIds += local
                    }
                    idMap.remove(raw)
                    val action = 6 or (localActionIdx shl 8)
                    out += Frame(downTime, eventTime, action, keptIds.toIntArray(), keptSrc.toIntArray())
                }
            }
            1 -> { // ACTION_UP
                if (idMap.isEmpty()) return out
                val idx = actionIndex.coerceIn(0, rawIds.lastIndex)
                val raw = rawIds[idx]
                val local = idMap[raw] ?: idMap.values.first()
                out += Frame(downTime, eventTime, 1, intArrayOf(local), intArrayOf(idx))
                idMap.clear(); downTime = 0L
            }
            3 -> { // ACTION_CANCEL
                if (idMap.isEmpty()) return out
                out += cancelFrame(eventTime, true)
            }
        }
        return out
    }

    private fun cancelFrame(eventTime: Long, useLastCoords: Boolean): Frame {
        val entries = idMap.entries.toList()
        val ids = IntArray(entries.size) { entries[it].value }
        val src = IntArray(entries.size) { it }
        idMap.clear()
        val dt = downTime; downTime = 0L
        return Frame(dt, eventTime, 3, ids, src, useLastCoords)
    }
}

data class AppKey(val pkg: String, val user: Int = 0, val pinned: Boolean = false)

/**
 * 多使用者／應用分身（如 Y700 雙開 userId=999）的套件識別格式：
 * - 主使用者（0）："com.example.app"（固定："!com.example.app"）
 * - 其他使用者："com.example.app@999"（固定："!com.example.app@999"）
 * 向下相容舊版工作組與偏好設定。
 */
object AppRef {
    /** 工作組存檔中代表空格（保持原位不遞補）的佔位符號 */
    const val EMPTY = "_"

    fun isEmpty(raw: String) = raw == EMPTY

    fun parse(raw: String): AppKey {
        val pinned = raw.startsWith("!")
        val body = if (pinned) raw.substring(1) else raw
        val at = body.lastIndexOf('@')
        if (at <= 0) return AppKey(body, 0, pinned)
        val user = body.substring(at + 1).toIntOrNull() ?: return AppKey(body, 0, pinned)
        return AppKey(body.substring(0, at), user, pinned)
    }

    fun id(pkg: String, user: Int): String = if (user == 0) pkg else "$pkg@$user"
    fun format(pkg: String, user: Int, pinned: Boolean = false): String =
        (if (pinned) "!" else "") + id(pkg, user)

    /** 判斷是否為三星安全資料夾（Knox，通常 user=150）或其他安全／私密空間 */
    fun isSecureFolder(user: Int, userName: String? = null): Boolean {
        if (user == 150) return true
        if (userName.isNullOrBlank()) return false
        val n = userName.lowercase()
        return n.contains("secure folder") ||
            n.contains("securefolder") ||
            n.contains("安全資料夾") ||
            n.contains("安全文件夹") ||
            n.contains("安全空間") ||
            n.contains("安全空间") ||
            n.contains("私密空間") ||
            n.contains("私密空间") ||
            n.contains("knox") ||
            n.contains("보안 폴더") ||
            n.contains("セキュリティフォルダ")
    }

    /** 判斷虛擬視窗內是否跳出 Knox／系統解鎖畫面（虛擬視窗通常無法顯示或完成解鎖）。 */
    fun isLockScreenPkg(targetPkg: String, landedPkg: String): Boolean {
        if (landedPkg.isBlank() || landedPkg == targetPkg) return false
        if (landedPkg == "com.zui.resolver") return false
        val l = landedPkg.lowercase()
        return l.contains("knox.securefolder") ||
            l.contains("knox.container") ||
            l.contains("biometrics.app.setting") ||
            l.contains("lockscreen") ||
            l == "com.android.settings"
    }

    fun userTag(user: Int, userName: String? = null): String? = when {
        user == 0 -> null
        isSecureFolder(user, userName) -> "安全"
        user == 999 || user == 95 -> "分身"
        !userName.isNullOrBlank() && (
            userName.contains("clone", true) ||
            userName.contains("multi", true) ||
            userName.contains("dual", true) ||
            userName.contains("分身") ||
            userName.contains("雙開") ||
            userName.contains("雙重訊息") ||
            userName.contains("应用分身") ||
            userName.contains("應用程式複製")
        ) -> "分身"
        !userName.isNullOrBlank() -> userName.take(4)
        else -> "U$user"
    }

    /** 為多個分身／安全空間使用者產生可區分的標籤（同類只有 1 個時顯示「分身」／「安全」，多個時加編號）。 */
    fun buildUserTags(users: List<UserAccount>): Map<Int, String> {
        val others = users.filter { it.id != 0 }.distinctBy { it.id }.sortedBy { it.id }
        if (others.isEmpty()) return emptyMap()
        val bases = others.associate { u -> u.id to (userTag(u.id, u.name) ?: "U${u.id}") }
        val counts = bases.values.groupingBy { it }.eachCount()
        val seen = LinkedHashMap<String, Int>()
        val out = LinkedHashMap<Int, String>()
        for (u in others) {
            val base = bases[u.id]!!
            out[u.id] = if ((base == "分身" || base == "安全") && (counts[base] ?: 0) > 1) {
                val n = (seen[base] ?: 0) + 1
                seen[base] = n
                "$base$n"
            } else base
        }
        return out
    }
}

data class UserAccount(val id: Int, val name: String)
data class UserAppEntry(val user: Int, val userName: String, val pkg: String, val component: String, val label: String = "")

/** 解析 `pm list users` 與 `cmd package query-activities --brief` 的純計算工具。 */
object UserParser {
    private val userRe = Regex("""UserInfo\{(\d+):([^:}]*):""")
    private val compRe = Regex("""^\s*([A-Za-z0-9._]+)/([A-Za-z0-9._$]+)\s*$""")

    fun parseUsers(text: String): List<UserAccount> =
        userRe.findAll(text).map { UserAccount(it.groupValues[1].toInt(), it.groupValues[2].trim()) }.toList()

    /** 擷取 `pm` / `cmd package` 輸出中的權限或例外訊息（例如 Knox 封鎖 user 150）。 */
    fun extractError(text: String): String? {
        val line = text.lines().map { it.trim() }.firstOrNull { l ->
            l.contains("SecurityException", true) ||
                l.contains("does not have permission", true) ||
                l.contains("Exception:", true) ||
                l.startsWith("Error:", true)
        } ?: return null
        return line.take(120)
    }

    fun parseActivities(text: String): List<Pair<String, String>> {
        val seen = LinkedHashMap<String, String>()
        for (line in text.lines()) {
            val m = compRe.find(line) ?: continue
            val pkg = m.groupValues[1]
            val cls = m.groupValues[2]
            if (pkg == "android" || cls.contains("ResolverActivity") || cls.contains("ChooserActivity")) continue
            if (pkg !in seen) seen[pkg] = "$pkg/$cls"
        }
        return seen.entries.map { it.key to it.value }
    }

    fun writeUserApps(list: List<UserAppEntry>): String = list.joinToString("\n") { e ->
        val safeName = e.userName.replace(Regex("[\\t\\r\\n]+"), " ").trim()
        val safeLabel = e.label.replace(Regex("[\\t\\r\\n]+"), " ").trim()
        "${e.user}\t$safeName\t${e.pkg}\t${e.component}\t$safeLabel"
    }

    fun readUserApps(text: String): List<UserAppEntry> = text.lines().mapNotNull { l ->
        val a = l.split('\t')
        if (a.size < 4) return@mapNotNull null
        val uid = a[0].toIntOrNull() ?: return@mapNotNull null
        UserAppEntry(uid, a[1], a[2], a[3], a.getOrElse(4) { "" })
    }
}

data class TaskInfo(
    val id: Int, val pkg: String, val display: Int, val visible: Boolean, val type: String, val user: Int = 0
)

object TaskParser {
    private val rootRe = Regex("""RootTask id=.*?displayId=(\d+)""")
    private val typeRe = Regex("""mActivityType=(\w+)""")
    private val taskRe = Regex("""taskId=(\d+): ([^/\s]+)""")
    private val userRe = Regex("""\buserId=(\d+)""")

    /** 解析 `am stack list`；每個螢幕裡，前面的在上層。 */
    fun parse(text: String): List<TaskInfo> {
        val out = ArrayList<TaskInfo>()
        var display = 0
        var type = "undefined"
        var rootUser = 0
        for (line in text.lines()) {
            rootRe.find(line)?.let {
                display = it.groupValues[1].toInt()
                type = "undefined"
                rootUser = userRe.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            }
            typeRe.find(line)?.let { type = it.groupValues[1] }
            val m = taskRe.find(line) ?: continue
            val u = userRe.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: rootUser
            out += TaskInfo(m.groupValues[1].toInt(), m.groupValues[2], display, line.contains("visible=true"), type, u)
        }
        return out
    }

    /** 幫手直接傳回來的格式，跟 parse 的結果一樣，但不用另外開一個 am 程序。 */
    fun write(l: List<TaskInfo>) = l.joinToString("\n") {
        "${it.id},${it.pkg},${it.display},${if (it.visible) 1 else 0},${it.type},${it.user}"
    }

    fun read(s: String): List<TaskInfo> = s.lines().mapNotNull { l ->
        val a = l.split(",")
        if (a.size < 5) null else TaskInfo(
            a[0].toIntOrNull() ?: return@mapNotNull null,
            a[1],
            a[2].toIntOrNull() ?: 0,
            a[3] == "1",
            a[4],
            a.getOrNull(5)?.toIntOrNull() ?: 0
        )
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

/** GitHub Release 發佈資訊 */
data class ReleaseInfo(
    val tag: String,
    val version: String,
    val name: String,
    val body: String,
    val pageUrl: String,
    val apkUrl: String?
)

/**
 * 純 Kotlin 解析 GitHub Releases API JSON 與版本比對，不碰 Android 也不額外依賴 JSON 函式庫，方便單元測試。
 */
object UpdateParser {
    private val versionRe = Regex("""\d+(?:\.\d+)*""")

    /** 例如 "v0.4.12-b5" -> "0.4.12" */
    fun normalizeVersion(raw: String): String =
        versionRe.find(raw.trim().removePrefix("v").removePrefix("V"))?.value ?: raw.trim()

    /** 依數字段比較版本：remote > current 才回傳 true */
    fun isNewer(remote: String, current: String): Boolean {
        val r = normalizeVersion(remote).split(".").map { it.toIntOrNull() ?: return false }
        val c = normalizeVersion(current).split(".").map { it.toIntOrNull() ?: return false }
        if (r.isEmpty() || c.isEmpty()) return false
        val len = maxOf(r.size, c.size)
        for (i in 0 until len) {
            val rv = r.getOrElse(i) { 0 }
            val cv = c.getOrElse(i) { 0 }
            if (rv != cv) return rv > cv
        }
        return false
    }

    /** 解析 `GET /repos/<owner>/<repo>/releases/latest` 的回應 JSON */
    @Suppress("UNCHECKED_CAST")
    fun parseJson(json: String): ReleaseInfo? {
        val root = runCatching { MiniJson(json).parseValue() as? Map<String, Any?> }.getOrNull() ?: return null
        if (root["draft"] == true) return null
        val tag = (root["tag_name"] as? String)?.trim().orEmpty()
        if (tag.isEmpty()) return null
        val name = (root["name"] as? String)?.trim().takeUnless { it.isNullOrEmpty() } ?: tag
        val body = (root["body"] as? String)?.trim().orEmpty()
        val pageUrl = (root["html_url"] as? String)?.trim().orEmpty()
        val assets = (root["assets"] as? List<Any?>).orEmpty().mapNotNull { it as? Map<String, Any?> }
        val apkAssets = assets.mapNotNull { a ->
            val an = (a["name"] as? String).orEmpty()
            val url = (a["browser_download_url"] as? String)?.trim().orEmpty()
            if (an.endsWith(".apk", true) && url.isNotEmpty()) an to url else null
        }
        val apkUrl = (apkAssets.firstOrNull { it.first.equals("FiveApp.apk", true) } ?: apkAssets.firstOrNull())?.second
        return ReleaseInfo(tag, normalizeVersion(tag), name, body, pageUrl, apkUrl)
    }

    /**
     * 解析 `pm install` 輸出；安裝成功回傳 null，失敗則回傳易讀錯誤說明。
     */
    fun formatInstallError(output: String): String? {
        val text = output.trim()
        if (text.lineSequence().any { it.trim().equals("Success", ignoreCase = true) }) return null
        return when {
            text.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE") ->
                "簽章與目前安裝版本不同，無法直接覆蓋安裝（請先移除舊版，或改由相同來源安裝）"
            text.contains("INSTALL_FAILED_VERSION_DOWNGRADE") ->
                "新版本號低於目前安裝版本（INSTALL_FAILED_VERSION_DOWNGRADE）"
            text.contains("INSTALL_FAILED_INSUFFICIENT_STORAGE") ->
                "裝置儲存空間不足，無法安裝更新"
            text.contains("INSTALL_PARSE_FAILED") ->
                "APK 檔案損毀或無法解析，請重新下載"
            text.contains("INSTALL_FAILED_USER_RESTRICTED") ->
                "系統限制背景／ADB 安裝，請改用瀏覽器下載手動安裝"
            text.contains("INSTALL_FAILED_ABORTED") ->
                "安裝已被系統取消（INSTALL_FAILED_ABORTED）"
            text.isBlank() -> "安裝指令未回傳結果"
            else -> text.lines().firstOrNull { it.contains("Failure", true) || it.contains("Exception", true) }?.take(160)
                ?: text.take(160)
        }
    }

    /** 極簡 JSON 解析器（支援 object、array、string 轉義與 \uXXXX、number、boolean、null） */
    private class MiniJson(private val s: String) {
        private var i = 0

        fun parseValue(): Any? {
            skipWs()
            if (i >= s.length) throw IllegalArgumentException("unexpected eof")
            return when (val ch = s[i]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> expect("true", true)
                'f' -> expect("false", false)
                'n' -> expect("null", null)
                else -> if (ch == '-' || ch.isDigit()) parseNumber() else throw IllegalArgumentException("bad char '$ch' at $i")
            }
        }

        private fun skipWs() {
            while (i < s.length && (s[i] == ' ' || s[i] == '\n' || s[i] == '\r' || s[i] == '\t')) i++
        }

        private fun expect(word: String, value: Any?): Any? {
            if (!s.startsWith(word, i)) throw IllegalArgumentException("expected $word at $i")
            i += word.length
            return value
        }

        private fun parseObject(): Map<String, Any?> {
            i++ // '{'
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (i < s.length && s[i] == '}') { i++; return map }
            while (i < s.length) {
                skipWs()
                val key = parseString()
                skipWs()
                if (i >= s.length || s[i] != ':') throw IllegalArgumentException("expected ':' at $i")
                i++
                map[key] = parseValue()
                skipWs()
                if (i >= s.length) throw IllegalArgumentException("unclosed object")
                when (s[i]) {
                    ',' -> i++
                    '}' -> { i++; return map }
                    else -> throw IllegalArgumentException("expected ',' or '}' at $i")
                }
            }
            throw IllegalArgumentException("unclosed object")
        }

        private fun parseArray(): List<Any?> {
            i++ // '['
            val list = ArrayList<Any?>()
            skipWs()
            if (i < s.length && s[i] == ']') { i++; return list }
            while (i < s.length) {
                list += parseValue()
                skipWs()
                if (i >= s.length) throw IllegalArgumentException("unclosed array")
                when (s[i]) {
                    ',' -> i++
                    ']' -> { i++; return list }
                    else -> throw IllegalArgumentException("expected ',' or ']' at $i")
                }
            }
            throw IllegalArgumentException("unclosed array")
        }

        private fun parseString(): String {
            if (i >= s.length || s[i] != '"') throw IllegalArgumentException("expected '\"' at $i")
            i++
            val sb = StringBuilder()
            while (i < s.length) {
                val ch = s[i++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (i >= s.length) throw IllegalArgumentException("dangling escape")
                        when (val esc = s[i++]) {
                            '"', '\\', '/' -> sb.append(esc)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (i + 4 > s.length) throw IllegalArgumentException("bad unicode escape")
                                sb.append(s.substring(i, i + 4).toInt(16).toChar())
                                i += 4
                            }
                            else -> sb.append(esc)
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            throw IllegalArgumentException("unclosed string")
        }

        private fun parseNumber(): Number {
            val start = i
            if (s[i] == '-') i++
            while (i < s.length && s[i].isDigit()) i++
            var isFloat = false
            if (i < s.length && s[i] == '.') { isFloat = true; i++; while (i < s.length && s[i].isDigit()) i++ }
            if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
                isFloat = true; i++
                if (i < s.length && (s[i] == '+' || s[i] == '-')) i++
                while (i < s.length && s[i].isDigit()) i++
            }
            val raw = s.substring(start, i)
            return if (isFloat) raw.toDouble() else raw.toLongOrNull() ?: raw.toDouble()
        }
    }
}

package tw.local.workbench

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Icon

/** 工作組：第一個是主視窗，其餘是小窗；固定的前面加 ! */
data class Group(val name: String, val apps: List<String>)

/** 存檔格式：一行一組「名稱<Tab>App,App」。不碰 Android，方便自動測試。 */
object GroupText {
    fun clean(name: String) = name.replace(Regex("[\\t\\r\\n]+"), " ").trim().take(20)

    fun write(all: List<Group>) = all.joinToString("\n") { clean(it.name) + "\t" + it.apps.joinToString(",") }

    fun read(s: String): List<Group> = s.lines().mapNotNull { l ->
        val i = l.indexOf('\t')
        if (i <= 0) return@mapNotNull null
        val apps = l.substring(i + 1).split(",").filter { it.isNotBlank() }
        if (apps.isEmpty()) null else Group(l.substring(0, i), apps)
    }

    /** 同名就取代原本那組，位置不變 */
    fun put(all: List<Group>, g: Group): List<Group> {
        val n = g.copy(name = clean(g.name))
        return if (all.any { it.name == n.name }) all.map { if (it.name == n.name) n else it } else all + n
    }
}

object Groups {
    private val prefs get() = Hub.app.getSharedPreferences("workbench", Context.MODE_PRIVATE)

    var all: List<Group>
        get() = GroupText.read(prefs.getString("groups", "")!!)
        private set(v) { prefs.edit().putString("groups", GroupText.write(v)).apply(); publish(v) }

    fun save(g: Group) { all = GroupText.put(all, g) }

    fun delete(name: String) {
        all = all.filter { it.name != name }
        // 桌面上的捷徑系統不讓 App 直接移除，改成停用並說明原因
        runCatching { sm.disableShortcuts(listOf(id(name)), "這個工作組已經刪除") }
    }

    fun find(name: String) = all.firstOrNull { it.name == name }

    private val sm get() = Hub.app.getSystemService(ShortcutManager::class.java)
    private fun id(name: String) = "g:$name"

    private fun shortcut(g: Group) = ShortcutInfo.Builder(Hub.app, id(g.name)).setShortLabel(g.name)
        .setIcon(Icon.createWithAdaptiveBitmap(picture(g)))
        .setIntent(Intent(Hub.app, WorkbenchActivity::class.java).setAction(Intent.ACTION_VIEW)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("group", g.name))
        .build()

    /** 長按 App 圖示就能選工作組 */
    private fun publish(v: List<Group>) {
        runCatching {
            sm.enableShortcuts(v.map { id(it.name) })
            val s = v.map { shortcut(it) }
            sm.dynamicShortcuts = s.take(minOf(4, sm.maxShortcutCountPerActivity))
            sm.updateShortcuts(s)
        }
    }

    fun pin(g: Group): Boolean = runCatching {
        sm.isRequestPinShortcutSupported && sm.requestPinShortcut(shortcut(g), null)
    }.getOrDefault(false)

    /** 捷徑圖示：把前四個 App 的圖示拼在一起 */
    private fun picture(g: Group): Bitmap {
        val n = 432
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val c = Canvas(b); c.drawColor(0xFF14532D.toInt())
        val s = 112; val gap = 16; val o = (n - s * 2 - gap) / 2
        g.apps.take(4).forEachIndexed { i, p ->
            val d = runCatching { Hub.app.packageManager.getApplicationIcon(p.removePrefix("!")) }.getOrNull() ?: return@forEachIndexed
            val x = o + (i % 2) * (s + gap); val y = o + (i / 2) * (s + gap)
            d.setBounds(x, y, x + s, y + s); d.draw(c)
        }
        return b
    }
}

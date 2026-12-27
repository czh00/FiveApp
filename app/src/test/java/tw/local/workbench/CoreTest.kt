package tw.local.workbench

import org.junit.Assert.*
import org.junit.Test

class CoreTest {
    private fun overlap(a: Box, b: Box) = a.l < b.r && b.l < a.r && a.t < b.b && b.t < a.b

    @Test fun planFitsAndKeepsRatio() {
        for (area in listOf(Box(0, 60, 2560, 1480), Box(0, 60, 1600, 2440), Box(0, 80, 1080, 2300)))
            for (side in listOf(true, false)) {
                val p = Plan(area, side, 16, 48)
                val all = p.slots + p.main
                assertEquals(5, all.size)
                all.forEach {
                    assertTrue("$it 超出 $area", it.l >= area.l && it.t >= area.t && it.r <= area.r && it.b <= area.b)
                }
                for (i in all.indices) for (j in i + 1 until all.size) assertFalse(overlap(all[i], all[j]))
                p.slots.forEach {
                    assertEquals(p.main.w.toFloat() / p.main.h, it.w.toFloat() / it.h, 0.03f)
                }
            }
    }

    @Test fun parsesStackList() {
        val l = TaskParser.parse("""
RootTask id=41 bounds=[0,0][2560,1600] displayId=7 userId=0
 configuration={1.0 winConfig={ mBounds=Rect(0, 0 - 1, 1) mWindowingMode=fullscreen mActivityType=standard} s.7}
  taskId=41: com.android.chrome/com.google.android.apps.chrome.Main bounds=[0,0][1,1] userId=0 visible=true

RootTask id=1 bounds=[0,0][2560,1600] displayId=0 userId=0
 configuration={1.0 winConfig={ mWindowingMode=fullscreen mActivityType=home}}
  taskId=30: com.zui.launcher/.Launcher bounds=[0,0][2560,1600] userId=0 visible=false
""")
        assertEquals(TaskInfo(41, "com.android.chrome", 7, true, "standard"), l[0])
        assertEquals(TaskInfo(30, "com.zui.launcher", 0, false, "home"), l[1])
    }

    @Test fun setupWalksThrough() {
        var s = SetupState(false, false, false, false, false, false, false, false, false)
        assertEquals(Step.INSTALL, Setup.now(s))
        s = s.copy(installed = true, next = true); assertEquals(Step.DEVELOPER, Setup.now(s))
        s = s.copy(developer = true); assertEquals(Step.WIRELESS, Setup.now(s))
        s = s.copy(wireless = true); assertEquals(Step.START, Setup.now(s))
        s = s.copy(running = true); assertEquals(Step.GRANT, Setup.now(s))
        s = s.copy(granted = true); assertEquals(Step.OVERLAY, Setup.now(s))
        s = s.copy(overlay = true); assertEquals(Step.ENABLE, Setup.now(s))
        s = s.copy(enabled = true); assertEquals(Step.DONE, Setup.now(s))
        // 用電腦啟動的人沒開無線偵錯，也不該被擋住
        assertEquals(Step.DONE, Setup.now(s.copy(developer = false, wireless = false)))
        // 換過舊版還沒重開機
        assertEquals(Step.REBOOT, Setup.now(s.copy(granted = false, needReboot = true)))
        // 查不到狀況時，要使用者按過「我做好了」才往下
        val u = SetupState(true, true, false, false, false, null, null, false, false)
        assertEquals(Step.DEVELOPER, Setup.now(u))
        assertEquals(Step.WIRELESS, Setup.now(u, setOf(Step.DEVELOPER)))
        assertEquals(Step.START, Setup.now(u, setOf(Step.DEVELOPER, Step.WIRELESS)))
        assertEquals((1..7).toList(), Setup.shown.map { Setup.number(it) })
    }

    @Test fun tasksRoundTrip() {
        val l = listOf(TaskInfo(41, "com.android.chrome", 7, true, "standard"), TaskInfo(30, "a.b", 0, false, "home"))
        assertEquals(l, TaskParser.read(TaskParser.write(l)))
        assertEquals(emptyList<TaskInfo>(), TaskParser.read(""))
    }

    @Test fun searchRanksByName() {
        val a = listOf("Google Play 遊戲" to "com.google.play.games", "寶寶巴士世界" to "com.sinyee.babybus",
            "LINE" to "jp.naver.line.android", "Online Shop" to "a.b", "YouTube" to "com.google.android.youtube")
        assertEquals(listOf(0, 1, 2, 3, 4), AppSearch.rank(a, " "))
        assertEquals(listOf(2, 3), AppSearch.rank(a, "line"))
        assertEquals(listOf(1), AppSearch.rank(a, "巴士"))
        assertEquals(listOf(0, 4), AppSearch.rank(a, "Goo gle"))
        assertEquals(emptyList<Int>(), AppSearch.rank(a, "zzz"))
    }

    @Test fun parsesMediaState() {
        val m = MediaParser.parse("""
    YouTube player com.google.android.youtube/x (userId=0)
      ownerPid=1, ownerUid=1, userId=0
      package=com.google.android.youtube
      state=PlaybackState {state=PLAYING(3), position=1, buffered position=0}
      package=com.android.server.telecom
      state=null
      package=a.b
      state=PlaybackState {state=2, position=0}
""")
        assertEquals(mapOf("com.google.android.youtube" to "PLAYING", "a.b" to "PAUSED"), m)
    }

    @Test fun groupsRoundTrip() {
        val a = listOf(Group("報價組", listOf("jp.naver.line.android", "!com.google.android.apps.maps")), Group("追劇", listOf("a.b")))
        assertEquals(a, GroupText.read(GroupText.write(a)))
        assertEquals(emptyList<Group>(), GroupText.read(""))
        assertEquals("a b", GroupText.clean(" a\t\nb "))
        val b = GroupText.put(a, Group("報價組", listOf("x.y")))
        assertEquals(listOf("報價組", "追劇"), b.map { it.name })
        assertEquals(listOf("x.y"), b[0].apps)
        assertEquals(3, GroupText.put(a, Group("新", listOf("c.d"))).size)
    }

    @Test fun planResizes() {
        val area = Box(0, 60, 2560, 1480)
        for (side in listOf(true, false)) for (count in 0..4) for (want in listOf(0.05f, 0.12f, 0.22f, 0.3f, 0.4f, 0.5f, 0.9f)) {
            val p = Plan(area, side, 16, 48, want, count)
            assertTrue("放得下 $count 個", p.slots.size >= count)
            val all = p.slots + p.main
            if (p.maxScroll == 0) all.forEach { assertTrue("$it 超出", it.l >= area.l && it.t >= area.t && it.r <= area.r && it.b <= area.b) }
            for (i in all.indices) for (j in i + 1 until all.size) assertFalse(overlap(all[i], all[j]))
        }
        // 小窗滿 4 個也能拉大；放不下的用滑的，滑到底看得到最後一個
        for (side in listOf(true, false)) {
            val a = Plan(area, side, 16, 48, 0.4f, 4)
            assertEquals(0.4f, a.scale, 0.001f)
            assertTrue(a.maxScroll > 0)
            val z = Plan(area, side, 16, 48, 0.4f, 4, 99999f)
            assertEquals(a.maxScroll.toFloat(), z.scroll, 0f)
            assertEquals(if (side) area.b - 16f else area.r - 16f, (if (side) z.slots[3].b else z.slots[3].r).toFloat(), 2f)
            assertTrue(if (side) a.slots[0].t >= area.t else a.slots[0].l >= area.l)
        }
        // 從預設大小慢慢拉大，小窗不會忽然變小
        for (c in 1..4) {
            var last = 0f
            for (w in 12..50) { val s = Plan(area, true, 16, 48, w / 100f, c).scale; assertTrue("$c 個 $w", s >= last - 0.0001f); last = s }
        }
        // 平常不管幾個小窗，沒滿就一定留著「＋」
        for (c in 0..3) assertTrue(Plan(area, true, 16, 48, Plan.DEFAULT, c).slots.size > c)
        // 拖到哪，分隔線就停在哪
        val r = Plan.ratioAt(area, true, 16, 48, 800f)
        val q = Plan(area, true, 16, 48, r, 1)
        assertEquals(800f, q.main.l - 8f, 4f)
        val r2 = Plan.ratioAt(area, false, 16, 48, 400f)
        val q2 = Plan(area, false, 16, 48, r2, 1)
        assertEquals(400f, (q2.slots[0].b + q2.main.t) / 2f, 4f)
    }

    @Test fun hitFindsPane() {
        val p = Plan(Box(0, 60, 2560, 1480), true, 16, 48)
        assertEquals(0, p.hit(p.main.l + 5f, p.main.t + 5f))
        assertEquals(2, p.hit(p.slots[1].l + 5f, p.slots[1].t + 5f))
        assertEquals(-1, p.hit(1f, 61f))
    }

    @Test fun mediaMarks() {
        assertEquals(mapOf("a.b" to true, "c.d" to false), MediaParser.marks("a.b=1,c.d=0"))
        assertEquals(emptyMap<String, Boolean>(), MediaParser.marks(""))
    }

    @Test fun deepKeepsOthers() {
        val me = "tw.local.workbench/tw.local.workbench.CornerService"
        assertEquals(me, Deep.add("null", me))
        assertEquals("a.b/.C:$me", Deep.add("a.b/.C", me))
        assertEquals("a.b/.C:$me", Deep.add("a.b/.C:$me", me))
        assertEquals("tw.local.workbench/.CornerService", Deep.add("tw.local.workbench/.CornerService", me))
    }
}

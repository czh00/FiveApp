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
        assertEquals(TaskInfo(41, "com.android.chrome", 7, true, "standard", 0), l[0])
        assertEquals(TaskInfo(30, "com.zui.launcher", 0, false, "home", 0), l[1])
        val clone = TaskParser.parse("""
RootTask id=55 bounds=[0,0][2560,1600] displayId=9 userId=999
 configuration={1.0 winConfig={ mActivityType=standard}}
  taskId=55: com.facebook.katana/.LoginActivity bounds=[0,0][1,1] userId=999 visible=true
  taskId=56: com.nianticlabs.monsterhunter/.MainActivity bounds=[0,0][1,1] visible=true
""")
        assertEquals(TaskInfo(55, "com.facebook.katana", 9, true, "standard", 999), clone[0])
        assertEquals(TaskInfo(56, "com.nianticlabs.monsterhunter", 9, true, "standard", 999), clone[1])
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
        // 查不到狀況時，按過「我做好了」就往下
        val u = SetupState(true, true, false, false, false, null, null, false, false)
        assertEquals(Step.DEVELOPER, Setup.now(u))
        assertEquals(Step.WIRELESS, Setup.now(u, setOf(Step.DEVELOPER)))
        assertEquals(Step.START, Setup.now(u, setOf(Step.DEVELOPER, Step.WIRELESS)))
        assertEquals((1..7).toList(), Setup.shown.map { Setup.number(it) })
    }

    @Test fun tasksRoundTrip() {
        val l = listOf(
            TaskInfo(41, "com.android.chrome", 7, true, "standard", 0),
            TaskInfo(42, "com.facebook.katana", 8, true, "standard", 999),
            TaskInfo(30, "a.b", 0, false, "home", 0)
        )
        assertEquals(l, TaskParser.read(TaskParser.write(l)))
        // 向下相容舊版 5 欄格式（預設 user=0）
        assertEquals(listOf(TaskInfo(30, "a.b", 0, false, "home", 0)), TaskParser.read("30,a.b,0,0,home"))
        assertEquals(emptyList<TaskInfo>(), TaskParser.read(""))
    }

    @Test fun appRefAndUserParser() {
        assertEquals(AppKey("com.fb", 0, false), AppRef.parse("com.fb"))
        assertEquals(AppKey("com.fb", 0, true), AppRef.parse("!com.fb"))
        assertEquals(AppKey("com.fb", 999, false), AppRef.parse("com.fb@999"))
        assertEquals(AppKey("com.fb", 999, true), AppRef.parse("!com.fb@999"))
        assertEquals("com.fb", AppRef.format("com.fb", 0, false))
        assertEquals("!com.fb@999", AppRef.format("com.fb", 999, true))
        assertEquals("分身", AppRef.userTag(999))
        assertEquals("分身", AppRef.userTag(10, "MultiApp"))
        assertEquals("U11", AppRef.userTag(11, ""))
        assertNull(AppRef.userTag(0, "Owner"))

        val users = UserParser.parseUsers("""
Users:
	UserInfo{0:Owner:4c13} running
	UserInfo{999:MultiApp:20001030} running
	UserInfo{10:Work profile:1030}
""")
        assertEquals(listOf(UserAccount(0, "Owner"), UserAccount(999, "MultiApp"), UserAccount(10, "Work profile")), users)

        val acts = UserParser.parseActivities("""
priority=0 preferredOrder=0 match=0x108000
  android/com.android.internal.app.ResolverActivity
  com.zui.resolver/.ChooserActivity
  com.facebook.katana/.LoginActivity
  com.facebook.katana/.OtherLauncher
  com.linecorp.linelite/com.line.MainActivity
""")
        assertEquals(listOf("com.facebook.katana" to "com.facebook.katana/.LoginActivity", "com.linecorp.linelite" to "com.linecorp.linelite/com.line.MainActivity"), acts)

        val entries = listOf(UserAppEntry(999, "MultiApp", "com.facebook.katana", "com.facebook.katana/.LoginActivity", "Facebook"))
        assertEquals(entries, UserParser.readUserApps(UserParser.writeUserApps(entries)))

        val multiTags = AppRef.buildUserTags(listOf(
            UserAccount(0, "Owner"),
            UserAccount(996, "MultiApp"),
            UserAccount(997, "MultiApp"),
            UserAccount(998, "MultiApp"),
            UserAccount(999, "MultiApp")
        ))
        assertEquals(mapOf(996 to "分身1", 997 to "分身2", 998 to "分身3", 999 to "分身4"), multiTags)
        assertEquals(mapOf(999 to "分身"), AppRef.buildUserTags(listOf(UserAccount(0, "Owner"), UserAccount(999, "MultiApp"))))

        // 三星安全資料夾與雙重訊息
        assertTrue(AppRef.isSecureFolder(150, "Secure Folder"))
        assertTrue(AppRef.isSecureFolder(150, ""))
        assertTrue(AppRef.isSecureFolder(151, "安全資料夾"))
        assertTrue(AppRef.isSecureFolder(152, "安全空間"))
        assertTrue(AppRef.isSecureFolder(153, "보안 폴더"))
        assertTrue(AppRef.isSecureFolder(154, "Knox Workspace"))
        assertFalse(AppRef.isSecureFolder(0, "Owner"))
        assertFalse(AppRef.isSecureFolder(999, "MultiApp"))
        assertEquals("安全", AppRef.userTag(150, "Secure Folder"))
        assertEquals("安全", AppRef.userTag(151, "安全資料夾"))
        assertEquals("分身", AppRef.userTag(95, "Dual Messenger"))
        assertEquals(
            mapOf(95 to "分身", 150 to "安全"),
            AppRef.buildUserTags(listOf(UserAccount(0, "Owner"), UserAccount(95, "Dual Messenger"), UserAccount(150, "Secure Folder")))
        )
        assertEquals(
            mapOf(150 to "安全1", 151 to "安全2"),
            AppRef.buildUserTags(listOf(UserAccount(0, "Owner"), UserAccount(150, "Secure Folder"), UserAccount(151, "安全空間")))
        )
        assertEquals(
            "java.lang.SecurityException: Shell does not have permission to access user 150",
            UserParser.extractError("Exception occurred while executing 'list':\njava.lang.SecurityException: Shell does not have permission to access user 150\n  at android.os.Parcel")
        )
        assertNull(UserParser.extractError("package:com.example.app\n"))
        assertTrue(AppRef.isLockScreenPkg("com.nianticlabs.monsterhunter", "com.samsung.knox.securefolder"))
        assertTrue(AppRef.isLockScreenPkg("com.nianticlabs.monsterhunter", "com.samsung.android.biometrics.app.setting"))
        assertTrue(AppRef.isLockScreenPkg("com.nianticlabs.monsterhunter", "com.android.settings"))
        assertFalse(AppRef.isLockScreenPkg("com.nianticlabs.monsterhunter", "com.nianticlabs.monsterhunter"))
        assertFalse(AppRef.isLockScreenPkg("com.nianticlabs.monsterhunter", "com.zui.resolver"))
        assertFalse(AppRef.isLockScreenPkg("com.samsung.knox.securefolder", "com.samsung.knox.securefolder"))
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
        val a = listOf(
            Group("報價組", listOf("jp.naver.line.android", "!com.google.android.apps.maps"), "grid"),
            Group("追劇", listOf("a.b"), "columns"),
            Group("舊組", listOf("c.d"))
        )
        assertEquals(a, GroupText.read(GroupText.write(a)))
        assertEquals(emptyList<Group>(), GroupText.read(""))
        assertEquals("a b", GroupText.clean(" a\t\nb "))
        // 舊版格式沒有第三欄佈局，讀取應保持相容（layout=null）；無效佈局字串亦忽略
        assertEquals(listOf(Group("舊", listOf("x.y"), null)), GroupText.read("舊\tx.y"))
        assertEquals(listOf(Group("壞", listOf("x.y"), null)), GroupText.read("壞\tx.y\tunknown"))
        val b = GroupText.put(a, Group("報價組", listOf("x.y"), "side"))
        assertEquals(listOf("報價組", "追劇", "舊組"), b.map { it.name })
        assertEquals(listOf("x.y"), b[0].apps)
        assertEquals("side", b[0].layout)
        assertEquals(4, GroupText.put(a, Group("新", listOf("e.f"), "top")).size)
        // 保留空格佔位符，避免關閉某一格後重開群組時位置遞補
        val sparse = listOf(Group("固定格", listOf("com.a", AppRef.EMPTY, "com.a@901", "com.a@902"), "grid"))
        assertEquals(sparse, GroupText.read(GroupText.write(sparse)))
        assertEquals(emptyList<Group>(), GroupText.read("全空\t_,_\tgrid"))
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

    @Test fun layoutModeRoundTrip() {
        for (m in LayoutMode.entries) {
            assertEquals(m, LayoutMode.fromId(m.id))
        }
        assertEquals(LayoutMode.SIDE, LayoutMode.fromId(null, true))
        assertEquals(LayoutMode.TOP, LayoutMode.fromId(null, false))
        assertEquals(LayoutMode.SIDE, LayoutMode.fromId("unknown", true))
        assertFalse(LayoutMode.SIDE.equal)
        assertFalse(LayoutMode.TOP.equal)
        assertTrue(LayoutMode.STACK.equal)
        assertTrue(LayoutMode.GRID.equal)
        assertTrue(LayoutMode.COLUMNS.equal)
        assertEquals(2, LayoutMode.STACK.maxPanes)
        assertEquals(4, LayoutMode.GRID.maxPanes)
        assertEquals(4, LayoutMode.COLUMNS.maxPanes)
        assertEquals(5, LayoutMode.SIDE.maxPanes)
        assertEquals(listOf(Group("手機雙開", listOf("a.b", "a.b@900"), "stack")),
            GroupText.read(GroupText.write(listOf(Group("手機雙開", listOf("a.b", "a.b@900"), "stack")))))
    }

    @Test fun gridAndColumnsFitEqually() {
        val gap = 16; val bar = 48
        for (area in listOf(Box(0, 60, 2560, 1480), Box(0, 60, 1600, 2440), Box(0, 80, 1080, 2300))) {
            for (mode in listOf(LayoutMode.STACK, LayoutMode.GRID, LayoutMode.COLUMNS)) {
                val p = Plan(area, true, gap, bar, Plan.DEFAULT, mode.maxPanes - 1, 0f, mode)
                assertEquals(1f, p.scale, 0f)
                assertEquals(0, p.maxScroll)
                assertEquals(0f, p.scroll, 0f)
                val all = listOf(p.main) + p.slots
                assertEquals(mode.maxPanes, all.size)
                val w0 = all[0].w; val h0 = all[0].h
                all.forEachIndexed { i, b ->
                    assertEquals("$mode[$i] w", w0, b.w)
                    assertEquals("$mode[$i] h", h0, b.h)
                    assertTrue("$mode[$i] $b 超出 $area", b.l >= area.l && b.t - bar >= area.t && b.r <= area.r && b.b <= area.b)
                    assertEquals(b, p.paneBox(i))
                    assertEquals(i, p.hit(b.l + 5f, b.t + 5f))
                }
                for (i in all.indices) for (j in i + 1 until all.size) {
                    val bi = all[i].let { Box(it.l, it.t - bar, it.r, it.b) }
                    val bj = all[j].let { Box(it.l, it.t - bar, it.r, it.b) }
                    assertFalse("$mode $bi 與 $bj 重疊", overlap(bi, bj))
                }
                when (mode) {
                    LayoutMode.STACK -> {
                        // 2X1：上下兩格同寬同左、下格在上格下方
                        assertEquals(all[0].l, all[1].l)
                        assertEquals(all[0].r, all[1].r)
                        assertTrue(all[1].t > all[0].b)
                    }
                    LayoutMode.GRID -> {
                        // 田字型：上排同高、下排同高、左列同寬、右列同寬
                        assertEquals(all[0].t, all[1].t)
                        assertEquals(all[2].t, all[3].t)
                        assertEquals(all[0].l, all[2].l)
                        assertEquals(all[1].l, all[3].l)
                        assertTrue(all[2].t > all[0].b)
                    }
                    else -> {
                        // 皿字型：四直排同頂同底，由左至右排列
                        assertEquals(all[0].t, all[1].t)
                        assertEquals(all[1].t, all[2].t)
                        assertEquals(all[2].t, all[3].t)
                        assertTrue(all[0].r < all[1].l && all[1].r < all[2].l && all[2].r < all[3].l)
                    }
                }
            }
        }
        // bar=0 無標題欄模式：所有模式皆外緣 0px 無邊框、只保留中央細縫、無重疊
        for (area in listOf(Box(0, 0, 2560, 1480), Box(0, 0, 1600, 2440))) {
            for (mode in LayoutMode.entries) {
                val p = Plan(area, mode != LayoutMode.TOP, 4, 0, Plan.DEFAULT, 3, 0f, mode)
                val all = listOf(p.main) + p.slots
                all.forEach { b ->
                    assertTrue("$mode $b 超出 $area", b.l >= area.l && b.t >= area.t && b.r <= area.r && b.b <= area.b)
                }
                for (i in all.indices) for (j in i + 1 until all.size) {
                    assertFalse("$mode ${all[i]} 與 ${all[j]} 重疊", overlap(all[i], all[j]))
                }
                if (mode.equal) {
                    assertEquals("$mode left edge", area.l, all.minOf { it.l })
                    assertEquals("$mode top edge", area.t, all.minOf { it.t })
                    assertEquals("$mode right edge", area.r, all.maxOf { it.r })
                    assertEquals("$mode bottom edge", area.b, all.maxOf { it.b })
                }
            }
        }
    }

    @Test fun touchStreamRemapsAndSanitizesMultiTouch() {
        val s = TouchStream()
        // 模擬 Android FLAG_SPLIT_TOUCH 把第二指（rawId=1）分派到另一個視窗
        val d1 = s.feed(0, 0, 100L, intArrayOf(1))
        assertEquals(1, d1.size)
        assertEquals(0, d1[0].action) // ACTION_DOWN
        assertEquals(100L, d1[0].downTime)
        assertArrayEquals(intArrayOf(0), d1[0].ids) // local ID 從 0 開始

        // 同一視窗內再放下第二指（rawId=5）
        val d2 = s.feed(5, 1, 120L, intArrayOf(1, 5))
        assertEquals(1, d2.size)
        assertEquals(5 or (1 shl 8), d2[0].action) // ACTION_POINTER_DOWN index 1
        assertEquals(100L, d2[0].downTime)
        assertArrayEquals(intArrayOf(0, 1), d2[0].ids)

        // 雙指移動
        val mv = s.feed(2, 0, 140L, intArrayOf(1, 5))
        assertEquals(1, mv.size)
        assertEquals(2, mv[0].action) // ACTION_MOVE
        assertArrayEquals(intArrayOf(0, 1), mv[0].ids)

        // 第一指（rawId=1, index=0）先抬起 -> local ACTION_POINTER_UP index 0
        val u1 = s.feed(6, 0, 160L, intArrayOf(1, 5))
        assertEquals(1, u1.size)
        assertEquals(6 or (0 shl 8), u1[0].action)
        assertArrayEquals(intArrayOf(0, 1), u1[0].ids)
        assertEquals(1, s.activeCount())

        // 最後一指（rawId=5）抬起 -> ACTION_UP
        val u2 = s.feed(1, 0, 180L, intArrayOf(5))
        assertEquals(1, u2.size)
        assertEquals(1, u2[0].action)
        assertArrayEquals(intArrayOf(1), u2[0].ids)
        assertEquals(0, s.activeCount())

        // 異常恢復：殘留手指時收到新的 ACTION_DOWN，應先補送 ACTION_CANCEL
        s.feed(0, 0, 200L, intArrayOf(2))
        val recover = s.feed(0, 0, 250L, intArrayOf(3))
        assertEquals(2, recover.size)
        assertEquals(3, recover[0].action) // ACTION_CANCEL
        assertTrue(recover[0].useLastCoords)
        assertEquals(0, recover[1].action) // ACTION_DOWN
        assertArrayEquals(intArrayOf(0), recover[1].ids)
        assertEquals(250L, recover[1].downTime)
    }

    @Test fun touchStreamHandlesPointerDownFirstAndSinglePointerUp() {
        val s = TouchStream()
        // 沒收到 DOWN 直接收到 POINTER_DOWN -> 正規化成 DOWN
        val d = s.feed(5, 0, 50L, intArrayOf(7))
        assertEquals(1, d.size)
        assertEquals(0, d[0].action)
        assertArrayEquals(intArrayOf(0), d[0].ids)

        // 只剩一指卻收到 POINTER_UP -> 正規化成 UP
        val u = s.feed(6, 0, 70L, intArrayOf(7))
        assertEquals(1, u.size)
        assertEquals(1, u[0].action)
        assertEquals(0, s.activeCount())

        // 空狀態 MOVE 不產生事件
        assertTrue(s.feed(2, 0, 90L, intArrayOf(7)).isEmpty())
    }

    @Test fun updateParserParsesAndComparesReleases() {
        assertEquals("0.4.12", UpdateParser.normalizeVersion("v0.4.12-b5"))
        assertEquals("1.2.3", UpdateParser.normalizeVersion(" V1.2.3 "))
        assertTrue(UpdateParser.isNewer("v0.4.12-b1", "0.4.11"))
        assertTrue(UpdateParser.isNewer("0.5", "0.4.11"))
        assertTrue(UpdateParser.isNewer("1.0.0", "0.9.9"))
        assertFalse(UpdateParser.isNewer("v0.4.11-b9", "0.4.11"))
        assertFalse(UpdateParser.isNewer("0.4.10", "0.4.11"))
        assertFalse(UpdateParser.isNewer("invalid", "0.4.11"))

        val json = """
        {
          "tag_name": "v0.4.12-b4",
          "name": "FiveApp v0.4.12\uff08build 4\uff09",
          "draft": false,
          "prerelease": false,
          "html_url": "https://github.com/czh00/FiveApp/releases/tag/v0.4.12-b4",
          "body": "Line 1\nLine \"2\"",
          "assets": [
            { "name": "notes.txt", "browser_download_url": "https://example.com/notes.txt" },
            { "name": "FiveApp.apk", "browser_download_url": "https://github.com/czh00/FiveApp/releases/download/v0.4.12-b4/FiveApp.apk" }
          ]
        }
        """.trimIndent()
        val info = UpdateParser.parseJson(json)!!
        assertEquals("v0.4.12-b4", info.tag)
        assertEquals("0.4.12", info.version)
        assertEquals("FiveApp v0.4.12（build 4）", info.name)
        assertEquals("Line 1\nLine \"2\"", info.body)
        assertEquals("https://github.com/czh00/FiveApp/releases/tag/v0.4.12-b4", info.pageUrl)
        assertEquals("https://github.com/czh00/FiveApp/releases/download/v0.4.12-b4/FiveApp.apk", info.apkUrl)

        // 草稿或壞掉的 JSON 回傳 null
        assertNull(UpdateParser.parseJson("""{"tag_name":"v0.5.0","draft":true}"""))
        assertNull(UpdateParser.parseJson("{broken"))
        assertNull(UpdateParser.parseJson("""{"name":"no tag"}"""))

        // pm install 輸出解析
        assertNull(UpdateParser.formatInstallError("Success"))
        assertNull(UpdateParser.formatInstallError("Performing Streamed Install\nSuccess\n"))
        assertTrue(UpdateParser.formatInstallError("Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE: signatures do not match]")!!.contains("簽章"))
        assertTrue(UpdateParser.formatInstallError("Failure [INSTALL_FAILED_INSUFFICIENT_STORAGE]")!!.contains("空間不足"))
        assertTrue(UpdateParser.formatInstallError("Failure [INSTALL_FAILED_CUSTOM: boom]")!!.contains("INSTALL_FAILED_CUSTOM"))
        assertNotNull(UpdateParser.formatInstallError(""))
    }
}

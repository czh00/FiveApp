package tw.local.workbench

/** 設定精靈現在看到的狀況。null 表示這台平板不讓查，就請使用者自己確認。 */
data class SetupState(
    val installed: Boolean,      // 有裝 Shizuku（原版或 Next）
    val next: Boolean,           // 裝的是 Next
    val needReboot: Boolean,     // 剛從原版換成 Next，還沒重新開機
    val running: Boolean,        // Shizuku 已啟動
    val granted: Boolean,        // 已授權給平板工作台
    val developer: Boolean?,     // 開發人員選項
    val wireless: Boolean?,      // 無線偵錯
    val overlay: Boolean,        // 懸浮窗
    val enabled: Boolean         // 手勢已打開
)

enum class Step { INSTALL, REBOOT, DEVELOPER, WIRELESS, START, GRANT, OVERLAY, ENABLE, DONE }

/** 純計算，不碰 Android，方便自動測試。 */
object Setup {
    /** 使用者看到的步驟；重開機是臨時插進來的，不算一步 */
    val shown = listOf(Step.INSTALL, Step.DEVELOPER, Step.WIRELESS, Step.START, Step.GRANT, Step.OVERLAY, Step.ENABLE)

    /**
     * 現在該做哪一步。Shizuku 已經在跑的話，怎麼啟動的都不重要，不必再檢查開發人員選項。
     * passed 是使用者按「我做好了」跳過的步驟，只有查不到狀況時才會出現那顆按鈕。
     */
    fun now(s: SetupState, passed: Set<Step> = emptySet()): Step = when {
        s.needReboot && !s.granted -> Step.REBOOT
        !s.installed -> Step.INSTALL
        !s.running && s.developer != true && !(s.developer == null && Step.DEVELOPER in passed) -> Step.DEVELOPER
        !s.running && s.wireless != true && !(s.wireless == null && Step.WIRELESS in passed) -> Step.WIRELESS
        !s.running -> Step.START
        !s.granted -> Step.GRANT
        !s.overlay -> Step.OVERLAY
        !s.enabled -> Step.ENABLE
        else -> Step.DONE
    }

    /** 第幾步，從 1 開始 */
    fun number(s: Step): Int = when (s) {
        Step.REBOOT -> 1
        Step.DONE -> shown.size
        else -> shown.indexOf(s) + 1
    }
}

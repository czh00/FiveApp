# 平板工作台

在任何 App 裡從右下角往內滑，目前的 App 就縮成主視窗，旁邊一排等比例縮小、會動的小窗，點一下就換位。免 Root，需要 [Shizuku Next](https://github.com/rushiranpise/Shizuku-Next/releases/latest)（原版 Shizuku 也能用，但不會開機自動啟動）。

- 下載：<https://github.com/steve19860004/tablet-workbench/releases/latest/download/TabletWorkbench.apk>
- 圖文教學：<https://steve19860004.github.io/timeline-macrodroid-guide/workbench.html>
- 目標機種：聯想 Legion Tab 8.8 吋第三代（TB321FU，ZUI 17.5／Android 16）

| 動作 | 怎麼做 |
| --- | --- |
| 打開 | 右下角小圓弧往內滑 |
| 換位 | 點小窗 |
| 加 App | 點 ＋，可以打字搜尋 |
| 調整大小 | 拖主視窗和小窗中間那條線，點兩下恢復 |
| 小窗播放、暫停 | 點小窗右下角的按鈕 |
| 不換位操作小窗 | 長按小窗 → 放大操作 |
| 跨視窗貼上 | 複製後，把黃色標籤拖到要貼的視窗 |
| 移除 | 小窗往左滑 |
| 排順序、固定 | 長按小窗 |
| 工作組 | 「•••」→「工作組」，存起來之後一按全開，也能放到桌面 |
| 兩個影片一起播 | 按主視窗上面的 •••，打開「可以同時播放」（整台平板有效） |
| 回到全螢幕 | 從主視窗右下角往外滑 |

## 已知限制

- 禁止截圖的 App（銀行、Netflix 等）放進來可能是黑畫面。
- 「設定」「檔案」會藏起一般懸浮窗。要在裡面用手勢，請在設定頁打開「「設定」「檔案」裡也能滑」（用無障礙服務放小圓弧，不讀取畫面）。
- 跨視窗貼上是「複製後拖標籤」，不能直接拖圖片；圖片能不能貼要看對方 App 支不支援。
- 小窗越多，能放大的程度越小；4 個小窗時幾乎就是預設大小。

## 更新紀錄

- 2026-12-27　0.4.0：可以拖動調整大小；小窗直接播放／暫停；小窗放大操作；「設定」「檔案」裡也能滑；複製後拖標籤跨視窗貼上；加上支持開發與回報入口。
- 2026-12-27　0.3.0：新增工作組（可放桌面捷徑）；重開機後自動恢復手勢，Shizuku 沒啟動會通知；改用 Shizuku Next。
- 2026-12-26　0.2.2：修正換位後點輸入框鍵盤常常不出來；新增「可以同時播放」開關，兩個 App 的影片不會互相暫停；快速外滑也能退出；新增影片停止紀錄，方便回報。
- 2026-12-25　0.2.1：加入 App 時可以打字搜尋；「•••」選單多了「加入 App」；快速左滑移除更準。
- 2026-12-25　0.2.0：整個重做。改用右下角內滑手勢、等比例即時小窗、換位動畫、＋加入、左滑移除、長按排序與固定、外滑退出。
- 2026-12-25　0.1.0：測試版。

## ☕ 支持開發・回報問題

永久免費、不鎖功能。覺得好用歡迎[請我喝杯咖啡](https://steve19860004.github.io/timeline-macrodroid-guide/support.html?app=workbench)；遇到問題可以[回報 bug](https://github.com/steve19860004/tablet-workbench/issues/new?template=bug.yml)，也歡迎[提功能建議](https://github.com/steve19860004/tablet-workbench/issues/new?template=feature.yml)。

本專案為獨立製作，與 vivo／iQOO、聯想無關。授權：GPLv3。

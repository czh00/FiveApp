# FiveApp

基於 [steve19860004/tablet-workbench](https://github.com/steve19860004/tablet-workbench) 修改的多視窗工作台（套件 ID：`tw.local.fiveapp`，可與原版共存安裝）。免 Root，需要 [Shizuku Next](https://github.com/rushiranpise/Shizuku-Next/releases/latest)（或原版 Shizuku）。

- 下載：<https://github.com/czh00/FiveApp/releases/latest>
- 原專案：<https://github.com/steve19860004/tablet-workbench>

## 主要新增與修改

- **均分佈局 `2X1`、`2X2` 與 `1X4`**：上下雙格均分（適合手機）／四格均分／四直排均分，無小視窗、外緣 0px 貼邊、極細中央分隔線。
- **跨視窗多重觸控**：每個視窗獨立 `Glass`（`FLAG_SPLIT_TOUCH`）+ `TouchStream` 正規化 `pointerId`，並啟用 `VIRTUAL_DISPLAY_FLAG_OWN_FOCUS`，支援多指同時操作不同視窗與單窗多指手勢。
- **最大化視野**：執行時自動隱藏狀態列（直向／橫向上緣 0px 滿版），移除各 App 標題欄，僅於左上角疊加半透明 `•••` 選單按鈕。
- **焦點指示與原位替換**：目前焦點視窗（`•••`「移除這個視窗」的對象）上緣中央顯示綠點；滿 4 格時再加入 App 會原位替換綠點格。
- **固定格位不遞補**：均分模式移除某一格視窗後其他視窗位置保持不變，原格顯示 `＋` 按鈕；工作組支援記錄佈局與空格位置（`_` 佔位符）。
- **多使用者／應用分身多開支援**：支援掃描並啟動其他使用者（如 ZUI／ZUXOS 應用分身 `900`、`901`、`902`、`903`、三星 Dual Messenger `95` 及安全資料夾 `150`），清單顯示「分身1～分身4」／「安全」徽章，整合 `LauncherApps`、`queryIntentActivitiesAsUser` 與多路徑啟動及診斷紀錄。使用三星安全資料夾時，請先在主畫面解鎖（建議設為只解鎖一次），之後即可在視窗內執行；未解鎖時虛擬視窗無法顯示解鎖畫面，App 會自動偵測並提示前往解鎖。
- **穩定性改進**：本體與分身啟動策略分離、解鎖後自動喚醒重繪、Shizuku `RemoteService` 版本自動檢查與重綁、建立虛擬螢幕防撞與自動重試、退背景自動暫停虛擬螢幕與 `DeathRecipient` 自動釋放。
- **自動更新偵測與安裝**：自動檢查 `czh00/FiveApp` GitHub Releases 新版本（預設每 6 小時最多檢查一次），按下「下載並安裝」即可自動下載 APK 並透過 Shizuku（ADB `pm install -r -t`）覆蓋安裝與重啟。

## 建置方式

```bash
gradle :app:testReleaseUnitTest :app:assembleRelease --no-daemon --stacktrace
```

輸出位於 `app/build/outputs/apk/release/app-release.apk`。

## 授權

本專案延續原專案授權：**GPLv3**（詳見 [LICENSE](LICENSE)）。

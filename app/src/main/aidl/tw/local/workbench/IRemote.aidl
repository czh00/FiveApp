package tw.local.workbench;

import android.os.ParcelFileDescriptor;
import android.view.MotionEvent;
import android.view.Surface;
import tw.local.workbench.ICallback;

/** 在 Shizuku（shell 身分）裡執行的幫手。 */
interface IRemote {
    int create(in Surface surface, int w, int h, int dpi) = 1;
    void resize(int displayId, int w, int h, int dpi) = 2;
    void release(int displayId) = 3;
    oneway void touch(int displayId, in MotionEvent e) = 4;
    oneway void key(int displayId, int code) = 5;
    String exec(String cmd) = 6;
    void front(int taskId) = 7;
    void focus(int taskId) = 8;
    void park(int displayId) = 9;
    String report() = 10;
    oneway void focusDisplay(int displayId) = 11;
    /** 0 成功、1 要重開機才生效、-1 失敗 */
    int setMultiAudio(boolean on) = 12;
    void callback(ICallback cb) = 13;
    /** 每個 App 的播放狀態，例如 a.b=1,c.d=0（1 正在播） */
    String media() = 15;
    void toggleMedia(String pkg) = 16;
    /** 貼到指定的螢幕；x 小於 0 表示貼在目前的游標 */
    oneway void paste(int displayId, float x, float y) = 17;
    /** 目前所有工作，一行一個：編號,套件,螢幕,看不看得到,種類,使用者ID */
    String tasks() = 18;
    /** 其他使用者（分身／雙開／工作設定檔）的可啟動 App，一行一個：userId\tuserName\tpkg\tcomponent\tlabel */
    String userApps() = 19;
    /** 優先用 LauncherApps.startMainActivity（模擬桌面啟動，嘗試繞過 ZUI com.zui.resolver），失敗時回傳錯誤原因 */
    String startMain(String pkg, String component, int userId, int displayId) = 20;
    /** 取得 ZUI/ZUXOS 分身與 resolver 診斷資訊 */
    String zuiProbe() = 21;
    /** 回傳幫手版本號，供 App 確認 Shizuku 是否載入新版 RemoteService */
    int serviceVersion() = 22;
    /** 重新接上暫停中的虛擬螢幕畫面 */
    void attach(int displayId, in Surface surface) = 23;
    /** 釋放所有虛擬螢幕，防止背景殘留導致無法待機 */
    void releaseAll() = 24;
    /** 目前仍存活的虛擬螢幕數量 */
    int displayCount() = 25;
    /** 其他使用者（分身／安全資料夾）掃描診斷資訊 */
    String userDiag() = 26;
    /** 透過 Shizuku（shell/ADB 身分）安裝 APK，回傳 "OK" 或 "ERR:..." */
    String installApk(in ParcelFileDescriptor apk, long size, String pkg, String launchActivity) = 27;
    /** 檢查指定使用者（如三星安全資料夾 user 150）是否處於鎖定／未啟動／靜音模式 */
    boolean isUserLocked(int userId) = 28;
    void destroy() = 16777114;
}

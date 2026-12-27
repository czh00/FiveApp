package tw.local.workbench;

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
    /** 目前所有工作，一行一個：編號,套件,螢幕,看不看得到,種類 */
    String tasks() = 18;
    void destroy() = 16777114;
}

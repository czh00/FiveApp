package tw.local.workbench;

/** Shizuku 那邊通知 App。 */
interface ICallback {
    /** 使用者複製了東西；只傳種類，不傳內容 */
    oneway void copied(String mime);
}

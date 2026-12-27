# 0.4.1：設定精靈每一步、4 個小窗拉大與捲動
exec(open('ci/test.py').read().split("\nsh('settings put secure")[0])
N='moe.shizuku.privileged.api'; P='tw.local.workbench'; V='tw.local.player'; M='com.google.android.apps.maps'
def ad(*a): print('adb',a[0],a[-1],subprocess.run(['adb',*a],capture_output=True,text=True).stdout.strip()[-60:])
def log(pat):
    o=subprocess.run(['adb','logcat','-d','-s','Workbench:V'],capture_output=True,text=True).stdout.splitlines(); return [k for k in (l.split('Workbench: ')[-1] for l in o) if re.search(pat,k)]
def texts():
    sh('rm -f /sdcard/w.xml; uiautomator dump --windows /sdcard/w.xml'); x=sh('cat /sdcard/w.xml'); return list(dict.fromkeys(re.findall(r'(?:text|content-desc)="([^"]+)"',x)))
def look(want,name):
    sh('input keyevent 3'); time.sleep(1.5); sh(f'am start -n {P}/.MainActivity'); time.sleep(4); g=(log(r'^setup ') or ['?'])[-1]
    print('✅' if g.split()[1:2]==[want] else '❌','精靈 要',want,'得到',g,flush=True); shot('w_'+name)
def start(): print(subprocess.run(['bash','startsz.sh'],capture_output=True,text=True).stdout[-120:])
sh('settings put system screen_off_timeout 1800000'); sh('settings put secure show_ime_with_hard_keyboard 0')
sh('pkill -f shizuku_server'); ad('uninstall',P); ad('uninstall',N); time.sleep(2); ad('install','app.apk'); sh(f'pm grant {P} android.permission.POST_NOTIFICATIONS')
look('INSTALL','1install')
ad('install','ShizukuOld.apk'); look('DEVELOPER','old'); ad('uninstall',N); ad('install','Shizuku.apk'); look('REBOOT','reboot')
b=int(sh('settings get global boot_count').strip() or 1); sh(f'settings put global boot_count {b+1}')
sh('settings put global development_settings_enabled 0'); look('DEVELOPER','2dev'); sh('settings put global development_settings_enabled 1')
look('WIRELESS','3wifi'); sh('settings put global adb_wifi_enabled 1'); time.sleep(1); print('無線偵錯',sh('settings get global adb_wifi_enabled').strip()); tap('Always allow on this network'); time.sleep(1); tap('Allow'); time.sleep(3); print('無線偵錯',sh('settings get global adb_wifi_enabled').strip()); look('START','4start')
start(); look('GRANT','5grant'); tap('授權'); time.sleep(5); shot('w_5dialog'); t=texts()
for n in ('Allow all the time','Always allow','一律允許','Allow always'):
    if n in t: tap(n); break
time.sleep(4); look('OVERLAY','6overlay'); tap('去開啟'); time.sleep(4); shot('w_6settings'); sh(f'appops set {P} SYSTEM_ALERT_WINDOW allow')
look('ENABLE','7enable'); tap('啟用工作台'); time.sleep(3); print(log('^setup ')[-1:]); shot('w_8done'); tap('完成'); time.sleep(2); shot('w_9main')
print('===== 4 個小窗')
for p in (S2,V,K,C): sh('monkey -p %s -c android.intent.category.LAUNCHER 1'%p); time.sleep(8)
x,y=corner(); swipe(x,y,x-300,y-200); time.sleep(20); order('打開')
for q in ('messages','maps','messages','maps'):
    if len([k for k in lay() if '.' in k])>=5: break
    if 'plus' in lay():
        ptap('plus'); time.sleep(4); sh('input -d 0 tap 1280 257'); time.sleep(2); sh('input keyboard -d 0 text '+q); time.sleep(3); sh('input keyboard -d 0 keyevent 66'); time.sleep(9); order('加 '+q); sh('input -d 0 tap 60 1590'); time.sleep(3)
shot('r_four'); print('螢幕',log('refresh'),log('tasks:'))
def small(): return {k:v for k,v in lay().items() if '.' in k and v[0]<100}
def drag(to):
    b=box('拖動調整大小')
    if not b: return
    g=mid(b); sh(f'input -d 0 swipe {g[0]} {g[1]} {to} {g[1]} 700'); time.sleep(6); order('拖到 %d'%to); print(log('^ratio')[-1:])
w0=[v[2]-v[0] for v in small().values()]; drag(820); w1=[v[2]-v[0] for v in small().values()]
print('✅' if len(w0)==4 and w1 and w1[0]>w0[0]*1.3 else '❌','4 個小窗拉大',w0,'→',w1); shot('r_big')
sh('input -d 0 swipe 300 1300 300 500 500'); time.sleep(3); sh('input -d 0 swipe 300 1300 300 500 500'); time.sleep(3); order('捲動後'); print(log('^scroll')); s=small(); last=max(v[3] for v in s.values()); first=min(v[1] for v in s.values())
print('✅' if last<=1600 and first<0 else '❌','捲到底看得到最後一個',first,last); shot('r_scrolled')
k=max(s,key=lambda q:s[q][3]); ptap(k); time.sleep(4); print('✅' if list(lay())[0]==k else '❌','點捲出來的小窗能換位'); shot('r_swapped')
sh('input -d 0 swipe 300 500 300 1400 400'); time.sleep(3); print(log('^scroll')[-1:]); k=[q for q in small()][1]; X,Y=mid(lay()[k]); sh(f'input -d 0 swipe {X} {Y} {X-300} {Y} 150'); time.sleep(4); print('✅' if k not in lay() else '❌','左滑還能移除',k); shot('r_removed')
b=box('拖動調整大小'); g=mid(b); sh(f'input -d 0 tap {g[0]} {g[1]}; input -d 0 tap {g[0]} {g[1]}'); time.sleep(4); order('恢復'); print(log('^ratio')[-1:]); shot('r_reset')
b=[v for v in lay().values() if len(v)==4 and v[2]>2000][0]; sh(f'input -d 0 swipe {b[2]-20} {b[3]-20} 2558 1598 200'); shot('r_exit1'); shot('r_exit2'); time.sleep(5); shot('r_exit3'); print('拍畫面失敗',log('^snap')); print('退出',log('^exit')[-1:],[l.strip()[:120] for l in sh('dumpsys window displays').splitlines() if 'mCurrentFocus' in l][:1]); tasks('退出後')
print('=== 錯誤',log(r'stall|tasks:|media:|bind')[:8])

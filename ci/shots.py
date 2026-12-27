# 拍介紹頁用的中文畫面（只在模擬平板上跑）
exec(open('ci/test.py').read().split("\nsh('settings put secure")[0])
M='com.google.android.apps.maps'; W='com.android.chrome'
SITE='https://steve19860004.github.io/timeline-macrodroid-guide/'
def su(c): return subprocess.run(['adb','shell','su','0','sh','-c',"'"+c+"'"],capture_output=True,text=True).stdout
def has(*t):
    sh('rm -f /sdcard/w.xml; uiautomator dump --windows /sdcard/w.xml'); x=sh('cat /sdcard/w.xml'); m=re.search(r'<display id="0".*?</display>',x,re.S); x=m.group(0) if m else x
    for k in t:
        n=[a for a in re.findall(r'<node[^>]*>',x) if f'text="{k}"' in a or f'content-desc="{k}"' in a]
        if n:
            X,Y=mid(list(map(int,re.search(r'bounds="\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]"',n[-1]).groups()))); print('關掉',k); sh(f'input -d 0 tap {X} {Y}'); time.sleep(4); return True
    print('畫面文字',sorted(set(re.findall(r'(?:text|content-desc)="([^"]+)"',x)))[:30]); return False
raw=shot; on=[False]
def shot(n):
    if on[0]: clean()
    raw(n)
def anr():
    o=sh('dumpsys dropbox --print data_app_anr'); i=o.find('tw.local.workbench')
    if i<0: print('ANR 沒有'); return
    print('ANR 標頭',o[i-200:i+700].replace('\n',' / ')[:900])
    j=o.find('"main" prio',i); print('ANR 主執行緒'); print('\n'.join(o[j:].splitlines()[:45]))
    for t in re.findall(r'"(RenderThread|pool-1-thread-1)" [^\n]*\n(?:[^\n]+\n){0,16}',o[i:])[:0]: print(t)
    k=o.find('CPU usage',i); print('\n'.join(o[k:].splitlines()[:14]))
def closebox(): sh('input -d 0 tap 100 1300'); time.sleep(2.5)
for p in ('tw.local.player','tw.local.player2'): sh('pm uninstall '+p)
print('剩下的測試 App',sh('pm list packages tw.local'))
def bar(t): ptap('bar'); time.sleep(2); tap(t); time.sleep(2.5)
sh('settings put secure show_ime_with_hard_keyboard 1'); sh('settings put system screen_off_timeout 1800000'); sh('cmd alarm set-timezone Asia/Taipei')
for i,n in enumerate(['王先生 客廳保養','林老闆 店面移機','陳小姐 新機安裝','張太太 臥室不冷','李先生 室外機異音','吳小姐 漏水檢查','黃先生 報價待回覆'],1):
    sh('content insert --uri content://com.android.contacts/raw_contacts --bind account_type:n: --bind account_name:n:')
    ids=re.findall(r'_id=(\d+)',sh('content query --uri content://com.android.contacts/raw_contacts --projection _id'))
    if ids: sh(f"content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:{ids[-1]} --bind mimetype:s:vnd.android.cursor.item/name --bind data1:s:'{n}'")
sh("echo 'chrome --disable-fre --no-default-browser-check --no-first-run' > /data/local/tmp/chrome-command-line"); sh('am set-debug-app --persistent com.android.chrome')
skip=('略過','跳過','不用了，謝謝','不用了','不允許','暫時不要','關閉','知道了','我知道了','使用但不登入帳戶','不使用帳戶繼續','稍後再說')
def show(t):
    for _ in range(3):
        if not has(*skip): break
    shot(t)
sh('monkey -p %s -c android.intent.category.LAUNCHER 1'%C); time.sleep(9); show('raw_contacts')
sh('monkey -p %s -c android.intent.category.LAUNCHER 1'%K); time.sleep(8); show('raw_clock')
sh('monkey -p %s -c android.intent.category.LAUNCHER 1'%M); time.sleep(15); show('raw_maps0')
sh("am start -a android.intent.action.VIEW -d 'geo:25.0478,121.5170?z=15' -p "+M); time.sleep(14); has(*skip); sh('input swipe 600 1145 600 1580 300'); time.sleep(4); shot('raw_maps')
sh(f"am start -a android.intent.action.VIEW -d '{SITE}aircon.html' -p "+W); time.sleep(16); show('raw_chrome')
sh('am start -n tw.local.workbench/.MainActivity'); time.sleep(5); tap('啟用工作台'); time.sleep(2); tap('完成'); time.sleep(3); tap('設定裡也能滑'); time.sleep(3); shot('a_settings')
for p in (C,K,M,W): sh('monkey -p %s -c android.intent.category.LAUNCHER 1'%p); time.sleep(8)
demo=lambda *a:[sh('am broadcast -a com.android.systemui.demo '+k) for k in a]
sh('settings put global sysui_demo_allowed 1')
def clean(): demo('-e command enter','-e command clock -e hhmm '+sh('date +%H%M').strip(),'-e command notifications -e visible false','-e command battery -e level 100 -e plugged false','-e command network -e wifi show -e level 4 -e fully true','-e command network -e mobile hide'); time.sleep(2)
on[0]=True; shot('b_full')
x,y=corner(); swipe(x,y,x-300,y-200); time.sleep(35); order('打開'); shot('c_open'); anr(); has('等候')
ptap('bar'); time.sleep(2); shot('d_menu'); closebox()
b=box('拖動調整大小')
if b:
    gx,gy=mid(b); sh(f'input -d 0 motionevent DOWN {gx} {gy}')
    for k in range(1,9): sh(f'input -d 0 motionevent MOVE {gx+190*k//8} {gy}')
    time.sleep(2); shot('k_resize'); sh(f'input -d 0 motionevent UP {gx+190} {gy}'); time.sleep(6); shot('k_resized')
    b=box('拖動調整大小'); gx,gy=mid(b); sh(f'input -d 0 tap {gx} {gy}; input -d 0 tap {gx} {gy}'); time.sleep(5)
cc=lay().get(C)
if cc:
    X,Y=mid(cc); sh(f'input -d 0 swipe {X} {Y} {X} {Y} 900'); time.sleep(3); shot('l_small_menu'); tap('放大操作（不換位）'); time.sleep(4); shot('l_peek'); sh('input -d 0 tap 60 1500'); time.sleep(3)
bar('工作組'); tap('＋ 把目前這組存起來'); time.sleep(3); tap('儲存'); time.sleep(3)
ptap(M); time.sleep(8); order('換到地圖'); shot('e_swap')
ptap('plus'); time.sleep(5); shot('f_picker'); closebox(); shot('f_after')
b=lay().get(C)
if b and b[0]<100: X,Y=mid(b); sh(f'input -d 0 swipe {X} {Y} {X-300} {Y} 150'); time.sleep(4)
order('移除聯絡人')
bar('工作組'); tap('＋ 把目前這組存起來'); time.sleep(3); tap('儲存'); time.sleep(3)
print(su('cat /data/data/tw.local.workbench/shared_prefs/workbench.xml'))
sh('input -d 0 keyevent 3'); time.sleep(3); sh('am force-stop tw.local.workbench'); time.sleep(3)
PF='/data/data/tw.local.workbench/shared_prefs/workbench.xml'
m=re.search(r'name="groups">(.*?)</string>',su('cat '+PF),re.S); body=m.group(1) if m else ''
gs=[re.split(r'\t|&#9;',g)[0] for g in re.split(r'\n|&#10;',body) if g]; print('原本的名字',gs)
sc=''.join(f'sed -i "s/{a}/{n}/" {PF}\n' for a,n in zip(gs,('報價組','跑現場')))
open('ren.sh','w').write(sc); subprocess.run(['adb','push','ren.sh','/data/local/tmp/ren.sh'],capture_output=True); print('改名',subprocess.run(['adb','shell','su','0','sh','/data/local/tmp/ren.sh'],capture_output=True,text=True))
print(su('cat '+PF)[:600])
sh('am start -n tw.local.workbench/.MainActivity'); time.sleep(5)
for p in (C,K,M,W): sh('monkey -p %s -c android.intent.category.LAUNCHER 1'%p); time.sleep(7)
x,y=corner(); swipe(x,y,x-300,y-200); time.sleep(30); order('再打開')
bar('工作組'); shot('g_groups')
for k in (0,1):
    if k: bar('工作組')
    b=box('打開 '+('報價組','跑現場')[k])
    if b: sh(f'input -d 0 tap 1528 {mid(b)[1]}'); time.sleep(5); 
    for t in ('加到主畫面','新增至主畫面','新增到主畫面','加入主畫面','自動新增'):
        if has(t): break
    time.sleep(4)
closebox(); sh('input -d 0 keyevent 3'); time.sleep(5); print(sorted(set(re.findall(r'(?:text|content-desc)="([^"]+)"',(sh('uiautomator dump --windows /sdcard/w.xml'),sh('cat /sdcard/w.xml'))[1])))[:40]); shot('h_home'); sh('input -d 0 swipe 1800 700 500 700 200'); time.sleep(3); shot('h_home2'); tap('報價組'); time.sleep(25); shot('i_group')
bar('小窗改放上面'); time.sleep(4); shot('j_top')
bar('小窗改放左邊'); time.sleep(4)
# 複製聯絡人搜尋的字，拍黃色標籤
cc=lay().get(C)
if cc and cc[0]<100: ptap(C); time.sleep(6)
m0=lay().get(C) or [485,100,2544,1520]
sh('settings put secure show_ime_with_hard_keyboard 0'); sh(f'input -d 0 tap {m0[0]+600} {m0[1]+60}'); time.sleep(4); sh('input keyboard text 0912'); time.sleep(3)
sh('input keyboard keycombination 113 29'); time.sleep(1); sh('input keyboard keycombination 113 31'); time.sleep(1.5); shot('m_chip')
o=subprocess.run(['adb','logcat','-d','-s','Workbench:I'],capture_output=True,text=True).stdout; m=re.findall(r'chipAt (\d+),(\d+)',o)
if m:
    x,y=map(int,m[-1]); s2=[v for q,v in lay().items() if q not in ('plus','bar') and v[0]<100][0]; tx,ty=s2[2]-120,mid(s2)[1]
    sh('input keyboard keycombination 113 31'); time.sleep(1.5); sh(f'input -d 0 motionevent DOWN {x} {y}')
    for k in range(1,7): sh(f'input -d 0 motionevent MOVE {x+(tx-x)*k//6} {y+(ty-y)*k//6}')
    shot('m_drag'); sh(f'input -d 0 motionevent UP {tx} {ty}')
print('=== 拍完')
anr()

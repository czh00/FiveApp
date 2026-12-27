import subprocess,re,time
def sh(c): return subprocess.run(['adb','shell',c],capture_output=True,text=True).stdout
def shot(n): open(f'shots/{n}.png','wb').write(subprocess.run(['adb','exec-out','screencap','-p'],capture_output=True).stdout); print('##',n,flush=True)
def box(name):
    for _ in range(3):
        sh('rm -f /sdcard/w.xml; uiautomator dump --windows /sdcard/w.xml'); x=sh('cat /sdcard/w.xml')
        m=re.search(r'<display id="0".*?</display>',x,re.S)
        if m: x=m.group(0)
        else: sh('uiautomator dump /sdcard/u.xml'); x=sh('cat /sdcard/u.xml')
        ms=[n for n in re.findall(r'<node[^>]*>',x) if f'text="{name}"' in n or f'content-desc="{name}"' in n]
        if ms: return list(map(int,re.search(r'bounds="\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]"',ms[-1]).groups()))
        time.sleep(1)
    print('找不到',name); print(re.findall(r'(?:text|content-desc)="([^"]+)"',x)[:40]); return None
def mid(b): return (b[0]+b[2])//2,(b[1]+b[3])//2
def tap(name):
    b=box(name)
    if b: x,y=mid(b); print('tap',name,x,y); sh(f'input -d 0 tap {x} {y}')
def corner():
    o=sh('dumpsys window windows'); i=o.find('工作台角落}')
    m=re.search(r'frame=\[(\d+),(\d+)\]\[(\d+),(\d+)\]',o[i:]) if i>=0 else None
    return mid(list(map(int,m.groups()))) if m else (2516,1492)
def tasks(tag):
    d='?'; print('--',tag)
    for l in sh('am stack list').splitlines():
        m=re.search(r'displayId=(\d+)',l)
        if 'RootTask' in l and m: d=m[1]
        m=re.search(r'taskId=(\d+): (\S+).*visible=(\w+)',l)
        if m and m[2]!='unknown': print('   display',d,'task',m[1],m[2],'visible',m[3])
def swipe(x1,y1,x2,y2,ms=250): sh(f'input swipe {x1} {y1} {x2} {y2} {ms}')
def ime(tag):
    o=sh('dumpsys input_method'); print('-- 鍵盤',tag,re.findall(r'mInputShown=\w+|mCurTokenDisplayId=\d+',o)[:3],
      [l.strip() for l in sh('dumpsys window displays').splitlines() if 'mCurrentFocus' in l or 'mTopFocusedDisplayId' in l])


def lay():
    o=subprocess.run(['adb','logcat','-d','-s','Workbench:I'],capture_output=True,text=True).stdout
    L=[l for l in o.splitlines() if re.search(r': layout \S+=.*bar=',l)]
    if not L: return {}
    d={}
    for kv in L[-1].split('layout ')[1].strip().split(';'):
        k,v=kv.rsplit('=',1)
        if v!='none': d[k]=list(map(int,v.split(',')))
    return d
S='com.google.android.apps.messaging'
S2='com.android.settings'; C='com.google.android.contacts'; K='com.google.android.deskclock'; F='com.google.android.documentsui'
def ptap(k):
    b=lay().get(k); print('點',k,b)
    if b: x,y=(b if len(b)==2 else mid(b)); sh(f'input -d 0 tap {x} {y}')
def order(t): print('== 順序',t,lay())

D='com.google.android.dialer'; Y='com.google.android.youtube'
def media(t):
    o=sh('dumpsys media_session'); m=re.findall(r'package=(\S+).*?state=PlaybackState \{state=(\w+)(?:\(\d\))?, position=(\d+)',o,re.S)
    a=sh('dumpsys audio'); f=re.search(r'Audio Focus stack entries.*?:(.*?)\n\s*\n',a,re.S)
    print('♪',t,[x for x in m][:3],'焦點',re.findall(r'pack: (\S+)',f[1])[-2:] if f else None,flush=True)
def kb():
    o=sh('dumpsys input_method'); w=sh('dumpsys window InputMethod')
    return ('mInputShown=true' in o and 'isOnScreen=true' in w and 'isVisible=true' in w, re.findall(r'mCurTokenDisplayId=\d+',o)[:1], re.findall(r'mCurFocusedWindow\S*=\S+ ?\S* ?\S*',o)[:1])

sh('settings put secure show_ime_with_hard_keyboard 1'); sh('settings put system screen_off_timeout 1800000')
sh('am start -n tw.local.workbench/.MainActivity'); time.sleep(5)
tap('啟用工作台'); time.sleep(2); tap('完成'); time.sleep(2)
for p in (K,D): sh('monkey -p %s -c android.intent.category.LAUNCHER 1'%p); time.sleep(8)
V='tw.local.player'
def pl(t):
    o=subprocess.run(['adb','logcat','-d','-s','Player:I'],capture_output=True,text=True).stdout.splitlines()
    st=re.findall(r'state=PlaybackState \{state=(\w+)',(sh('dumpsys media_session').split('package='+V)+[''])[1][:900])[:1]
    w=re.findall(r'mWakefulness=\w+',sh('dumpsys power'))[:1]
    print('♪',t,st,w,'最後事件：',' '.join(o[-1].split()[1:2]+o[-1].split()[6:]) if o else '',flush=True)

def field(t):
    sh('rm -f /sdcard/w.xml; uiautomator dump --windows /sdcard/w.xml'); x=sh('cat /sdcard/w.xml')
    m=re.search(r'<display id="0".*?</display>',x,re.S); n=[k for k in re.findall(r'<node[^>]*>',m.group(0) if m else x) if 'class="android.widget.EditText"' in k]
    if not n: print('沒有輸入框'); return
    X,Y=mid(list(map(int,re.search(r'bounds="\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]"',n[0]).groups())))
    sh(f'input -d 0 tap {X} {Y}'); time.sleep(3); ime('取名字'); sh('input keyboard -d 0 text '+t); time.sleep(1.5)
def svc(t): print('◆',t,'手勢服務' ,'在跑' if 'TriggerService' in sh('dumpsys activity services tw.local.workbench') else '沒跑','| 通知:',re.findall(r'android\.text=String \(([^)]*)\)',''.join(x for x in sh('dumpsys notification --noredact').split('NotificationRecord(') if 'pkg=tw.local.workbench' in x[:200])),flush=True)
def item(n):
    b=lay().get('bar')
    if not b: print('沒有主視窗選單'); return
    ptap('bar'); time.sleep(1.5); sh(f'input -d 0 tap {b[0]} {b[1]+26+50+100*n}'); time.sleep(2.5)
def swin(t):
    x,y=corner(); swipe(x,y,x-300,y-200); time.sleep(12); order(t)
svc('啟用後'); time.sleep(1); sh('am start -n tw.local.workbench/.MainActivity'); time.sleep(3); shot('01_main')
for p in (K,D,C): sh('monkey -p %s -c android.intent.category.LAUNCHER 1'%p); time.sleep(9)
swin('打開後'); shot('02_open')
item(1); shot('03_groups_empty'); tap('＋ 把目前這組存起來'); time.sleep(3); field('work1'); shot('04_name'); sh('input keyboard -d 0 keyevent 66'); time.sleep(3); shot('05_saved'); order('存 work1')
# 換掉幾個 App，存成第二組
for k in (K,): 
    b=lay().get(k)
    if b and b[0]<100: x,y=mid(b); sh(f'input -d 0 swipe {x} {y} {x-300} {y} 150'); time.sleep(3)
ptap('plus'); time.sleep(4); sh('input -d 0 tap 1280 257'); time.sleep(3); sh('input keyboard -d 0 text messages'); time.sleep(2); sh('input keyboard -d 0 keyevent 66'); time.sleep(7); order('換過 App')
item(1); tap('＋ 把目前這組存起來'); time.sleep(3); field('play2'); tap('儲存'); time.sleep(3)
item(1); shot('06_groups'); tap('打開 work1'); time.sleep(9); order('切到 work1'); shot('07_work1'); tasks('切到 work1')
item(1); tap('打開 play2'); time.sleep(9); order('切到 play2')
item(1); tap('刪除'); time.sleep(1); tap('確定？'); time.sleep(3); shot('12_deleted'); sh('input -d 0 tap 60 60'); time.sleep(2)
item(1); tap('放到桌面'); time.sleep(4); shot('08_pin'); tap('Add to home screen'); time.sleep(4); order('放完桌面'); shot('09_afterpin'); sh('input keyboard -d 0 keyevent 3'); time.sleep(5)
def boot(tag,start):
    print('===== 重開機',tag,re.findall(r'stopped=\w+',sh('dumpsys package tw.local.workbench'))[:2]); subprocess.run(['adb','reboot']); time.sleep(20); subprocess.run(['adb','wait-for-device'])
    for _ in range(60):
        if sh('getprop sys.boot_completed').strip()=='1': break
        time.sleep(3)
    subprocess.run(['adb','logcat','-G','16M']); time.sleep(25); sh('input keyevent 82'); sh('wm dismiss-keyguard')
    if start: print(subprocess.run(['bash','startsz.sh'],capture_output=True,text=True).stdout[-200:]); time.sleep(8)
    for k in range(4):
        svc(tag+' +%d 秒'%(25+k*20))
        if 'TriggerService' in sh('dumpsys activity services tw.local.workbench'): break
        time.sleep(20)
    print(re.findall(r'stopped=\w+',sh('dumpsys package tw.local.workbench'))[:2], '開機廣播:', [l.strip()[:200] for l in sh('dumpsys activity broadcasts').splitlines() if 'tw.local.workbench' in l][:6])
    print([l[:220] for l in subprocess.run(['adb','logcat','-d'],capture_output=True,text=True,errors='replace').stdout.splitlines() if 'tw.local.workbench' in l or ' Workbench' in l][:14])
def sc(n):
    sh('input -d 0 keyevent 3'); time.sleep(3); sh('input -d 0 swipe 1800 700 500 700 200'); time.sleep(3); tap(n)
sc('work1'); time.sleep(8); order('工作台開著時點捷徑'); shot('10_warm')
sh('input -d 0 keyevent 3'); time.sleep(2); sh('am force-stop tw.local.workbench'); time.sleep(4); subprocess.run(['adb','logcat','-c']); svc('強制停止後')
sc('work1'); time.sleep(18); order('App 沒開著時點捷徑'); shot('11_cold'); svc('從捷徑冷啟動後'); tasks('冷啟動')
time.sleep(12)
boot('A 沒有 Shizuku',False)
sc('work1'); time.sleep(6); shot('14_noshizuku'); sh('input -d 0 keyevent 3'); time.sleep(3)
print(subprocess.run(['bash','startsz.sh'],capture_output=True,text=True).stdout[-200:]); time.sleep(8); svc('Shizuku 啟動後')
sc('work1'); time.sleep(16); order('重開機後點捷徑'); shot('15_after_boot')
item(1); tap('刪除'); time.sleep(1); tap('確定？'); time.sleep(3); shot('16_deleted'); sh('input -d 0 tap 60 60'); time.sleep(2)
sc('work1'); time.sleep(4); shot('17_disabled')

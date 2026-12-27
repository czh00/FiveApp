# 0.4.0 新功能：調整大小、播放鍵、放大操作、設定裡的手勢、跨視窗貼上
exec(open('ci/test.py').read().split("\nsh('settings put secure")[0])
V='tw.local.player'; V2='tw.local.player2'
def wb(pat):
    o=subprocess.run(['adb','logcat','-d','-s','Workbench:V'],capture_output=True,text=True).stdout.splitlines()
    return [l.split('Workbench: ')[-1] for l in o if re.search(pat,l)]
def dump():
    sh('rm -f /sdcard/w.xml; uiautomator dump --windows /sdcard/w.xml'); x=sh('cat /sdcard/w.xml'); m=re.search(r'<display id="0".*?</display>',x,re.S); return m.group(0) if m else x
def has(n): return f'"{n}"' in dump()
def st():
    t=sh('dumpsys media_session'); return {p:(re.findall(r'state=PlaybackState \{state=(\w+)',(t.split('package='+p)+[''])[1][:900])+['?'])[0] for p in (V,V2)}
def owner():
    o=sh('dumpsys window windows'); i=o.find('工作台角落}')
    if i<0: return '沒有'
    b=o[i:i+2600]; return dict(type=re.findall(r'ty=(\w+)',b)[:1],vis=re.findall(r'isVisible=(\w+)',b)[:1],hidden=re.findall(r'mForceHideNonSystemOverlayWindow=\w+',b)[:1])
def L(p): sh('monkey -p %s -c android.intent.category.LAUNCHER 1'%p)
def swin(t):
    time.sleep(3); x,y=corner(); print('角落',x,y); swipe(x,y,x-300,y-200); time.sleep(12); order(t)
def play(): return [n for n in re.findall(r'content-desc="((?:暫停|播放) [^"]+)"',dump())]
sh('settings put secure show_ime_with_hard_keyboard 0'); sh('settings put system screen_off_timeout 1800000')
sh('am start -n tw.local.workbench/.MainActivity'); time.sleep(5); tap('啟用工作台'); time.sleep(3)
shot('a_settings'); sh('input swipe 1280 1400 1280 200 300'); time.sleep(2); shot('a_settings2')
sh('settings put secure enabled_accessibility_services com.example.other/.Svc'); time.sleep(1)
sh('am start -n tw.local.workbench/.MainActivity'); time.sleep(3); sh('input swipe 1280 400 1280 1400 300'); time.sleep(1)
tap('設定裡也能滑'); time.sleep(4); shot('a_deep')
print('◆ 角落',owner(),wb('deep|cornerService'),sh('settings get secure enabled_accessibility_services').strip())
for p in (K,V,C): L(p); time.sleep(7)
swin('打開')
print('===== 5 小窗播放鍵、放大操作')
print('◆ 前',st(),play())
for w in ('暫停','播放'):
    n=[a for a in play() if a.startswith(w)]
    if n: tap(n[0]); time.sleep(4); print('◆ 按',n[0],st(),play()); shot('5_'+('pause' if w=='暫停' else 'play'))
b=lay().get(K); X,Y=mid(b)
sh(f'input -d 0 swipe {X} {Y} {X} {Y} 900'); time.sleep(3); shot('5_menu'); tap('放大操作（不換位）'); time.sleep(4); shot('5_peek'); print(wb('peek '))
m=re.search(r'=(-?\d+),(-?\d+),(\d+),(\d+)',(wb('peek ')+['=0,0,0,0'])[-1]); pb=list(map(int,m.groups()))
def at(fx,fy): return pb[0]+int((pb[2]-pb[0])*fx),pb[1]+int((pb[3]-pb[1])*fy)
def wins(X,Y):
    o=sh('dumpsys input'); i=o.find('Windows:'); r=[]
    for l in o[i:].splitlines()[:260]:
        m=re.search(r"name='?([^',]+)'?.*?frame=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\].*?touchableRegion=(\S+)",l)
        if m and int(m[2])<=X<int(m[4]) and int(m[3])<=Y<int(m[5]): r.append((m[1][-60:],m[6][:60],re.findall(r'inputConfig=[^,]*',l)[:1]))
    return r[:12]
X,Y=at(.037,.585); print('◆ 這個點上的視窗',wins(X,Y))
for n,(fx,fy) in {'碼表':(.037,.585),'碼表再點':(.037,.585),'中間':(.5,.5),'計時器':(.037,.49)}.items():
    X,Y=at(fx,fy); subprocess.run(['adb','logcat','-c']); sh(f'input -d 0 tap {X} {Y}'); time.sleep(2.5); print('◆ 點',n,X,Y,wb('peekTouch'))
    o=subprocess.run(['adb','logcat','-d'],capture_output=True,text=True,errors='replace').stdout.splitlines(); print([l[19:200] for l in o if re.search('InputDispatcher|InputManager|TouchOcc|Dropp|untrusted',l)][:6])
    shot('5_tap_'+n)
sh('input -d 0 tap 60 1500'); time.sleep(3); shot('5_after')
print('===== 7 跨視窗貼上')
g=lay()
if list(g)[0]!=C and g.get(C): ptap(C); time.sleep(5)
b=lay()[C]; print('主視窗',list(lay())[0])
sh(f'input -d 0 tap {b[0]+600} {b[1]+60}'); time.sleep(4); sh('input keyboard text HelloCopy'); time.sleep(3); shot('7_typed')
sh('input keyboard keycombination 113 29'); time.sleep(1); sh('input keyboard keycombination 113 31'); time.sleep(2)
m=re.search(r'chipAt (\d+),(\d+)',' '.join(wb('chipAt')[-1:]))
if m:
    x,y=map(int,m.groups()); tx,ty=b[0]+600,b[1]+60
    print('◆ 標籤',wb('chip')); shot('7_chip')
    sh('input keyboard keyevent 123'); sh('input keyboard text X')
    sh(f'input -d 0 motionevent DOWN {x} {y}')
    for i in range(1,9): sh(f'input -d 0 motionevent MOVE {x+(tx-x)*i//8} {y+(ty-y)*i//8}')
    time.sleep(1); shot('7_drag'); sh(f'input -d 0 motionevent UP {tx} {ty}'); time.sleep(5); shot('7_pasted'); print(wb('paste'))
    # 拖到小窗：把聯絡人換成小窗，再把同一段文字貼進去
    sh('input keyboard keycombination 113 29'); sh('input keyboard keycombination 113 31'); time.sleep(1.5)
    c=wb('chipAt')[-1:]; print(c); ptap(K); time.sleep(3); g=lay(); order('聯絡人變小窗'); s2=g[C]
    m=re.search(r'chipAt (\d+),(\d+)',' '.join(wb('chipAt')[-1:])); x,y=map(int,m.groups()); tx=s2[0]+int(600*.22); ty=s2[1]+int(60*.22)
    sh(f'input -d 0 motionevent DOWN {x} {y}')
    for i in range(1,9): sh(f'input -d 0 motionevent MOVE {x+(tx-x)*i//8} {y+(ty-y)*i//8}')
    shot('7_drag_small'); sh(f'input -d 0 motionevent UP {tx} {ty}'); time.sleep(4); print(wb('paste')); ptap(C); time.sleep(4); shot('7_small_result')
print([l[:200] for l in wb('layout ') if 'bar=' not in l][:5]); print('=== 錯誤'); print('\n'.join(wb(r'(clip|modules|media|toggle|ui|inject|boot|corner):')[-20:]))

print('===== 關掉設定裡也能滑'); sh('am start -n tw.local.workbench/.MainActivity'); time.sleep(4); tap('設定裡也能滑'); time.sleep(3); print(sh('settings get secure enabled_accessibility_services').strip(),owner())

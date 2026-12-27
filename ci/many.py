# 連續開關很多次，專門抓「沒有回應」；最後補拍黃色標籤
exec(open('ci/shots.py').read().split("on[0]=True; shot('b_full')")[0])
def cnt():
    o=subprocess.run(['adb','logcat','-d'],capture_output=True,text=True,errors='replace').stdout
    return [l[:260] for l in o.splitlines() if 'ANR in' in l], [int(n) for n in re.findall(r'Skipped (\d+) frames',o)]
print('◆ 角落'); print('無障礙',sh('settings get secure enabled_accessibility_services').strip(),'負載',sh('cat /proc/loadavg').strip())
bad=0
for i in range(18):
    x,y=corner(); swipe(x,y,x-300,y-200); t=time.time(); time.sleep(9 if i else 25)
    d=lay(); s=[k for k in d if '.' in k and d[k][0]<100]
    if s: ptap(s[i%len(s)]); time.sleep(4)
    if i%3==2: ptap('bar'); time.sleep(1.5); sh('input -d 0 tap 100 1300'); time.sleep(1)
    a,k=cnt(); f=[l.strip()[:120] for l in sh('dumpsys window displays').splitlines() if 'mCurrentFocus' in l][:1]
    print('第',i+1,'次 ANR',len(a),'掉格最多',max(k or [0]),'負載',sh('cat /proc/loadavg').split()[:2],f,flush=True)
    if len(a)>bad: bad=len(a); print(a); anr(); has('等候')
    if i<17:
        m=(lay().get('com.android.chrome') or [485]); b=[v for q,v in lay().items() if '.' in q and v[2]>2000]
        if b: sh(f'input -d 0 swipe {b[0][2]-20} {b[0][3]-20} 2558 1598 200')
        time.sleep(3)
        if 'WorkbenchActivity' in ''.join(l for l in sh('dumpsys window displays').splitlines() if 'mCurrentFocus' in l): sh('input -d 0 keyevent 3'); time.sleep(3)
print('總共 ANR',bad); on[0]=True; sh('input -d 0 tap 60 1580'); time.sleep(2)
if not lay().get(C): print('聯絡人不在')
if (lay().get(C) or [999])[0]<100: ptap(C); time.sleep(7)
order('準備複製'); m0=lay().get(C) or [485,100,2544,1520]
sh('settings put secure show_ime_with_hard_keyboard 0'); sh(f'input -d 0 tap {m0[0]+600} {m0[1]+60}'); time.sleep(5); sh('input keyboard text 0912345678'); time.sleep(3)
for _ in range(3):
    sh('input keyboard keycombination 113 29'); time.sleep(1); sh('input keyboard keycombination 113 31'); time.sleep(1.5)
    o=subprocess.run(['adb','logcat','-d','-s','Workbench:I'],capture_output=True,text=True).stdout; m=re.findall(r'chipAt (\d+),(\d+)',o)
    if m: break
shot('m_chip')
if m:
    x,y=map(int,m[-1]); s2=[v for q,v in lay().items() if '.' in q and v[0]<100]
    sh('input keyboard keycombination 113 31'); time.sleep(1.5); sh(f'input -d 0 motionevent DOWN {x} {y}'); tx,ty=mid(s2[0])
    for k in range(1,7): sh(f'input -d 0 motionevent MOVE {x+(tx-x)*k//6} {y+(ty-y)*k//6}')
    shot('m_drag'); sh(f'input -d 0 motionevent UP {tx} {ty}')
order('拍完')

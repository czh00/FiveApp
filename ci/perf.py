# 效能：反覆開關找「卡住」的位置，再量 5 個 App 同時開著時各程序吃多少 CPU
exec(open('ci/test.py').read().split("\nsh('settings put secure")[0])
V='tw.local.player'; M='com.google.android.apps.maps'
def su(c): return subprocess.run(['adb','shell','su','0','sh','-c',"'"+c+"'"],capture_output=True,text=True).stdout
def log(pat):
    o=subprocess.run(['adb','logcat','-d'],capture_output=True,text=True,errors='replace').stdout.splitlines(); return [l for l in o if re.search(pat,l)]
def L(p): sh('monkey -p %s -c android.intent.category.LAUNCHER 1'%p)
def ticks():
    r={}
    for n in ('tw.local.workbench','tw.local.workbench:remote','surfaceflinger','system_server'):
        pid=[l.split()[1] for l in sh('ps -A -o NAME,PID').splitlines() if l.split() and l.split()[0]==n][:1]
        if not pid: continue
        f=su('cat /proc/%s/stat'%pid[0]).rsplit(')',1)[-1].split()
        if len(f)>15: r[n]=(int(f[11])+int(f[12]),int(f[13])+int(f[14]))
    r['新程序']=(int(re.search(r'processes (\d+)',su('cat /proc/stat'))[1]),0); return r
def measure(t,sec=30):
    a=ticks(); t0=time.time(); time.sleep(sec); b=ticks(); d=time.time()-t0
    print('⚡',t,'負載',sh('cat /proc/loadavg').split()[:2])
    for k in a:
        if k in b: print('   ',k, '每秒 %.1f 個'%((b[k][0]-a[k][0])/d) if k=='新程序' else 'CPU %.1f%%，子程序 %.1f%%'%((b[k][0]-a[k][0])/d,(b[k][1]-a[k][1])/d),flush=True)
sh('settings put secure show_ime_with_hard_keyboard 0'); sh('settings put system screen_off_timeout 1800000')
sh('am start -n tw.local.workbench/.MainActivity'); time.sleep(5); tap('啟用工作台'); time.sleep(2); tap('完成'); time.sleep(3)
for p in (M,V,K,C): L(p); time.sleep(9)
import threading
def texts0():
    sh('uiautomator dump --windows /sdcard/w.xml'); return re.findall(r'text="([^"]+)"',sh('cat /sdcard/w.xml'))
seen=[]
def spy():
    p=subprocess.Popen(['adb','logcat','-T','1','-s','Workbench:W'],stdout=subprocess.PIPE,text=True,errors='replace')
    for l in p.stdout:
        if 'stall begin' in l and len(seen)<4:
            pid=sh('pidof tw.local.workbench').split()[0]; o=su('debuggerd -b '+pid); r=[l.strip()]
            for t in re.findall(r'"([^"]+)" sysTid=\d+\n((?:.+\n)+)',o):
                if t[0] in ('RenderThread','cal.workbench','.local.workbench') or 'workbench' in t[0]: r.append(t[0]+'\n'+'\n'.join(k[:170] for k in t[1].splitlines()[:26]))
            seen.append('\n'.join(r))
threading.Thread(target=spy,daemon=True).start()
# 故意讓模擬平板很忙，比較容易重現
subprocess.Popen(['adb','shell','for i in 1 2; do yes > /dev/null & done; sleep 420; kill $(jobs -p)'],stdout=subprocess.DEVNULL)
for i in range(20):
    x,y=corner(); swipe(x,y,x-300,y-200); time.sleep(9 if i else 25)
    d=lay(); s=[k for k in d if '.' in k and d[k][0]<100]
    if s: ptap(s[i%len(s)]); time.sleep(4)
    print('第',i+1,'次',list(d),'卡住',len(log(r'Workbench: stall \d')),'ANR',len(log(r'ANR in')),sh('cat /proc/loadavg').split()[:1],flush=True)
    o=texts0()
    if 'Wait' in o: print('系統跳出沒有回應',[t for t in o if 'respond' in t]); tap('Wait'); time.sleep(3)
    b=[v for q,v in lay().items() if '.' in q and v[2]>2000]
    if b and i<19: sh(f'input -d 0 swipe {b[0][2]-20} {b[0][3]-20} 2558 1598 200'); time.sleep(4)
sh('pkill yes'); time.sleep(5)
print('=== 卡住時的執行緒'); print('\n\n'.join(seen))
print('=== 卡住的位置')
for l in log(r'Workbench: stall \d|ANR in'): print(l[:1800])
order('量之前'); shot('p_open'); measure('開著、有影片在播'); measure('再量一次')

# 真的按授權對話框，不用 pm grant
exec(open('ci/test.py').read().split("\nsh('settings put secure")[0])
N='moe.shizuku.privileged.api'; P='tw.local.workbench'
def texts():
    sh('rm -f /sdcard/w.xml; uiautomator dump --windows /sdcard/w.xml'); x=sh('cat /sdcard/w.xml'); return [t for t in dict.fromkeys(re.findall(r'(?:text|content-desc)="([^"]+)"',x))]
def st(t):
    print('◆',t,'| 權限:',re.findall(r'API_V23: granted=\w+[^\n]*',sh('dumpsys package '+P))[:2],'| 宣告者:',re.findall(r'API_V23\][^\n]*\n\s*sourcePackage=(\S+)',sh('dumpsys package permissions'))[:1])
def start(): print(subprocess.run(['bash','startsz.sh'],capture_output=True,text=True).stdout[-160:])
def ask(t):
    subprocess.run(['adb','logcat','-c']); st(t+' 前')
    sh('am force-stop '+P); sh(f'am start -n {P}/.MainActivity'); time.sleep(5); shot(t+'_1'); print(texts()[:24])
    for n in ('去開啟','去授權','Shizuku Next'):
        if n in texts(): tap(n); break
    time.sleep(6); shot(t+'_2'); print('對話框:',texts()[:24])
    for n in ('Allow all the time','Always allow','一律允許','Allow always','ALLOW ALL THE TIME'):
        if n in texts(): tap(n); break
    time.sleep(6); shot(t+'_3'); print('之後:',texts()[:16]); st(t+' 後')
    o=subprocess.run(['adb','logcat','-d'],capture_output=True,text=True,errors='replace').stdout.splitlines()
    print('\n'.join(l[:260] for l in o if re.search(r'Shizuku|RequestPerm|could not grant|AndroidRuntime|not from the manager',l))[-3500:])
sh('settings put system screen_off_timeout 1800000')
ad=lambda *a: print(a[:3],subprocess.run(['adb',*a],capture_output=True,text=True).stdout.strip()[-120:])
ad('uninstall',P); ad('uninstall',N)
print('===== A 先裝 Shizuku Next，再裝工作台'); ad('install','-r','Shizuku.apk'); start(); ad('install','-r','app.apk'); ask('A')
ad('uninstall',P); ad('uninstall',N); time.sleep(3)
print('===== B 先裝工作台，再裝 Shizuku Next'); ad('install','-r','app.apk'); ad('install','-r','Shizuku.apk'); start(); ask('B')
ad('uninstall',P); ad('uninstall',N); time.sleep(3)
print('===== C 原版授權過，不重開機直接換成 Next'); ad('install','-r','ShizukuOld.apk'); ad('install','-r','app.apk'); start(); ask('C0')
ad('uninstall',N); time.sleep(4); print('舊的服務還在？',sh('ps -A | grep -i shizuku')); ad('install','-r','Shizuku.apk'); start(); ask('C')

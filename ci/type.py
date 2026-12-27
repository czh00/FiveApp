# 選 App 時打字會不會多字、少字：重複幾次，並看 Enter 能不能打開
exec(open('ci/test.py').read().split("\nsh('settings put secure")[0])
sh('settings put system screen_off_timeout 1800000'); sh('settings put secure show_ime_with_hard_keyboard 0')
sh('am start -n tw.local.workbench/.MainActivity'); time.sleep(5); tap('啟用工作台'); time.sleep(2); tap('完成')
def typed():
    sh('rm -f /sdcard/w.xml; uiautomator dump --windows /sdcard/w.xml'); x=sh('cat /sdcard/w.xml')
    m=[k for k in re.findall(r'<node[^>]*>',x) if 'class="android.widget.EditText"' in k and 'focused="true"' in k]; return re.findall(r' text="([^"]*)"',m[0])[0] if m else None
for p in (K,C): sh('monkey -p %s -c android.intent.category.LAUNCHER 1'%p); time.sleep(8)
x,y=corner(); swipe(x,y,x-300,y-200); time.sleep(18); order('打開'); bad=0
for i,q in enumerate(('messages','maps','photos','messages','maps','photos')):
    ptap('plus'); time.sleep(4); sh('input -d 0 tap 1280 257'); time.sleep(2 if i<3 else 6); sh('input keyboard -d 0 text '+q); time.sleep(3); t=typed(); bad+=t!=q; print('✅' if t==q else '❌','要打',q,'得到',t,flush=True); shot('t_%d'%i)
    sh('input -d 0 tap 60 1590'); time.sleep(3)
ptap('plus'); time.sleep(4); sh('input -d 0 tap 1280 257'); time.sleep(3); sh('input keyboard -d 0 text photos'); time.sleep(3); sh('input keyboard -d 0 keyevent 66'); time.sleep(9); order('Enter 打開'); print('打錯',bad)

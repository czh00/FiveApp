#!/bin/bash
mkdir -p shots; A="adb shell"
if [ "$EMU_RUN" = shots ] || [ "$EMU_RUN" = many ]; then
  $A su 0 setprop persist.sys.locale zh-Hant-TW; $A su 0 setprop ctl.restart zygote; sleep 45
  for i in $(seq 1 40); do [ "$($A getprop sys.boot_completed | tr -d '\r')" = 1 ] && $A pm path android >/dev/null 2>&1 && break; sleep 3; done; sleep 15
  $A getprop persist.sys.locale; $A input keyevent 82
fi
adb install -r Shizuku.apk; adb install -r app.apk; adb install -r player.apk; adb install -r player2.apk
$A pm grant tw.local.workbench moe.shizuku.manager.permission.API_V23
$A pm grant tw.local.workbench android.permission.POST_NOTIFICATIONS
$A appops set tw.local.workbench SYSTEM_ALERT_WINDOW allow
cat > startsz.sh <<'S'
LIB=$(adb shell pm path moe.shizuku.privileged.api | head -1 | sed 's/package://; s#/base.apk##' | tr -d '\r')
adb shell "$LIB/lib/x86_64/libshizuku.so" | tail -4; sleep 5
S
$A dumpsys package moe.shizuku.privileged.api | grep versionName
bash startsz.sh
adb logcat -G 8M; adb logcat -c
python3 ci/${EMU_RUN:-test}.py
echo "=== LOGCAT"
adb logcat -d | grep -E " [WEI] Workbench| E AndroidRuntime|FATAL|ANR in" | grep -v "layout " | tail -60
exit 0

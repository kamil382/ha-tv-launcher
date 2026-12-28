#!/bin/bash
# telefon: gdzie są Ustawienia aplikacji – wersja wydana i nowa
P=pl.kamil.halauncher; O=$PWD/out; mkdir -p $O; R=$O/raport.txt; ADB=$(command -v adb); adb() { timeout 60 $ADB "$@"; }
pub() { ( cd $O && { [ -d .git ] || git init -q; } && git add -A && git -c user.name=test -c user.email=noreply@anthropic.com commit -qm w --allow-empty && timeout 60 git push -q -f "$GH_URL" HEAD:refs/heads/$GH_BR ) >/dev/null 2>&1; }
say() { echo "$*" | tee -a $R; }; shot() { sleep ${2:-3}; adb exec-out screencap -p > $O/$1.png; }
dump() { adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb shell cat /sdcard/u.xml; }
gdzie() { dump | grep -oE 'text="[^"]*Ustawienia[^"]*"[^>]*bounds="[^"]*"' | sed -E 's/ resource-id.*bounds=/ /' | tr '\n' ' '; }
top() { adb shell dumpsys activity activities | grep -E "ResumedActivity" | head -1 | grep -oE "$P/\.[A-Za-z]+"; }
adb shell settings put system screen_off_timeout 1800000; adb shell wm density 420; adb shell pm grant $P android.permission.POST_NOTIFICATIONS 2>/dev/null
curl -sL -o /tmp/46.apk https://github.com/kamil382/ha-tv-launcher/releases/download/v1.0.46/ha-tv-launcher.apk
for w in stara nowa; do
  [ $w = stara ] && a=/tmp/46.apk || a=$PWD/app/build/outputs/apk/release/app-release.apk
  timeout 200 $ADB install -r $a | tail -1; adb shell pm grant $P android.permission.POST_NOTIFICATIONS; adb shell am force-stop $P; adb shell input keyevent 3; sleep 2
  adb shell am start -n $P/.MainActivity >/dev/null; shot $w-1-start 9; say "== $w: $(adb shell wm size | tail -1) aplikacji: $(adb shell cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER | grep -c /)"; say "  na poczatku: $(gdzie)"
  for i in 1 2 3 4 5 6; do adb shell input swipe 1200 900 1200 200 200; sleep 1; done; shot $w-2-dol 1; say "  na dole: $(gdzie)"
  for i in 1 2 3 4 5 6; do adb shell input swipe 1200 300 1200 1000 200; sleep 1; done
done
B=$(dump | grep -oE 'text="⚙  Ustawienia"[^>]*bounds="[^"]*"|text="[^"]*Ustawienia"[^>]*bounds="[^"]*"' | head -1 | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | tr '][,' '   ')
set -- $B; adb shell input tap $((($1+$3)/2)) $((($2+$4)/2)); shot nowa-3-ustawienia 4; say "  po dotknieciu: $(top)"
Y=$(dump | grep -oE 'text="Ekran główny"[^>]*bounds="[^"]*"' | head -1 | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | tr '][,' '   '); set -- $Y; adb shell input tap $((($1+$3)/2)) $((($2+$4)/2)); shot nowa-4-strona 3
adb shell input keyevent 4; adb shell input keyevent 4; sleep 2; say "  po wstecz: $(top)"
say "  awarie=$(adb logcat -d -b crash | grep -c "Process: $P")"; adb logcat -d -b crash | head -40 > $O/crash.txt; say KONIEC; pub; true

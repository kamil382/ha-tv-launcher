#!/bin/bash
# Prawdziwa aktualizacja z telewizora: wydane 1.0.43 z GitHuba -> najnowsze wydanie
P=pl.kamil.halauncher; O=$PWD/out; mkdir -p $O; R=$O/raport.txt
ADB=$(command -v adb); adb() { timeout 60 $ADB "$@"; }
pub() { ( cd $O && { [ -d .git ] || git init -q; } && git add -A && git -c user.name=test -c user.email=noreply@anthropic.com commit -qm "wyniki" --allow-empty && timeout 60 git push -q -f "$GH_URL" HEAD:refs/heads/$GH_BR ) >/dev/null 2>&1; }
say() { echo "$*" | tee -a $R; }
shot() { sleep ${2:-2}; adb exec-out screencap -p > $O/$1.png; pub; }
key() { for k in "$@"; do adb shell input keyevent $k; sleep 0.5; done; }
wer() { adb shell dumpsys package $P | grep -m1 versionName | tr -d ' \r'; }
stan() { say "  $1: $(wer) proces=$(adb shell pidof $P | tr -d '\r') usluga=$(adb shell dumpsys activity services $P | grep -c 'ServiceRecord.*HaService')"; }
klik() { # nacisnij przycisk o danym napisie
  adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb exec-out cat /sdcard/u.xml > /tmp/u.xml
  python3 - "$1" <<'PY'
import re,sys
x=open("/tmp/u.xml",errors="ignore").read()
print("NAPISY:",[t for t in re.findall(r'text="([^"]+)"',x)][:14],file=sys.stderr)
for m in re.finditer(r'<node[^>]*text="([^"]*)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',x):
    if re.fullmatch(sys.argv[1],m.group(1),re.I): a,b,c,d=map(int,m.groups()[1:]); print((a+c)//2,(b+d)//2); break
PY
}
say "=== aktualizacja, API $(adb shell getprop ro.build.version.sdk | tr -d '\r')"
curl -sL -o /tmp/43.apk https://github.com/kamil382/ha-tv-launcher/releases/download/v1.0.43/ha-tv-launcher.apk
timeout 300 $ADB install /tmp/43.apk | tail -1 | tee -a $R
adb shell appops set $P REQUEST_INSTALL_PACKAGES allow; adb shell appops set $P SYSTEM_ALERT_WINDOW allow; adb shell appops set $P GET_USAGE_STATS allow
adb shell am start -n $P/.MainActivity >/dev/null; sleep 12; stan "przed"
key 82; shot u1-ustawienia 10
key 22; shot u2-przycisk 1; key 23
for i in 1 2 3 4 5 6; do
  sleep 6; shot u3-po-nacisnieciu-$i 0
  [ "$(wer)" != "versionName=1.0.43" ] && break
  XY=$(klik 'update|install|continue|ok|zaktualizuj|zainstaluj' 2>>$R); [ -n "$XY" ] && { say "  naciskam przycisk systemu: $XY"; adb shell input tap $XY; }
done
stan "zaraz po"; sleep 20; stan "20 s po"; shot u4-po-aktualizacji 0
adb shell am start -n $P/.MainActivity >/dev/null; shot u5-po-uruchomieniu 8; stan "po otwarciu"
key 82; shot u6-ustawienia-po 10
adb logcat -d -b crash | head -40 > $O/crash.txt; adb logcat -d | grep -iE "PackageInstaller|halauncher|InstallReceiver" | tail -80 | cut -c1-260 > $O/logcat.txt
say "  awarie=$(grep -c "Process: $P" $O/crash.txt) (koniec)"; pub

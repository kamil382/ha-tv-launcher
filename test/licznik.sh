#!/bin/bash
# Licznik czasu, wygaszacz, usypianie, powrót połączenia, start po aktualizacji: 1.0.43 z GitHuba -> nowa wersja
P=pl.kamil.halauncher; O=$PWD/out; mkdir -p $O /tmp/hls; R=$O/raport.txt; NOWY=$PWD/app/build/outputs/apk/release/app-release.apk
ADB=$(command -v adb); adb() { timeout 60 $ADB "$@"; }
pub() { cp /tmp/mock.log $O/ 2>/dev/null; tail -c 90000 /tmp/mqtt.log > $O/mqtt.log
  ( cd $O && { [ -d .git ] || git init -q; } && git add -A && git -c user.name=test -c user.email=noreply@anthropic.com commit -qm "wyniki" --allow-empty && timeout 60 git push -q -f "$GH_URL" HEAD:refs/heads/$GH_BR ) >/dev/null 2>&1; }
say() { echo "$(date +%H:%M:%S) $*" | tee -a $R; }
shot() { sleep ${2:-2}; adb exec-out screencap -p > $O/$1.png; }
key() { for k in "$@"; do adb shell input keyevent $k; sleep 0.4; done; }
SUB="mosquitto_sub -h 127.0.0.1 -p 1884 -u tv -P haslo"
ms() { $SUB -C 1 -W 4 -t "halauncher/tv_test/$1" 2>/dev/null; }
mp() { mosquitto_pub -h 127.0.0.1 -p 1884 -u tv -P haslo -t "halauncher/tv_test/$1" -m "$2"; }
sek() { ms usage/$SL | awk '{printf "%d", $1*3600+0.5}'; }
czasy() { $SUB -W 3 -v -t 'halauncher/tv_test/usage/+' | awk '{sub(".*/","",$1); printf "%s=%d s  ", $1, $2*3600+0.5}'; }
encje() { $SUB -W 3 -v -t 'homeassistant/#' | grep -oE 'czas_[a-z0-9_]+/config' | tr '\n' ' '; }
wer() { adb shell dumpsys package $P | grep -m1 versionName | tr -d ' \r'; }
stan() { say "  $1: $(wer) proces=$(adb shell pidof $P | tr -d '\r') usluga=$(adb shell dumpsys activity services $P | grep -c 'ServiceRecord.*HaService') status=$(ms status) aplikacja=$(ms app) ekran=$(ms screen)"; }
top() { adb shell dumpsys activity activities | grep -E "mResumedActivity|topResumedActivity|ResumedActivity" | head -1 | grep -oE "[a-zA-Z0-9_.]+/[A-Za-z0-9_.]+" | head -1; }
budz() { adb shell dumpsys power | grep -m1 -oE "mWakefulness=[A-Za-z]+"; }
wygaszacz() { adb shell settings put system screen_off_timeout 10000; for i in $(seq 1 20); do sleep 1.5; [ "$(budz)" = "mWakefulness=Dreaming" ] && { say "  wygaszacz: jest"; return 0; }; done
  say "  wygaszacz: NIE WSTAL ($(budz)) $(adb shell dumpsys power | grep -E 'mUserActivitySummary|mStayOn=|mIsPowered|mDreamsEnabledSetting|mDreamsActivateOnSleep|WAKE_LOCK' | tr -s ' \r\n' ' ' | cut -c1-500)"; return 1; }
pobudka() { key 22; adb shell settings put system screen_off_timeout 1800000; }
otworz() { mp app/set $X; M0=$(date +%s); E=0; }
stop_licz() { E=$((E+$(date +%s)-M0)); }           # od teraz ma się nie liczyć
start_licz() { M0=$(date +%s); }                     # od teraz znowu tak
dom() { stop_licz; adb shell am start -n $P/.MainActivity >/dev/null; sleep 7; }
wynik() { B=$(sek); say "  przybylo $((B-A)) s, powinno $E s  $([ $((B-A-E)) -lt 9 ] && [ $((E-B+A)) -lt 9 ] && echo OK || echo ZLE)"; pub; }
crash() { say "  awarie=$(adb logcat -d -b crash | grep -c "Process: $P") anr=$(adb logcat -d | grep -c "ANR in $P") ($1)"; }
prefs() { adb exec-out cat /data/data/$P/shared_prefs/$1.xml 2>/dev/null; }

say "=== API $(adb shell getprop ro.build.version.sdk | tr -d '\r')"; adb root | tee -a $R; sleep 5; adb wait-for-device; ROOT=$(adb shell id -u | tr -d '\r'); say "  uid=$ROOT"
python3 test/mock_ha.py & MOCK=$!
$SUB -F '@H:@M:@S %r %t %p' -t '#' > /tmp/mqtt.log &
curl -sL -o /tmp/43.apk https://github.com/kamil382/ha-tv-launcher/releases/download/v1.0.43/ha-tv-launcher.apk
timeout 300 $ADB install /tmp/43.apk | tail -1 | tee -a $R
for o in SYSTEM_ALERT_WINDOW GET_USAGE_STATS REQUEST_INSTALL_PACKAGES; do adb shell appops set $P $o allow; done
adb shell appops write-settings
adb shell settings put system screen_off_timeout 1800000; adb shell settings put global stay_on_while_plugged_in 0; adb shell svc power stayon false; adb shell dumpsys battery set ac 1
for s in "screensaver_enabled 1" "screensaver_activate_on_sleep 1" "sleep_timeout -1" "screensaver_components com.android.dreams.basic/.Colors"; do adb shell settings put secure $s; done
lista() { adb shell cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.$1 2>/dev/null | tr -d ' \r' | grep / | cut -d/ -f1 | sort -u; }
adb logcat -c; adb logcat -b crash -c
adb shell am start -n $P/.MainActivity >/dev/null; adb forward tcp:8765 tcp:8765; sleep 8
say "  zapis: $(curl -s -m 40 -o /dev/null -w "%{http_code}" -X POST http://127.0.0.1:8765/save --data-urlencode url=http://10.0.2.2:8123 --data-urlencode token=dobry-token --data-urlencode 'tiles=light.salon' --data-urlencode 'sensors=sensor.prad' --data-urlencode "device_name=Tv test" --data-urlencode mqtt_host=10.0.2.2 --data-urlencode mqtt_user=tv --data-urlencode mqtt_pass=haslo)"
sleep 10; stan "stara wersja"
KAND="$(lista LEANBACK_LAUNCHER | grep -vE "halauncher|settings|youtube|vending") $(lista LAUNCHER | grep -vE "halauncher|settings|youtube|vending") com.google.android.youtube.tv com.android.vending"; say "  aplikacje: $(echo $KAND)"
for X in $KAND; do otworz; sleep 7; [[ "$(top)" == $X/* ]] && break; done; say "  wybrana: $X ($(top))"
dom; sleep 3

say "--- 1. stara wersja: aplikacja 45 s, wygaszacz 60 s, aplikacja 15 s"
otworz; sleep 45; shot 1-aplikacja 0; wygaszacz && stop_licz; sleep 15; shot 2-wygaszacz 0; say "  $(budz), aplikacja=$(ms app)"; sleep 45; pobudka; start_licz; sleep 15; say "  po przycisku: $(budz) $(top)"; dom
SL=$(grep -oE 'halauncher/tv_test/usage/[a-z0-9_]+/attr .*' /tmp/mqtt.log | grep "\"$X\"" | tail -1 | sed -E 's#halauncher/tv_test/usage/([a-z0-9_]+)/attr.*#\1#')
say "  stara wersja: $(czasy) (czujnik: $SL; w tym tescie aplikacja naprawde $E s)"
adb shell dumpsys usagestats | grep -E "type=(MOVE_TO|ACTIVITY_RES|ACTIVITY_PAU|SCREEN_|DEVICE_)" | tail -60 | cut -c1-200 > $O/zdarzenia.txt; pub

say "--- 2. smieciowe czujniki po starej wersji"
if [ "$ROOT" = 0 ]; then
adb shell am force-stop $P; prefs config > /tmp/c.xml
python3 - <<'PY' | tee -a $R
import re,json,html
s=open("/tmp/c.xml").read(); m=re.search(r'<string name="usage_known">(.*?)</string>',s)
k=json.loads(html.unescape(m.group(1))) if m else {}
k.update({"com.google.android.apps.tv.dreamx":"com.google.android.apps.tv.dreamx","com.google.android.packageinstaller":"Instalator pakietu","com.google.android.permissioncontroller":"Kontroler uprawnień","com.dmp.ngsp.dmpandroid":"com.dmp.ngsp.dmpandroid","com.netflix.ninja":"Netflix"})
e='<string name="usage_known">%s</string>'%html.escape(json.dumps(k,ensure_ascii=False))
s=s.replace(m.group(0),e) if m else s.replace("</map>",e+"</map>")
open("/tmp/c2.xml","w").write(s); print("  znane:",k)
PY
adb shell "cat > /data/data/$P/shared_prefs/config.xml" < /tmp/c2.xml; adb shell am start -n $P/.MainActivity >/dev/null; sleep 40; fi
say "  encje przed: $(encje)"; pub

say "--- 3. aktualizacja: usluga ma wstac sama, czas odtworzony bez wygaszacza"
A=0; timeout 300 $ADB install -r $NOWY | tail -1 | tee -a $R; T0=$(date +%s)
for i in $(seq 1 30); do [ "$(grep 'tv_test/status' /tmp/mqtt.log | tail -1 | awk '{print $4}')" = online ] && adb shell dumpsys activity services $P | grep -q 'ServiceRecord.*HaService' && break; sleep 1; done
say "  usluga i MQTT po $(( $(date +%s) - T0 )) s"; stan "po aktualizacji"; say "  na wierzchu: $(top)"
adb shell am start -n $P/.MainActivity >/dev/null; sleep 28; say "  czasy: $(czasy) (przed aktualizacja aplikacja naprawde $E s + proba przy wyborze)"; say "  encje po: $(encje)"
say "  usuniete z REST: $(grep -oE 'DELETE .*' /tmp/mock.log | sort | uniq -c | tr -s ' \n' ' ')"; pub

say "--- 4. aplikacja 30 s, wygaszacz 60 s, aplikacja 15 s"
A=$(sek); otworz; sleep 30; wygaszacz && stop_licz; sleep 8; say "  $(budz), aplikacja=$(ms app), ekran=$(ms screen), wybor=$(ms app_select)"; sleep 50; pobudka; start_licz; sleep 5; say "  po przycisku: $(budz), aplikacja=$(ms app)"; sleep 10; dom; wynik

say "--- 5. aplikacja 30 s, uspienie 60 s, aplikacja 15 s"
A=$(sek); otworz; sleep 30; adb shell input keyevent 223; stop_licz; sleep 6; say "  $(budz), aplikacja=$(ms app), ekran=$(ms screen)"; sleep 54; adb shell input keyevent 224; start_licz; sleep 6; say "  $(budz), aplikacja=$(ms app), ekran=$(ms screen)"; sleep 9; dom; wynik

say "--- 6. aktualizacja launchera w trakcie ogladania (przerwa w pracy uslugi)"
A=$(sek); otworz; sleep 25; timeout 300 $ADB install -r $NOWY | tail -1 | tee -a $R; sleep 25; stan "po aktualizacji"; say "  na wierzchu: $(top)"; dom; wynik

say "--- 7. zerwana siec na 70 s (broker i HA milcza), potem powrot"
ruch() { for p in 1883 8123; do for d in dport sport; do sudo iptables $1 INPUT -i lo -p tcp --$d $p -j DROP; done; done; }
powrot() { # od chwili $1 (hh:mm:ss) do pierwszego online / AUTH
  local o=$(awk -v t="$1" '$1>=t && $3=="halauncher/tv_test/status" && $4=="online" {print $1; exit}' /tmp/mqtt.log) h=$(awk -v t="$1" '$1>=t && /AUTH ok/ {print $1; exit}' /tmp/mock.log)
  echo "MQTT: ${o:-brak}, HA: ${h:-brak} (od $1)"; }
ruch -A; sleep 70; ruch -D; T=$(date +%H:%M:%S); sleep 65; say "  powrot $(powrot $T)"
sleep 60; say "  status po kolejnej minucie: $(ms status); historia: $(awk -v t="$T" '$1>=t && $3=="halauncher/tv_test/status" {printf "%s=%s ", $1, $4}' /tmp/mqtt.log)"; pub
say "--- 8. zerwana siec w uspieniu; powrot liczony od obudzenia"
adb shell input keyevent 223; sleep 2; ruch -A; sleep 100; ruch -D; T=$(date +%H:%M:%S); adb shell input keyevent 224; sleep 30; say "  powrot $(powrot $T)"; pub
say "--- 8b. uspienie i pobudka przy dobrej sieci: polaczenia maja zostac"
N=$(grep -c "AUTH ok" /tmp/mock.log); L=$(grep -c "tv_test/status" /tmp/mqtt.log); adb shell input keyevent 223; sleep 10; adb shell input keyevent 224; sleep 25; say "  nowych logowan do HA: $(( $(grep -c 'AUTH ok' /tmp/mock.log) - N )), zmian statusu MQTT: $(( $(grep -c 'tv_test/status' /tmp/mqtt.log) - L ))"
say "--- 9. Wi-Fi i komorka wylaczone na 40 s"
adb shell svc wifi disable; adb shell svc data disable; sleep 40; adb shell svc wifi enable; adb shell svc data enable; T=$(date +%H:%M:%S); sleep 45; say "  powrot $(powrot $T)"; crash siec; pub

if [ "$ROOT" = 0 ]; then say "--- 10. otwarcie launchera po aktualizacji z Ustawien"
adb shell am force-stop $P; prefs config | sed "s#</map>#<long name=\"updating\" value=\"$(date +%s)000\" /></map>#" > /tmp/c3.xml; adb shell "cat > /data/data/$P/shared_prefs/config.xml" < /tmp/c3.xml
adb shell am start -n $P/.MainActivity >/dev/null; sleep 6; timeout 300 $ADB install -r $NOWY | tail -1 | tee -a $R; sleep 12; say "  po: $(top)"; pub; fi

say "--- 11. ponowny start urzadzenia: licznik ma zostac"
adb shell am start -n $P/.MainActivity >/dev/null; sleep 7; A=$(sek); otworz; sleep 70; T=$(date +%H:%M:%S); timeout 30 $ADB reboot; stop_licz; sleep 20
for i in $(seq 1 60); do [ "$(timeout 5 $ADB shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 3; done
say "  wystartowal po $i probach"; sleep 50; stan "po starcie"; say "  powrot $(powrot $T)"; adb shell am start -n $P/.MainActivity >/dev/null; sleep 8; wynik
key 82; sleep 3; key 20 20 20 20 20; shot 4-czas-korzystania 3
adb root >/dev/null; sleep 4; prefs usage | tee -a $R; echo >> $R
crash koniec
adb logcat -d -b crash | head -60 > $O/crash.txt; adb logcat -d | grep -iE "halauncher|AndroidRuntime" | tail -300 | cut -c1-300 > $O/logcat.txt
adb shell dumpsys usagestats | grep -E "type=(MOVE_TO|ACTIVITY_RES|ACTIVITY_PAU|SCREEN_|DEVICE_)" | tail -80 | cut -c1-200 > $O/zdarzenia-po.txt
say "KONIEC"; pub; kill $MOCK; pkill mosquitto_sub; true

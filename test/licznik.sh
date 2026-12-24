#!/bin/bash
# Licznik czasu, wygaszacz, usypianie, powrót połączenia, start po aktualizacji: 1.0.43 z GitHuba -> nowa wersja
P=pl.kamil.halauncher; O=$PWD/out; mkdir -p $O; R=$O/raport.txt; NOWY=$PWD/app/build/outputs/apk/release/app-release.apk
ADB=$(command -v adb); adb() { timeout 60 $ADB "$@"; }
pub() { ( cd $O && { [ -d .git ] || git init -q; } && git add -A && git -c user.name=test -c user.email=noreply@anthropic.com commit -qm "wyniki" --allow-empty && timeout 60 git push -q -f "$GH_URL" HEAD:refs/heads/$GH_BR ) >/dev/null 2>&1; }
say() { echo "$(date +%H:%M:%S) $*" | tee -a $R; }
shot() { sleep ${2:-2}; adb exec-out screencap -p > $O/$1.png; }
key() { for k in "$@"; do adb shell input keyevent $k; sleep 0.4; done; }
ms() { mosquitto_sub -h 127.0.0.1 -p 1884 -u tv -P haslo -C 1 -W 4 -t "halauncher/tv_test/$1" 2>/dev/null; }
mp() { mosquitto_pub -h 127.0.0.1 -p 1884 -u tv -P haslo -t "halauncher/tv_test/$1" -m "$2"; }
sek() { ms usage/$SL | awk '{printf "%d", $1*3600+0.5}'; }
wer() { adb shell dumpsys package $P | grep -m1 versionName | tr -d ' \r'; }
stan() { say "  $1: $(wer) proces=$(adb shell pidof $P | tr -d '\r') usluga=$(adb shell dumpsys activity services $P | grep -c 'ServiceRecord.*HaService') status=$(ms status) aplikacja=$(ms app) ekran=$(ms screen)"; }
top() { adb shell dumpsys activity activities | grep -E "mResumedActivity|topResumedActivity|ResumedActivity" | head -1 | grep -oE "[a-zA-Z0-9_.]+/[A-Za-z0-9_.]+" | head -1; }
budz() { adb shell dumpsys power | grep -m1 -oE "mWakefulness=[A-Za-z]+"; }
wygaszacz() { # start wygaszacza dowolnym działającym sposobem
  adb shell cmd dreams start-dreaming >/dev/null 2>&1; sleep 3; [ "$(budz)" = "mWakefulness=Dreaming" ] && { echo cmd; return; }
  adb shell am start -n com.android.systemui/.Somnambulator >/dev/null 2>&1; sleep 4; [ "$(budz)" = "mWakefulness=Dreaming" ] && { echo somnambulator; return; }
  adb shell settings put system screen_off_timeout 10000; for i in 1 2 3 4 5 6 7 8; do sleep 3; [ "$(budz)" = "mWakefulness=Dreaming" ] && { adb shell settings put system screen_off_timeout 1800000; echo "czas bezczynnosci"; return; }; done
  adb shell settings put system screen_off_timeout 1800000; echo "NIE UDALO SIE ($(budz))"; }
otworz() { mp app/set $X; }
dom() { adb shell am start -n $P/.MainActivity >/dev/null; sleep 7; }
ostatni() { grep -E "$1" /tmp/mqtt.log | tail -1; }
crash() { say "  awarie=$(adb logcat -d -b crash | grep -c "Process: $P") anr=$(adb logcat -d | grep -c "ANR in $P") ($1)"; }

say "=== API $(adb shell getprop ro.build.version.sdk | tr -d '\r')"; adb root | tee -a $R; sleep 5; adb wait-for-device
python3 test/mock_ha.py & MOCK=$!
mosquitto_sub -h 127.0.0.1 -p 1884 -u tv -P haslo -F '@H:@M:@S %r %t %p' -t '#' > /tmp/mqtt.log &
curl -sL -o /tmp/43.apk https://github.com/kamil382/ha-tv-launcher/releases/download/v1.0.43/ha-tv-launcher.apk
timeout 300 $ADB install /tmp/43.apk | tail -1 | tee -a $R
for o in SYSTEM_ALERT_WINDOW GET_USAGE_STATS REQUEST_INSTALL_PACKAGES; do adb shell appops set $P $o allow; done
adb shell settings put system screen_off_timeout 1800000; adb shell settings put secure screensaver_enabled 1
DR=$(adb shell cmd package query-services --brief -a android.service.dreams.DreamService 2>/dev/null | grep / | tr -d ' \r' | head -5 | tr '\n' ' '); say "  wygaszacze: $DR ustawiony: $(adb shell settings get secure screensaver_components | tr -d '\r')"
[ "$(adb shell settings get secure screensaver_components | tr -d '\r')" = null ] && [ -n "$DR" ] && adb shell settings put secure screensaver_components ${DR%% *}
for X in com.google.android.youtube.tv com.google.android.videos com.google.android.play.games com.android.vending; do adb shell pm list packages | tr -d '\r' | grep -qx "package:$X" && break; done
adb logcat -c; adb logcat -b crash -c
adb shell am start -n $P/.MainActivity >/dev/null; adb forward tcp:8765 tcp:8765; sleep 8
say "  zapis: $(curl -s -m 40 -o /dev/null -w "%{http_code}" -X POST http://127.0.0.1:8765/save --data-urlencode url=http://10.0.2.2:8123 --data-urlencode token=dobry-token --data-urlencode 'tiles=light.salon' --data-urlencode 'sensors=sensor.prad' --data-urlencode "device_name=Tv test" --data-urlencode mqtt_host=10.0.2.2 --data-urlencode mqtt_user=tv --data-urlencode mqtt_pass=haslo)"
sleep 10; stan "stara wersja"
say "--- 1. stara wersja: 60 s aplikacji $X, 90 s wygaszacza, 20 s aplikacji"
otworz; sleep 60; say "  na wierzchu: $(top)"; shot 1-aplikacja 0
say "  wygaszacz: $(wygaszacz)"; sleep 20; shot 2-wygaszacz 0; say "  $(budz), aplikacja=$(ms app)"; sleep 60; key 22; sleep 20; say "  po przycisku: $(budz) $(top)"; dom
SL=$(grep -oE 'halauncher/tv_test/usage/[a-z0-9_]+/attr .*' /tmp/mqtt.log | grep "\"$X\"" | tail -1 | sed -E 's#halauncher/tv_test/usage/([a-z0-9_]+)/attr.*#\1#')
say "  stara wersja liczy: $(grep -oE 'usage/[a-z0-9_]+ [0-9.]+' /tmp/mqtt.log | sort -k1,1 -s | awk '{v[$1]=$2} END {for(k in v) printf "%s=%d s  ", k, v[k]*3600}')  (czujnik: $SL)"
adb shell dumpsys usagestats | grep -E "type=(MOVE_TO|ACTIVITY_RES|ACTIVITY_PAU|SCREEN_|DEVICE_)" | tail -60 | cut -c1-220 > $O/zdarzenia.txt; pub

say "--- 2. smieciowe czujniki po starej wersji"
adb shell am force-stop $P; adb exec-out cat /data/data/$P/shared_prefs/config.xml > /tmp/c.xml
python3 - <<'PY' | tee -a $R
import re,json,html
s=open("/tmp/c.xml").read(); m=re.search(r'<string name="usage_known">(.*?)</string>',s)
k=json.loads(html.unescape(m.group(1))) if m else {}
k.update({"com.google.android.apps.tv.dreamx":"com.google.android.apps.tv.dreamx","com.google.android.packageinstaller":"Instalator pakietu","com.google.android.permissioncontroller":"Kontroler uprawnień","com.dmp.ngsp.dmpandroid":"com.dmp.ngsp.dmpandroid","com.netflix.ninja":"Netflix"})
e='<string name="usage_known">%s</string>'%html.escape(json.dumps(k,ensure_ascii=False))
s=s.replace(m.group(0),e) if m else s.replace("</map>",e+"</map>")
open("/tmp/c2.xml","w").write(s); print("  znane:",k)
PY
[ -s /tmp/c2.xml ] && adb shell "cat > /data/data/$P/shared_prefs/config.xml" < /tmp/c2.xml
dom; sleep 12; say "  encje przed: $(mosquitto_sub -h 127.0.0.1 -p 1884 -u tv -P haslo -W 3 -v -t 'homeassistant/#' | grep -oE 'czas_[a-z0-9_]+/config' | tr '\n' ' ')"
adb shell am force-stop $P; sleep 1; dom; pub

say "--- 3. aktualizacja: usluga ma wstac sama, czas odtworzony bez wygaszacza (powinno byc ok. 85 s)"
timeout 300 $ADB install -r $NOWY | tail -1 | tee -a $R; T0=$(date +%s)
for i in $(seq 1 30); do [ "$(ostatni 'tv_test/status' | awk '{print $4}')" = online ] && adb shell dumpsys activity services $P | grep -q 'ServiceRecord.*HaService' && break; sleep 1; done
say "  usluga i MQTT po $(( $(date +%s) - T0 )) s"; stan "po aktualizacji"; say "  na wierzchu: $(top)"
sleep 25; say "  czas: $(sek) s"
say "  encje po: $(mosquitto_sub -h 127.0.0.1 -p 1884 -u tv -P haslo -W 3 -v -t 'homeassistant/#' | grep -oE 'czas_[a-z0-9_]+/config' | tr '\n' ' ')"
say "  usuniete z REST: $(grep -oE 'DELETE .*' /tmp/mock.log | sort -u | tr '\n' ' ')"; pub

say "--- 4. 40 s aplikacji, 60 s wygaszacza, 20 s aplikacji (powinno przybyc ok. 65 s)"
A=$(sek); otworz; sleep 40; say "  wygaszacz: $(wygaszacz)"; sleep 25; say "  $(budz), aplikacja=$(ms app), ekran=$(ms screen), wybor=$(ms app_select)"; sleep 28; key 22; sleep 5; say "  po przycisku: $(budz), aplikacja=$(ms app)"; sleep 15; dom
B=$(sek); say "  przybylo $((B-A)) s"; pub

say "--- 5. 30 s aplikacji, 60 s uspienia, 20 s aplikacji (powinno przybyc ok. 55 s)"
A=$(sek); otworz; sleep 30; adb shell input keyevent 223; sleep 6; say "  $(budz), aplikacja=$(ms app), ekran=$(ms screen)"; sleep 54; adb shell input keyevent 224; sleep 6; say "  $(budz), aplikacja=$(ms app), ekran=$(ms screen)"; sleep 14; dom
B=$(sek); say "  przybylo $((B-A)) s"; pub

say "--- 6. zabity proces w trakcie ogladania: 20 s + 40 s (powinno przybyc ok. 65 s)"
A=$(sek); otworz; sleep 20; adb shell "kill -9 \$(pidof $P)"; sleep 40; stan "po zabiciu"; dom
B=$(sek); say "  przybylo $((B-A)) s"; pub

say "--- 7. zerwana siec na 70 s (broker i HA milcza), potem powrot"
ruch() { for p in 1883 8123; do for d in dport sport; do sudo iptables $1 INPUT -i lo -p tcp --$d $p -j DROP; done; done; }
powrot() { # od chwili $1 (hh:mm:ss) do pierwszego online / AUTH
  local o=$(awk -v t="$1" '$1>=t && $3=="halauncher/tv_test/status" && $4=="online" {print $1; exit}' /tmp/mqtt.log) h=$(awk -v t="$1" '$1>=t && /AUTH ok/ {print $1; exit}' /tmp/mock.log)
  echo "MQTT: ${o:-brak}, HA: ${h:-brak} (od $1)"; }
ruch -A; sleep 70; ruch -D; T=$(date +%H:%M:%S); sleep 65; say "  powrot $(powrot $T)"
sleep 60; say "  status po kolejnej minucie: $(ms status); historia: $(awk -v t="$T" '$1>=t && $3=="halauncher/tv_test/status" {printf "%s=%s ", $1, $4}' /tmp/mqtt.log)"; pub
say "--- 8. to samo w uspieniu; powrot liczony od obudzenia"
adb shell input keyevent 223; sleep 2; ruch -A; sleep 100; ruch -D; T=$(date +%H:%M:%S); adb shell input keyevent 224; sleep 40; say "  powrot $(powrot $T)"
say "--- 9. Wi-Fi wylaczone na 40 s"
adb shell svc wifi disable; adb shell svc data disable; sleep 40; adb shell svc wifi enable; adb shell svc data enable; T=$(date +%H:%M:%S); sleep 45; say "  powrot $(powrot $T)"; crash siec; pub

say "--- 10. otwarcie launchera po aktualizacji z Ustawien"
adb shell am start -n $P/.MainActivity >/dev/null; sleep 3; adb shell am force-stop $P; adb exec-out cat /data/data/$P/shared_prefs/config.xml | sed "s#</map>#<long name=\"updating\" value=\"$(date +%s)000\" /></map>#" > /tmp/c3.xml; adb shell "cat > /data/data/$P/shared_prefs/config.xml" < /tmp/c3.xml
adb shell input keyevent 3; sleep 4; say "  przed: $(top)"; adb shell am start -n $P/.MainActivity >/dev/null; sleep 4; timeout 300 $ADB install -r $NOWY | tail -1 | tee -a $R; sleep 12; say "  po: $(top)"; shot 3-po-aktualizacji 0; pub

say "--- 11. ponowny start urzadzenia: licznik ma zostac"
adb forward tcp:8765 tcp:8765 >/dev/null; dom; A=$(sek); otworz; sleep 70; say "  przed startem: $A s + 70 s"; T=$(date +%H:%M:%S); timeout 30 $ADB reboot; sleep 20
for i in $(seq 1 60); do [ "$(timeout 5 $ADB shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 3; done
say "  wystartowal po $i probach"; sleep 45; stan "po starcie"; say "  powrot $(powrot $T)"; sleep 20; B=$(sek); say "  licznik: $B s (przybylo $((B-A)) s)"
adb forward tcp:8765 tcp:8765 >/dev/null; adb shell am start -n $P/.MainActivity >/dev/null; sleep 8; key 82; sleep 3; key 20 20 20 20 20; shot 4-czas-korzystania 3
adb root >/dev/null; sleep 4; adb exec-out cat /data/data/$P/shared_prefs/usage.xml | tee -a $R; echo >> $R
crash koniec
adb logcat -d -b crash | head -60 > $O/crash.txt; adb logcat -d | grep -iE "halauncher|AndroidRuntime" | tail -300 | cut -c1-300 > $O/logcat.txt
adb shell dumpsys usagestats | grep -E "type=(MOVE_TO|ACTIVITY_RES|ACTIVITY_PAU|SCREEN_|DEVICE_)" | tail -80 | cut -c1-220 > $O/zdarzenia-po.txt
cp /tmp/mock.log $O/; tail -c 60000 /tmp/mqtt.log > $O/mqtt.log; say "KONIEC"; pub; kill $MOCK; pkill mosquitto_sub; true

#!/bin/bash
# Wspólny początek testów: stara wersja 1.0.43 z GitHuba, udawany HA, broker, aplikacja testowa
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
curl -sL -o /tmp/43.apk https://github.com/kamil382/ha-tv-launcher/releases/download/v1.0.48/ha-tv-launcher.apk
timeout 300 $ADB install /tmp/43.apk | tail -1 | tee -a $R
for o in SYSTEM_ALERT_WINDOW GET_USAGE_STATS REQUEST_INSTALL_PACKAGES; do adb shell appops set $P $o allow; done
adb shell appops write-settings
adb shell settings put system screen_off_timeout 1800000; adb shell settings put global stay_on_while_plugged_in 0; adb shell svc power stayon false; adb shell dumpsys battery set ac 1
for s in "screensaver_enabled 1" "screensaver_activate_on_sleep 1" "sleep_timeout -1" "screensaver_components com.android.dreams.basic/.Colors"; do adb shell settings put secure $s; done
adb shell device_config put attention_manager_service keep_screen_on_enabled false >/dev/null 2>&1   # Android 14: inaczej po przyciemnieniu nie wstaje wygaszacz
lista() { adb shell cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.$1 2>/dev/null | tr -d ' \r' | grep / | cut -d/ -f1 | sort -u; }
adb logcat -c; adb logcat -b crash -c
adb shell am start -n $P/.MainActivity >/dev/null; adb forward tcp:8765 tcp:8765; sleep 8
say "  zapis: $(curl -s -m 40 -o /dev/null -w "%{http_code}" -X POST http://127.0.0.1:8765/save --data-urlencode url=http://10.0.2.2:8123 --data-urlencode token=dobry-token --data-urlencode 'tiles=light.salon' --data-urlencode 'sensors=sensor.prad' --data-urlencode "device_name=Tv test" --data-urlencode mqtt_host=10.0.2.2 --data-urlencode mqtt_user=tv --data-urlencode mqtt_pass=haslo)"
sleep 10; stan "stara wersja"
for f in app/build/outputs/apk/release/film-*.apk; do timeout 200 $ADB install $f | tail -1; done

timeout 200 $ADB install $(ls app/build/outputs/apk/release/film-jeden*.apk | head -1) | tail -1
FILM=pl.test.film/.Film
adb shell settings put secure enabled_accessibility_services $P/$P.HomeWatcher; adb shell settings put secure accessibility_enabled 1; sleep 4
# udaje telewizor: po wlaczeniu system pokazuje fabryczny launcher, a ten po 1,2 s przechodzi na "HDMI" (aplikacja testowa)
tvon() { adb shell am start -n $FILM >/dev/null; sleep 3; adb shell input keyevent 223; sleep 6; adb shell "input keyevent 224; sleep 0.5; am start -a android.intent.action.MAIN -c android.intent.category.HOME >/dev/null; $1"; sleep $2; }
while [ "$(adb shell cut -d. -f1 /proc/uptime | tr -d '\r')" -lt 100 ]; do sleep 3; done
for w in stara nowa; do [ $w = nowa ] && { timeout 200 $ADB install -r $NOWY | tail -1; sleep 5; adb shell settings put secure accessibility_enabled 0;  adb shell settings put secure enabled_accessibility_services $P/$P.HomeWatcher; adb shell settings put secure accessibility_enabled 1; sleep 5; }
say "--- $w"; adb shell input keyevent 3; sleep 4; say "  Home na pilocie -> $(top)"
tvon "sleep 1.2; am start -n $FILM >/dev/null" 9; say "  wlaczenie, TV przechodzi na HDMI -> $(top)"
tvon "true" 3; say "  wlaczenie, TV zostaje na Home: po 3 s $(top)"; sleep 5; say "     po 8 s $(top)"; sleep 5; adb shell input keyevent 3; sleep 2; say "  Home na pilocie -> $(top)"; done
if [ "$ROOT" = 0 ]; then say "--- wybrane wejscie"; adb shell am force-stop $P; prefs config | sed 's#</map>#<string name="wake_input">com.x/.Hdmi/HW3</string></map>#' > /tmp/c.xml; adb shell "cat > /data/data/$P/shared_prefs/config.xml" < /tmp/c.xml
adb shell am start -n $P/.MainActivity >/dev/null; sleep 5; adb uninstall com.google.android.videos >/dev/null 2>&1; adb shell settings put secure accessibility_enabled 0; adb shell settings put secure enabled_accessibility_services $P/$P.HomeWatcher; adb shell settings put secure accessibility_enabled 1; sleep 5; adb shell input keyevent 223; sleep 6; adb logcat -c; adb shell input keyevent 224; sleep 8; say "  launcher przed uspieniem -> $(top)"; adb logcat -d | grep -i "START u0.*android.media.tv" | cut -c1-230 | tee -a $R
sleep 6; adb logcat -c; tvon "true" 8; adb logcat -d | grep -i "START u0.*android.media.tv" | cut -c1-230 | tee -a $R; say "  system otwiera Home -> $(top)"; sleep 8; adb shell input keyevent 3; sleep 8; say "  Home pozniej -> $(top)"; fi
adb shell am start -n $P/.MainActivity >/dev/null; sleep 2; key 82; sleep 3; key 20 20 20 20 20 20; shot s-opcja 2
crash koniec; adb logcat -d -b crash | head -40 > $O/crash.txt; say KONIEC; pub; kill $MOCK; pkill mosquitto_sub; true

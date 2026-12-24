#!/bin/bash
# Test launchera w emulatorze: zrzuty ekranu + sprawdzenia -> out/
P=pl.kamil.halauncher; O=$PWD/out; mkdir -p $O; R=$O/raport.txt
ADB=$(command -v adb); adb() { timeout 60 $ADB "$@"; }   # nic nie może zawiesić całego testu
CURL=$(command -v curl); curl() { $CURL -m 40 "$@"; }
pub() { ( cd $O && { [ -d .git ] || git init -q; } && git add -A && git -c user.name=test -c user.email=noreply@anthropic.com commit -qm "wyniki" --allow-empty && [ -n "$GH_URL" ] && timeout 60 git push -q -f "$GH_URL" HEAD:refs/heads/$GH_BR ) >/dev/null 2>&1; }
say() { echo "$*" | tee -a $R; }
shot() { sleep ${2:-2}; adb exec-out screencap -p > $O/$1.png; }
key() { for k in "$@"; do adb shell input keyevent $k; sleep 0.4; done; }
top() { adb shell dumpsys activity activities | grep -E "mResumedActivity|topResumedActivity|ResumedActivity" | head -1 | grep -oE "$P/\.[A-Za-z]+|[a-z.]+/[A-Za-z.]+" | head -1; }
save() { curl -s -o /dev/null -w "%{http_code}" -X POST http://127.0.0.1:8765/save "$@"; }
crash() { local n=$(adb logcat -d -b crash | grep -c "Process: $P"); local a=$(adb logcat -d | grep -c "ANR in $P"); say "  awarie=$n anr=$a ($1)"; }
HA=http://10.0.2.2:8123
say "=== API $(adb shell getprop ro.build.version.sdk) $(adb shell wm size) $(adb shell wm density | head -1)"
mkdir -p /tmp/hls/szeroka /tmp/hls/stara
python3 - <<'PY'
from PIL import Image, ImageDraw
for n,w,h in (("szeroka",1280,720),("stara",640,480)):
    im=Image.new("RGB",(w,h),(40,90,60)); d=ImageDraw.Draw(im); r=h*.42
    d.ellipse([w/2-r,h/2-r,w/2+r,h/2+r],outline=(255,255,255),width=10); d.rectangle([4,4,w-5,h-5],outline=(255,80,80),width=6); im.save(f"/tmp/{n}.png")
PY
for n in szeroka stara; do ffmpeg -nostdin -loglevel error -re -loop 1 -framerate 15 -i /tmp/$n.png -f lavfi -i "testsrc=size=120x90:rate=15" -filter_complex "[0][1]overlay=30:30,format=yuv420p" -c:v libx264 -profile:v baseline -preset ultrafast -g 15 -f hls -hls_time 1 -hls_list_size 6 -hls_flags delete_segments /tmp/hls/$n/index.m3u8 & done
python3 test/mock_ha.py & MOCK=$!
python3 test/evil.py &
( cd /tmp/mtx && ./mediamtx >/tmp/mtx.log 2>&1 ) & sleep 2
printf 'log:\n  level: info\n  exec: trace\n  streams: trace\n  ffmpeg: trace\napi:\n  listen: ":1984"\nrtsp:\n  listen: ":8555"\nwebrtc:\n  listen: ":8556"\nstreams:\n  podjazd: rtsp://127.0.0.1:8554/alaw\n' > /tmp/go2rtc.yaml
/tmp/go2rtc -config /tmp/go2rtc.yaml >/tmp/go2rtc.log 2>&1 &
ffmpeg -nostdin -loglevel error -re -f lavfi -i "testsrc2=size=1280x720:rate=15" -f lavfi -i "sine=frequency=440" -c:v libx264 -profile:v baseline -preset ultrafast -pix_fmt yuv420p -g 15 -bsf:v dump_extra -c:a aac -ar 44100 -f rtsp -rtsp_transport tcp rtsp://127.0.0.1:8554/ogrod &
ffmpeg -nostdin -loglevel error -re -f lavfi -i "testsrc=size=640x360:rate=15" -f lavfi -i "sine=frequency=440" -c:v libx264 -profile:v baseline -preset ultrafast -pix_fmt yuv420p -g 15 -bsf:v dump_extra -c:a pcm_alaw -ar 8000 -f rtsp -rtsp_transport tcp rtsp://127.0.0.1:8554/alaw &
mosquitto_sub -h 127.0.0.1 -p 1883 -u tv -P haslo -v -t '#' > /tmp/mqtt.log &
timeout 300 $ADB install -r app/build/outputs/apk/release/app-release.apk
for o in SYSTEM_ALERT_WINDOW GET_USAGE_STATS REQUEST_INSTALL_PACKAGES; do adb shell appops set $P $o allow; done
adb shell settings put global window_animation_scale 0
adb logcat -c; adb logcat -b crash -c
adb shell am start -n $P/.MainActivity; adb forward tcp:8765 tcp:8765
shot 01-pierwsze-uruchomienie 8

pub; say "--- konfiguracja"
CAMS=$'camera.szeroka\ncamera.stara\ngo2rtc:podjazd\nOgrod | rtsp://admin:TajneHaslo1@HOSTIP:8554/ogrod\nMartwa | rtsp://HOSTIP:5999/x'; IP=$(hostname -I | awk '{print $1}'); CAMS=${CAMS//HOSTIP/$IP}
say "  zapis: $(save --data-urlencode "url=$HA" --data-urlencode token=dobry-token --data-urlencode $'tiles=light.salon\nlight.kuchnia\nswitch.ledy\ncover.roleta\nscene.seans\nswitch.brak_w_ha' --data-urlencode $'sensors=sensor.prad\nsensor.bateria\nsensor.kominek\nbinary_sensor.drzwi\nbinary_sensor.ruch' --data-urlencode "cameras=$CAMS" --data-urlencode go2rtc=http://$IP:1984 --data-urlencode "device_name=Tv test" --data-urlencode mqtt_host=10.0.2.2 --data-urlencode mqtt_user=tv --data-urlencode mqtt_pass=haslo)"
shot 02-ekran-glowny 8
curl -s -X POST -d '123456.7' http://127.0.0.1:8123/set/sensor.kominek; curl -s -X POST -d 'on' http://127.0.0.1:8123/set/binary_sensor.ruch; shot 02b-dluzsza-wartosc 1; curl -s -X POST -d '15.9' http://127.0.0.1:8123/set/sensor.kominek
if [ -f test/tylko.sh ]; then . test/tylko.sh; pub; kill -9 $MOCK; pkill go2rtc; pkill ffmpeg; pkill mediamtx; pkill mosquitto_sub; pkill -f evil.py; exit 0; fi
key 20 20 20; shot 03-ekran-glowny-nizej
key 19 19 19 19 19
pub; say "--- bezpieczenstwo strony konfiguracji"
curl -s http://127.0.0.1:8765/ > $O/strona.html
say "  haslo RTSP widoczne na stronie: $(grep -c TajneHaslo1 $O/strona.html) linii"
say "  zapis z obcej strony (Origin): $(curl -s -o /dev/null -w '%{http_code}' -X POST -H 'Origin: http://zla-strona.pl' --data-urlencode 'event=tv_launcher_notify' http://127.0.0.1:8765/save)"
( exec 3<>/dev/tcp/127.0.0.1/8765; sleep 12 ) & sleep 1
say "  czas strony przy zawieszonym innym polaczeniu: $(curl -s -o /dev/null -w '%{time_total}' http://127.0.0.1:8765/) s"
wait $! 2>/dev/null

pub; say "--- zmiana ze strony, gdy na TV otwarte sa Ustawienia"
adb shell input keyevent 82; sleep 4; say "  na wierzchu: $(top)"
shot 04-ustawienia 2
say "  zapis: $(save --data-urlencode $'tiles=light.salon\nswitch.nowy\nlight.kuchnia\nswitch.ledy\ncover.roleta\nscene.seans\nswitch.brak_w_ha')"
key 4; shot 05-po-zmianie-ze-strony 4

pub; say "--- ustawienia, kolejne ekrany"
adb shell input keyevent 82; sleep 3
for i in 1 2 3 4 5 6 7 8 9; do key 20; shot 06-ustawienia-$i 1; done
[ -f test/ustawienia.sh ] && . test/ustawienia.sh
key 4 4; sleep 1

pub; say "--- kamery"
adb shell am force-stop $P; adb shell am start -n $P/.MainActivity; sleep 7
curl -s -X POST -d '{"command":"all_cameras"}' http://127.0.0.1:8123/fire/tv_launcher_command; shot 07-wszystkie-kamery 25
say "  na wierzchu: $(top)"
key 22 22 23; shot 07b-go2rtc-3s 2; shot 07c-go2rtc-14s 10; shot 07d-go2rtc-45s 28; curl -s http://127.0.0.1:1984/api/streams > $O/streams.json; key 4; shot 07e-siatka-po-powrocie 12; key 20 20 21; key 23; shot 07f-rtsp-przez-go2rtc 14; key 4; sleep 2; key 19 21 21 22; key 23; shot 08-kamera-4na3 10
key 20; shot 09-pip 10
crash kamery
curl -s -X POST -d '{"title":"Dzwonek","message":"Ktos jest przy furtce","duration":8}' http://127.0.0.1:8123/fire/tv_launcher_notify >/dev/null
curl -s -X POST -d '{"title":"Pralka","message":"Pranie gotowe","duration":8}' http://127.0.0.1:8123/fire/tv_launcher_notify >/dev/null
adb shell am start -n $P/.MainActivity >/dev/null; sleep 1; key 82; sleep 3
curl -s -X POST -d '{"title":"Dzwonek","message":"Ktos jest przy furtce","duration":9}' http://127.0.0.1:8123/fire/tv_launcher_notify >/dev/null
curl -s -X POST -d '{"title":"Pralka","message":"Pranie gotowe","duration":9}' http://127.0.0.1:8123/fire/tv_launcher_notify >/dev/null
shot 10-powiadomienia-nad-aplikacja 1
curl -s -X POST -d '{"close_cameras":true}' http://127.0.0.1:8123/fire/tv_launcher_notify >/dev/null
key 4; sleep 2

pub; say "--- zdjecia -> obraz na zywo (zielony = na zywo, niebieski = zdjecie)"
touch /tmp/nolive; curl -s -X POST -d '{"command":"all_cameras"}' http://127.0.0.1:8123/fire/tv_launcher_command; sleep 6; key 23; shot 10b-pelny-ekran-zdjecia 8
rm -f /tmp/nolive; shot 10c-powrot-na-zywo-pelny 30; key 4; shot 10d-powrot-do-siatki 12; key 4; sleep 2

pub; say "--- historia"
key 19 19 19 19 19 19 21 21 21 21 21 19; key 23; say "  na wierzchu: $(top)"; shot 11-historia-24h 8
key 22 23; shot 12-historia-7dni 40; key 22 23; shot 12b-historia-7dni 45
say "  na wierzchu po 7 dniach: $(top)"
adb shell dumpsys meminfo $P | grep -E "TOTAL|Java Heap" | head -2 | tee -a $R
crash historia
key 4; sleep 2

pub; say "--- utrata polaczenia z HA"
touch /tmp/hold; curl -s -X POST -d '{"camera":"camera.szeroka","camera_duration":0}' http://127.0.0.1:8123/fire/tv_launcher_notify >/dev/null; sleep 2
kill -9 $MOCK; rm -f /tmp/hold; shot 13-ha-niedostepny 3
python3 test/mock_ha.py & MOCK=$!
shot 14-ha-wrocil 45
curl -s -X POST -d '{"close_cameras":true}' http://127.0.0.1:8123/fire/tv_launcher_notify >/dev/null

pub; say "--- zly token: liczba prob logowania w 60 s"
save --data-urlencode token=zly-token >/dev/null; A=$(grep -c "AUTH ZLY" /tmp/mock.log); sleep 60; say "  prob: $(( $(grep -c 'AUTH ZLY' /tmp/mock.log) - A ))"
shot 15-zly-token 1
save --data-urlencode token=dobry-token >/dev/null; sleep 4
pub; say "--- podmiana adresu HA bez podania tokenu"
save --data-urlencode url=http://$(hostname -I | awk "{print \$1}"):9999 >/dev/null; sleep 12
say "  token wyslany obcemu serwerowi: $(grep -c 'dobry-token' /tmp/evil.log 2>/dev/null)"
save --data-urlencode "url=$HA" --data-urlencode token=dobry-token >/dev/null; sleep 4
pub; say "--- MQTT"
say "  encje: $(grep -oE '^homeassistant/[a-z_]+/[a-z_0-9]+/[a-z_0-9]+/config' /tmp/mqtt.log | sort -u | wc -l), aplikacja=$(grep -E '/app ' /tmp/mqtt.log | tail -1), wybor=$(grep -E '/app_select ' /tmp/mqtt.log | tail -1)"
save --data-urlencode "device_name=Tv salon" >/dev/null; sleep 12
mosquitto_sub -h 127.0.0.1 -u tv -P haslo -W 3 -v -t 'homeassistant/#' | awk '{print $1}' | cut -d/ -f3 | sort | uniq -c | tee -a $R
say "  status starej nazwy: $(mosquitto_sub -h 127.0.0.1 -u tv -P haslo -W 3 -v -t 'halauncher/tv_test/status')"
crash koniec
adb logcat -d -b crash | head -60 > $O/crash.txt
adb logcat -d | grep -iE "halauncher|AndroidRuntime" | tail -200 > $O/logcat.txt
grep -E "ID_REUSE|HISTORY|CALL" /tmp/mock.log | tail -20 >> $R; cp /tmp/mock.log /tmp/mtx.log /tmp/go2rtc.log $O/; adb logcat -d | grep -iE "NuPlayer|ACodec|OMX|MediaCodec|GenericSource|HTTPLive|rtsp|MediaPlayer" | tail -400 > $O/media.txt; tail -c 40000 /tmp/mqtt.log > $O/mqtt.log
pub; kill -9 $MOCK; pkill go2rtc; pkill ffmpeg; pkill mediamtx; pkill mosquitto_sub; pkill -f evil.py; true

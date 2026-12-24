#!/bin/bash
# Która droga z go2rtc do odtwarzacza Androida działa? Każda „kamera” = inny adres tego samego obrazu.
P=pl.kamil.halauncher; O=$PWD/out; mkdir -p $O; R=$O/raport.txt; IP=$(hostname -I | awk '{print $1}')
pub() { ( cd $O && { [ -d .git ] || git init -q; } && git add -A && git -c user.name=test -c user.email=noreply@anthropic.com commit -qm "wyniki" --allow-empty && timeout 60 git push -q -f "$GH_URL" HEAD:refs/heads/$GH_BR ) >/dev/null 2>&1; }
shot() { sleep ${2:-2}; timeout 60 adb exec-out screencap -p > $O/$1.png; pub; }
( cd /tmp/mtx && ./mediamtx >/tmp/mtx.log 2>&1 ) & sleep 2
ffmpeg -nostdin -loglevel error -re -f lavfi -i "testsrc2=size=640x360:rate=15" -f lavfi -i "sine=frequency=440" -c:v libx264 -profile:v baseline -preset ultrafast -pix_fmt yuv420p -g 15 -bsf:v dump_extra -c:a aac -ar 44100 -f rtsp -rtsp_transport tcp rtsp://127.0.0.1:8554/ogrod &
printf 'log:\n  level: trace\napi:\n  listen: ":1984"\nrtsp:\n  listen: ":8555"\nwebrtc:\n  listen: ":8556"\nstreams:\n  podjazd: rtsp://127.0.0.1:8554/ogrod\n  obraz: rtsp://127.0.0.1:8554/ogrod#media=video\n' > /tmp/go2rtc.yaml
/tmp/go2rtc -config /tmp/go2rtc.yaml >/tmp/go2rtc.log 2>&1 &
timeout 300 adb install -r app/build/outputs/apk/release/app-release.apk
adb shell appops set $P SYSTEM_ALERT_WINDOW allow
adb logcat -c; adb shell am start -n $P/.MainActivity; adb forward tcp:8765 tcp:8765; sleep 8
G=http://$IP:1984/api
CAMS="hls | $G/stream.m3u8?src=podjazd
hls-wideo | $G/stream.m3u8?src=podjazd&video=h264
ts | $G/stream.ts?src=podjazd
mp4 | $G/stream.mp4?src=podjazd
hls-mp4 | $G/stream.m3u8?src=podjazd&mp4
rtsp-go2rtc | rtsp://$IP:8555/podjazd
rtsp-go2rtc-wideo | rtsp://$IP:8555/podjazd?video
rtsp-kamera | rtsp://$IP:8554/ogrod"
curl -s -m 30 -o /dev/null -w "zapis %{http_code}\n" -X POST http://127.0.0.1:8765/save --data-urlencode url=http://10.0.2.2:8123 --data-urlencode "cameras=$CAMS" --data-urlencode "tiles=" --data-urlencode "sensors=" --data-urlencode go2rtc= | tee -a $R
sleep 4; adb logcat -c
# siatka: pierwszy element listy kamer
adb shell input keyevent 19; adb shell input keyevent 19; adb shell input keyevent 23
for s in 10 20 30 40 50 60 70; do shot $s 9; done
adb logcat -d | grep -E "NuPlayer|LiveSession|Playlist|M3U|rtsp|RTSP|MyHandler|MediaPlayer|Extractor|ACodec|HTTP" > $O/media.txt
cp /tmp/go2rtc.log /tmp/mtx.log $O/; adb logcat -d -b crash | head -40 > $O/crash.txt; pub
pkill go2rtc; pkill ffmpeg; pkill mediamtx; true

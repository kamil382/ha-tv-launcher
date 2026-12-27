# skrócony test: wybór kamer i wspólne oglądanie z dźwiękiem
gra() { adb shell dumpsys audio | grep -iE "AudioPlaybackConfiguration" | grep -c "state:started"; }
CUR() { adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb shell cat /sdcard/u.xml | grep -oE 'text="[^"]+"' | tr '\n' ' '; }
pub; say "--- wybor kamer"
key 20 20 20 20 20 20; shot k0-ekran-glowny 2
adb shell am start -n $P/.PickCamsActivity 2>&1 | grep -i -m1 error | tee -a $R
curl -s -X POST -d '{"command":"picked_cameras"}' http://127.0.0.1:8123/fire/tv_launcher_command; shot k1-wybor-pusty 5; say "  na wierzchu: $(top)"
key 23 22 23 22 23; shot k2-trzy-zaznaczone 2; say "  $(CUR)"
key 19 22 22 22; shot k3-otworz-zaznaczony 1; key 23; say "  na wierzchu: $(top)"
shot k4-po-3s 3; shot k5-po-20s 17; shot k6-po-45s 25; say "  gra odtwarzaczy: $(gra)"; adb shell dumpsys media.player | grep -iE "volume|mPlayer|audio" | head -20 | cut -c1-200 > $O/player.txt; adb shell dumpsys audio > $O/audio.txt; curl -s http://127.0.0.1:1984/api/streams > $O/streams.json; pub
adb shell input keyevent --longpress 23; shot k7-tylko-jedna 3; say "  po przytrzymaniu: $(top) $(CUR)"
adb shell input keyevent --longpress 23; shot k8-znow-wszystkie 3; say "  po drugim: $(CUR)"
key 22 23; sleep 8; say "  pelny ekran: $(top)"; key 4; shot k9-powrot 20; say "  $(top) gra: $(gra)"
key 4; sleep 2; say "  po wstecz: $(top)"; shot k10-wybor-zapamietany 2; key 4; sleep 2; shot k11-glowny 3; say "  $(CUR)"
curl -s -X POST -d '{"command":"picked_cameras"}' http://127.0.0.1:8123/fire/tv_launcher_command; sleep 5; say "  przycisk z HA: $(top)"
say "  encja: $(grep -c 'button/ha_launcher_[a-z_]*/wybrane/config' /tmp/mqtt.log)"; key 4
curl -s -X POST -d '{"command":"all_cameras"}' http://127.0.0.1:8123/fire/tv_launcher_command; shot k12-wszystkie 15; say "  wszystkie: $(top) gra: $(gra)"; key 4
crash wybor; adb logcat -d -b crash | head -60 > $O/crash.txt; say KONIEC

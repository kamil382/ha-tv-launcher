# skrócony test: dźwięk z kamery G.711 i porzucone połączenia
stan() { curl -s http://127.0.0.1:1984/api/streams > /tmp/s.json; python3 - "$1" <<'PY' | tee -a $R
import json,sys
print("  ",sys.argv[1])
for k,v in json.load(open("/tmp/s.json")).items():
    c=[(x.get("format_name"),x.get("bytes_send")) for x in v.get("consumers") or []]
    if c: print("      ",k[:60],c,[p.get("medias") for p in v.get("producers") or [] if p.get("medias")])
PY
}
log() { adb logcat -d | grep -iE "NuPlayer|LiveSession|Extractor|MediaPlayer|MediaHTTP|ACodec|GenericSource|ATSParser|AnotherPacket" | grep -v "DrmState\|DrmObj" > $O/media-$1.txt; cp /tmp/go2rtc.log $O/; }
pub; say "--- kamera z dzwiekiem G.711 na pelnym ekranie"
curl -s -X POST -d '{"command":"all_cameras"}' http://127.0.0.1:8123/fire/tv_launcher_command; sleep 4
adb logcat -c; key 22 22 23
for t in 5 10 15 20 25 30 35 40 45 50 55 60 65 70; do shot p-$t 3; stan "po ok. $t s"; done; log pelny; pub
key 4; sleep 6; key 23; for t in 5 10 15 20; do shot q-$t 3; stan "drugie otwarcie po ok. $t s"; done; log drugie; key 4; sleep 3; stan "siatka zaraz po powrocie"; sleep 20; stan "siatka"; shot siatka 1; log siatka
key 4; sleep 5; stan "ekran glowny 5 s"; sleep 20; stan "ekran glowny 25 s"; log koniec; crash koniec

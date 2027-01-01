. test/wspolne.sh
say "  nowa wersja: $(timeout 300 $ADB install -r $NOWY | tail -1)"; adb shell am start -n $P/.MainActivity >/dev/null; sleep 12; stan "nowa"
ust() { curl -s -m 40 -o /dev/null -w '%{http_code}' -X POST http://127.0.0.1:8765/save -d "keep_form=1$1"; }
blok() { adb shell dumpsys power | grep "halauncher:ekran'" | tr -d '\r' | cut -c1-150; }
B=film; PK=pl.test.film
film() { adb shell monkey -p $PK -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || true; adb shell am start -a android.settings.SETTINGS >/dev/null; sleep 4; }
sledz() { for i in $(seq 1 $1); do sleep 5; W=$(budz); [ "$W" = "mWakefulness=Awake" ] || { say "  po ok. $((i*5)) s: $W"; return; }; done; say "  przez $(($1*5)) s: $W"; }
say "--- 1. opcja wylaczona: wygaszacz ma wstac"; film; adb shell settings put system screen_off_timeout 10000; sledz 8; key 22
say "--- 2. opcja wlaczona (strona $(ust '&stay_awake=on'))"; sleep 3; key 22; film; say "  na wierzchu $(top)"; sledz 36; say "  $(blok)"; adb shell dumpsys power | grep -iE "attentive|mStayOn|WakeLockSummary" > $O/power.txt
say "--- 3. bez wygaszacza (samo uspienie)"; adb shell settings put secure screensaver_enabled 0; adb shell settings put secure sleep_timeout 15000; key 22; sledz 18
say "--- 4. pilot wylacza i wlacza"; adb shell input keyevent 223; sleep 20; say "  po wylaczeniu: $(budz) blokada=[$(blok)]"; sleep 60; say "  po 80 s: $(budz)"; adb shell input keyevent 224; sleep 4; say "  po wlaczeniu: $(budz) blokada=[$(blok)]"; sledz 12
say "--- 5. licznik bezczynnosci Android TV (attentive 90 s)"; adb shell settings put secure attentive_timeout 90000; sleep 1; key 22; sledz 50; adb shell dumpsys power | grep -iE "attentive" | tee -a $R; shot bezczynnosc 1; adb shell settings delete secure attentive_timeout; adb shell input keyevent 224; sleep 2
say "--- 6. wylaczenie opcji (strona $(ust ''))"; sleep 2; say "  blokada=[$(blok)]"; adb shell settings put secure screensaver_enabled 1; adb shell settings put secure sleep_timeout -1; key 22; sledz 10
adb shell settings put system screen_off_timeout 1800000; adb shell input keyevent 224; key 22
adb shell am start -n $P/.MainActivity >/dev/null; sleep 3; key 82; sleep 3; for i in 1 2 3 4 5 6 7 8 9; do key 20; shot menu-$i 1; done
crash koniec; say KONIEC; pub; kill $MOCK; pkill mosquitto_sub; true

#!/bin/bash
# Krótki test: wygaszacz ekranu, dwie aplikacje o tej samej nazwie, odinstalowana aplikacja
. test/wspolne.sh
say "--- A. stara wersja: aplikacja 45 s, wygaszacz 60 s, aplikacja 15 s"
otworz; sleep 45; wygaszacz && stop_licz; sleep 15; shot a-wygaszacz 0; say "  $(budz), aplikacja=$(ms app)"; sleep 45; pobudka; start_licz; sleep 15; say "  po przycisku: $(budz) $(top)"; dom
SL=$(grep -oE 'halauncher/tv_test/usage/[a-z0-9_]+/attr .*' /tmp/mqtt.log | grep "\"$X\"" | tail -1 | sed -E 's#halauncher/tv_test/usage/([a-z0-9_]+)/attr.*#\1#')
say "  stara wersja: $(czasy) (czujnik: $SL; naprawde $E s + proba przy wyborze ok. 7 s)"
adb shell dumpsys usagestats | grep -E "type=(MOVE_TO|ACTIVITY_RES|ACTIVITY_PAU|SCREEN_|DEVICE_)" | tail -60 | cut -c1-200 > $O/zdarzenia.txt; say "  encje przed: $(encje)"; pub

say "--- B. aktualizacja"
N=$(grep -c . /tmp/mock.log)
timeout 300 $ADB install -r $NOWY | tail -1 | tee -a $R; adb shell am start -n $P/.MainActivity >/dev/null; sleep 35; stan "po aktualizacji"; say "  czasy: $(czasy)"; say "  encje po: $(encje)"
say "  usuniete z REST: $(tail -n +$((N+1)) /tmp/mock.log | grep -oE 'DELETE .*' | sort | uniq -c | tr -s ' \n' ' ')"; pub

say "--- C. aplikacja 30 s, wygaszacz 60 s, aplikacja 15 s"
A=$(sek); otworz; sleep 30; wygaszacz && stop_licz; sleep 6; say "  $(budz), aplikacja=$(ms app), ekran=$(ms screen), wybor=$(ms app_select)"; sleep 50; pobudka; start_licz; sleep 5; say "  po przycisku: $(budz), aplikacja=$(ms app)"; sleep 10; dom; wynik

say "--- D. usluga zaczyna prace w trakcie wygaszacza"
A=$(sek); otworz; sleep 25; wygaszacz && stop_licz; sleep 5; timeout 300 $ADB install -r $NOWY | tail -1 | tee -a $R; sleep 15; stan "w trakcie wygaszacza"; sleep 25; pobudka; start_licz; sleep 6; stan "po przycisku"; sleep 8; dom; wynik

say "--- E. wygaszacz przechodzi w uspienie, potem pobudka"
A=$(sek); otworz; sleep 20; wygaszacz && stop_licz; sleep 8; adb shell input keyevent 223; sleep 6; say "  $(budz), aplikacja=$(ms app), ekran=$(ms screen)"; sleep 30; adb shell input keyevent 224; adb shell settings put system screen_off_timeout 1800000; start_licz; sleep 8; say "  $(budz), aplikacja=$(ms app), ekran=$(ms screen), na wierzchu $(top)"; sleep 8; dom; wynik

say "--- F. druga aplikacja o tej samej nazwie 40 s, potem odinstalowana"
A=$(sek); Y=$X; X=pl.test.film2; otworz; sleep 40; dom; X=$Y; wynik; say "  czasy: $(czasy)"; adb uninstall pl.test.film2 | tail -1; adb uninstall pl.test.film | tail -1; A=$(sek); E=0; adb shell am force-stop $P; adb shell am start -n $P/.MainActivity >/dev/null; sleep 30; wynik; say "  czasy po odinstalowaniu: $(czasy)"; say "  encje: $(encje)"

key 82; sleep 3; key 20 20 20 20 20; shot f-czas-korzystania 3
key 4; sleep 2

say "--- G. zmiana nazwy telewizora: stare stany maja zniknac z HA"
N=$(grep -c . /tmp/mock.log); curl -s -m 40 -o /dev/null -X POST http://127.0.0.1:8765/save --data-urlencode "device_name=Tv inny"; sleep 20
say "  usuniete z REST: $(tail -n +$((N+1)) /tmp/mock.log | grep -oE 'DELETE .*' | sort | uniq -c | tr -s ' \n' ' ')"
say "  encje MQTT wg urzadzen: $($SUB -W 3 -v -t 'homeassistant/#' | awk '{print $1}' | cut -d/ -f3 | sort | uniq -c | tr -s ' \n' ' ')"
say "  status: stary=$($SUB -C 1 -W 3 -t halauncher/tv_test/status) nowy=$($SUB -C 1 -W 3 -t halauncher/tv_inny/status) aplikacja=$($SUB -C 1 -W 3 -t halauncher/tv_inny/app)"; pub
crash koniec
adb logcat -d -b crash | head -60 > $O/crash.txt; adb logcat -d | grep -iE "halauncher|AndroidRuntime" | tail -200 | cut -c1-300 > $O/logcat.txt
adb shell dumpsys usagestats | grep -E "type=(MOVE_TO|ACTIVITY_RES|ACTIVITY_PAU|SCREEN_|DEVICE_)" | tail -120 | cut -c1-200 > $O/zdarzenia-po.txt
say "KONIEC"; pub; kill $MOCK; pkill mosquitto_sub; true

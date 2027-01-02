. test/wspolne.sh
say "  nowa wersja: $(timeout 300 $ADB install -r $NOWY | tail -1)"; adb shell am start -n $P/.MainActivity >/dev/null; sleep 20; stan nowa
say "  interfejsy: $(adb shell ip -4 -o addr | awk '{print $2,$4}' | tr '\n' ' ')"
say "  adres: $(ms address) atrybuty: $(ms address_attr)"
$SUB -W 3 -v -t 'homeassistant/sensor/+/adres/config' | tee -a $R
say "  urzadzenie w encjach: $($SUB -W 3 -t 'homeassistant/#' | grep -o '"configuration_url":"[^"]*"' | sort | uniq -c | tr '\n' ' ')"
U=$(ms address); say "  strona pod portem: $(curl -s -m 20 -o /dev/null -w '%{http_code}' http://127.0.0.1:${U##*:}/)"
say "  zmiana nazwy $(curl -s -m 40 -o /dev/null -w '%{http_code}' -X POST http://127.0.0.1:8765/save --data-urlencode 'device_name=Tv inny')"; sleep 15
say "  stare: [$($SUB -W 3 -v -t 'halauncher/tv_test/#' | tr '\n' ' ')] nowe: $($SUB -C 1 -W 4 -t halauncher/tv_inny/address)"
say "  encje adres: $($SUB -W 3 -F '%t' -t 'homeassistant/sensor/+/adres/config' | tr '\n' ' ')"
crash koniec; say KONIEC; pub; kill $MOCK; pkill mosquitto_sub; true

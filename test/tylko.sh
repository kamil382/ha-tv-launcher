# skrócony test: znaczek sieci na pasku
pub; say "--- znaczek sieci"
adb shell dumpsys wifi | grep -iE "Wi-Fi is|mWifiInfo|RSSI:" | head -4 | cut -c1-300 | tee -a $R
adb shell ip -o addr | grep -v " lo " | cut -c1-90 | tee -a $R
shot w1-ekran 2
key 82; sleep 2; key 20 20 20 20 20 20 20 20 20; shot w2-ustawienia 3; key 4
adb shell svc wifi disable; adb shell svc data disable; shot w3-bez-sieci 14
adb shell svc wifi enable; adb shell svc data enable; shot w4-po-powrocie 30
crash znaczek

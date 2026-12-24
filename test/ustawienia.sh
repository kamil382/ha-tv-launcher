# nowe menu: wejście w stronę, przesuwanie pozycji, powrót do menu
pub; say "--- ustawienia: nawigacja"
key 19 19 19 19 19 19 19; key 22; shot 06b-kolejnosc-wejscie 1
key 22 23 23; shot 06c-po-przesunieciu 1; key 21 21 21; shot 06d-powrot-do-menu 1
key 20 22 23; shot 06e-okno-ikon 2; key 4; for i in 1 2 3; do adb shell input keyevent 20 20 20 20 20 20 20 20 20 20; done; shot 06f-nazwy-dol 1
key 21; shot 06g-menu-z-dolu 1

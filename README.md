# HA TV Launcher

Prosty, lekki launcher dla Android TV / Google TV połączony z Home Assistant.

- zegar i data, pasek stanu (temperatury, pogoda, PV, bateria…)
- sieć w prawym górnym rogu: Wi-Fi z siłą sygnału w %, kabel albo brak sieci (szczegóły: Ustawienia aplikacji → Połączenie)
- kafelki sterowania (światła, rolety, sceny, skrypty, przełączniki) – OK na pilocie przełącza
- podgląd kamer (zrzut co 5 s, po kliknięciu pełny ekran co 1 s)
- powiadomienia z HA wyświetlane nad dowolną aplikacją (też podczas oglądania)
- lista aplikacji (banery Android TV)
- konfiguracja przez przeglądarkę: `http://IP-TV:8765`

Bez AndroidX i bez Kotlina, jedna zależność (OkHttp 3), APK ok. 1 MB.
Stan encji przychodzi na żywo przez WebSocket (`subscribe_entities`) – tylko wybrane encje.

## Instalacja (z komputera z `adb`)

APK: zakładka **Releases** tego repo → `ha-tv-launcher.apk`.

Na TV: Ustawienia → System → Informacje → 7× „Kompilacja systemu” (tryb dewelopera),
potem Opcje programisty → **Debugowanie sieciowe / USB** włączone.

```bash
adb connect 192.168.100.238:5555        # zaakceptuj na TV
adb install -r ha-tv-launcher.apk

# powiadomienia nad innymi aplikacjami
adb shell appops set pl.kamil.halauncher SYSTEM_ALERT_WINDOW allow

# uruchom
adb shell am start -n pl.kamil.halauncher/.MainActivity
```

### Ustawienie jako domyślny launcher

Android TV pozwala wybrać launcher po naciśnięciu Home (pojawi się wybór) albo:

```bash
adb shell cmd package set-home-activity pl.kamil.halauncher/.MainActivity
```

Google TV ignoruje inne launchery. Najprościej: **Ustawienia aplikacji → Launcher i uprawnienia →
Zastępuj fabryczny launcher** (usługa „HA Launcher – przycisk Home” w Ułatwieniach dostępu).
Albo wyłącz fabryczny launcher (cofnięcie: `pm enable`):

```bash
# Google TV
adb shell pm disable-user --user 0 com.google.android.apps.tvlauncher
# Android TV (starszy)
adb shell pm disable-user --user 0 com.google.android.tvlauncher
```

> Uwaga: na Google TV wyłączenie fabrycznego launchera wyłącza też jego rekomendacje
> i ekran „Dla Ciebie”. Przywrócenie: `adb shell pm enable com.google.android.apps.tvlauncher`.

## Konfiguracja

1. W HA: Profil → Bezpieczeństwo → **Tokeny długoterminowe** → Utwórz token.
2. Na telefonie/komputerze otwórz `http://192.168.100.238:8765` (adres jest też w HA: encja **Adres konfiguracji** i link
   na stronie urządzenia).
3. Wklej token, kliknij encje z listy (+ kafel / + stan / + kamera) → **Zapisz**.

Strona nie pokazuje zapisanego tokenu ani haseł do kamer (zamiast hasła jest `•••` – zostaw, a hasło się nie zmieni).
Po zmianie adresu Home Assistant na inny komputer trzeba wkleić token jeszcze raz.

Na samym telewizorze: kafelek **Ustawienia aplikacji** (albo przycisk Menu na pilocie) – menu po lewej,
strzałka w prawo wchodzi w daną kategorię, strzałka w lewo wraca do menu.

## Kamery

W polu „Kamery” jedna kamera na linię, opcjonalnie `Nazwa | źródło`:

```
camera.brama
go2rtc:podjazd
Ogród | rtsp://admin:haslo@192.168.100.50:554/Streaming/Channels/102
```

- `camera.*` – miniatura z HA, po kliknięciu obraz na żywo (HLS z integracji `stream` w HA),
- `go2rtc:nazwa` – strumień z go2rtc (WebRTC Camera), adres go2rtc ustawiasz na stronie konfiguracji (domyślnie `http://192.168.100.180:1984`),
- `rtsp://…` – przez go2rtc (obraz bez transkodowania; dźwięk inny niż AAC go2rtc przelicza na AAC), a bez go2rtc bezpośrednio przez odtwarzacz telewizora.

Zanim ruszy obraz na żywo (zwykle kilka–kilkanaście sekund), widać zdjęcia z kamery. Launcher sam wybiera
drogę, która działa, i ją zapamiętuje. Obraz dekoduje sprzętowo telewizor. Na miniatury warto dać strumień podrzędny (np. `/102` w Hikvision).

### Wybrane kamery razem, z dźwiękiem

Przycisk **Wybrane kamery** w rzędzie kamer: zaznaczasz np. 3 kamery i **Otwórz** pokazuje je razem, jak największe,
z dźwiękiem. Wybór jest pamiętany. Przytrzymanie OK na jednej z nich zostawia dźwięk tylko z niej, ponowne – znów ze wszystkich.
W HA jest do tego przycisk „Wybrane kamery” (MQTT) i zdarzenie `tv_launcher_command` z `command: picked_cameras`.

### Okienka kamer (obraz w obrazie)

- w launcherze **przytrzymaj OK** na kamerze → okienko w rogu ekranu (ponownie przytrzymaj → zamknij),
- na pełnym ekranie kamery **strzałka w dół** → przenosi do okienka,
- **Wstecz** w launcherze zamyka wszystkie okienka,
- do 4 okienek (rogi ekranu), widoczne nad każdą aplikacją, nie przejmują pilota.

Z automatyzacji HA (np. dzwonek):

```yaml
actions:
  - event: tv_launcher_notify
    event_data:
      title: "Dzwonek"
      message: "Ktoś jest przy furtce"
      camera: "go2rtc:furtka"   # albo camera.furtka albo nazwa z listy kamer
      camera_duration: 60       # sekundy, 0 = do zamknięcia
```

Zamknięcie wszystkich okienek: `event_data: {close_cameras: true}`.

## Usypianie i wybudzanie z Home Assistant

Urządzenie telewizora w HA (MQTT) ma przyciski **Uśpij** i **Wybudź**. Uśpiona przystawka zwykle odcina sieć, więc do
wybudzania włącz na telewizorze *Ustawienia aplikacji → Wygaszacz i uśpienie → Wybudzanie przez MQTT* (domyślnie wyłączone,
trochę większy pobór prądu). To samo robi zdarzenie `tv_launcher_command` z `command: wake`.

Opcja **Nigdy nie usypiaj** w tym samym miejscu (domyślnie wyłączona) blokuje wygaszacz i samoczynne uśpienie w każdej
aplikacji. Wyłączenie pilotem i przycisk **Uśpij** działają dalej. Google TV ma jeszcze własne wyłączanie po kilku godzinach
bezczynności, którego aplikacja nie może zablokować: ustaw je na „Nigdy” w ustawieniach zasilania telewizora.

## Powiadomienia z Home Assistant

Launcher nasłuchuje zdarzenia `tv_launcher_notify`. Przykładowa automatyzacja:

```yaml
alias: TV – pralka skończyła
triggers:
  - trigger: state
    entity_id: sensor.pralka_status   # podmień na swoją encję
    to: "finished"
actions:
  - event: tv_launcher_notify
    event_data:
      title: "Pralka"
      message: "Pranie gotowe 🧺"
      duration: 15
```

Szybki test z Narzędzi deweloperskich → Zdarzenia: typ `tv_launcher_notify`,
dane `{"title": "Test", "message": "Działa!"}`.

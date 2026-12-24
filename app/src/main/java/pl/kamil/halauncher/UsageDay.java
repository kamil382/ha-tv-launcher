package pl.kamil.halauncher;

import java.util.HashMap;
import java.util.Map;

/** Licznik jednego dnia: aplikacja → czas na ekranie. Bez zależności od Androida – do sprawdzania na sucho. */
final class UsageDay {
    /** Data wcześniejsza niż ta jest na pewno zła: pudełko bez baterii zegara wstaje np. z rokiem 2015. */
    private static final String OLDEST = "2026-12-24";

    String day = "";
    final Map<String, Long> ms = new HashMap<>();
    private long olderSince = -1;

    /**
     * Ustawia dzisiejszą datę (rrrr-mm-dd). true = zaczął się nowy dzień i licznik jest wyzerowany.
     * Data wcześniejsza niż zapisana to zwykle zegar, który po zaniku prądu nie dostał jeszcze godziny z sieci,
     * więc licznik zostaje; dopiero gdy trwa to ponad 10 minut (ktoś cofnął datę), zaczyna od nowa.
     */
    boolean roll(String today, long uptime) {
        if (today.equals(day)) { olderSince = -1; return false; }
        if (today.compareTo(day) < 0) {
            if (olderSince < 0) olderSince = uptime;
            if (today.compareTo(OLDEST) < 0 || uptime - olderSince < 10 * 60_000) return false;
        }
        day = today;
        ms.clear();
        olderSince = -1;
        return true;
    }

    void add(String pkg, long v) {
        if (v <= 0) return;
        Long o = ms.get(pkg);
        ms.put(pkg, (o == null ? 0 : o) + v);
    }
}

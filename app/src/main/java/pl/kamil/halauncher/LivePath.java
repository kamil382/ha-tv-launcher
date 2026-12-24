package pl.kamil.halauncher;

import android.media.MediaPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Kolejne drogi do obrazu na żywo jednej kamery; zaczyna od tej, która ostatnio zadziałała.
 *   ha   – HLS z Home Assistant (encje camera.*)
 *   ts   – ciągły strumień MPEG-TS z go2rtc (odtwarzacz Androida radzi sobie z nim najlepiej)
 *   rtsp – wprost z kamery
 *   hls  – HLS z go2rtc (na wielu telewizorach nie rusza: pierwszy kawałek bywa pusty)
 */
public final class LivePath {
    /** Tyle czekamy na start obrazu: odtwarzacz najpierw zbiera bufor, przy słabym strumieniu nawet kilkanaście sekund. */
    static final long START_MS = 30_000;
    /** Brak nowej klatki: tyle bez powodu, a tyle, gdy odtwarzacz sam zgłosił buforowanie. */
    static final long STALL_MS = 8_000, BUFFERING_MS = 20_000;

    private static final Map<String, String> LAST_OK = new ConcurrentHashMap<>();
    /** Kamery, którym go2rtc przelicza dźwięk na AAC (zapamiętane), i te, dla których się to nie udało. */
    private static final Set<String> AAC = java.util.Collections.newSetFromMap(new ConcurrentHashMap<>()),
            NO_AAC = java.util.Collections.newSetFromMap(new ConcurrentHashMap<>());
    static { AAC.addAll(App.I.cfg.aacCams()); }

    private final CamSrc cam;
    private final boolean sound;
    private final List<String> ways = new ArrayList<>();
    private int at, retries;
    private boolean worked, noUrl;

    LivePath(CamSrc cam, boolean sound) {
        this.cam = cam;
        this.sound = sound;
        reset();
    }

    /** Od początku, najpierw droga, która ostatnio działała. */
    void reset() {
        ways.clear();
        at = 0; retries = 0; worked = false; noUrl = false;
        if (cam.type == CamSrc.HA) { ways.add("ha"); return; }
        boolean g = !App.I.cfg.go2rtc().isEmpty();
        if (g) ways.add("ts");
        if (cam.type == CamSrc.RTSP) ways.add("rtsp");
        if (g) ways.add("hls");
        String last = LAST_OK.get(cam.src);
        if (last != null && ways.remove(last)) ways.add(0, last);
    }

    private String way() { return at < ways.size() ? ways.get(at) : ""; }

    private boolean aac() { return sound && "ts".equals(way()) && AAC.contains(cam.src) && !NO_AAC.contains(cam.src); }

    /** Adres do odtworzenia (w wątku głównym) albo null. */
    void resolve(PipManager.UrlCallback cb) {
        final Config c = App.I.cfg;
        switch (way()) {
            case "ha":
                App.I.ha.requestStream(cam.src, (res, err) -> {
                    String p = res != null ? res.optString("url", "") : "";
                    noUrl = p.isEmpty();
                    cb.onUrl(noUrl ? null : p.startsWith("http") ? p : c.url() + p);
                });
                return;
            case "ts": {
                boolean conv = aac();
                String src = conv ? "ffmpeg:" + cam.go2rtcSrc() + "#video=copy#audio=aac" : cam.go2rtcSrc();
                String url = c.go2rtc() + "/api/stream.ts?src=" + CamSrc.enc(src);
                if (cam.type == CamSrc.GO2RTC && !conv) cb.onUrl(url); // nazwany strumień jest w go2rtc od razu
                else App.I.ha.go2rtcEnsure(c.go2rtc(), src, () -> cb.onUrl(url));
                return;
            }
            case "rtsp": cb.onUrl(cam.src); return;
            case "hls": cb.onUrl(c.go2rtc() + "/api/stream.m3u8?src=" + CamSrc.enc(cam.go2rtcSrc())); return;
            default: cb.onUrl(null);
        }
    }

    boolean worked() { return worked; }

    /**
     * Ciągły strumień TS rusza z chwilą zapasu: bez niej odtwarzacz przy słabszym strumieniu zaraz po starcie
     * wpada w buforowanie i zatrzymuje obraz na kilkanaście sekund.
     */
    long startDelay() { return "ts".equals(way()) ? 3_000 : 0; }

    /** Przyszła pierwsza klatka. */
    void ok() {
        worked = true;
        retries = 0;
        LAST_OK.put(cam.src, way());
    }

    /** Droga zawiodła. true = spróbuj resolve() jeszcze raz (ta sama lub następna droga), false = zostają zdjęcia. */
    boolean failed() {
        // działało przed chwilą – kamera mogła jeszcze trzymać stare połączenie
        if ((worked || ("ha".equals(way()) && !noUrl)) && retries < 3) { retries++; return true; }
        worked = false;
        retries = 0;
        if (aac()) { NO_AAC.add(cam.src); return true; } // go2rtc bez ffmpeg – trudno, obraz bez dźwięku
        return ++at < ways.size();
    }

    /**
     * MPEG-TS przenosi tylko dźwięk AAC, a kamery często dają G.711. Jeśli obraz przyszedł bez dźwięku,
     * a kamera go ma – poproś go2rtc o przeliczenie samego dźwięku i wywołaj restart.
     */
    void wantSound(MediaPlayer mp, final Runnable restart) {
        if (!sound || !"ts".equals(way()) || AAC.contains(cam.src) || NO_AAC.contains(cam.src)) return;
        try {
            for (MediaPlayer.TrackInfo t : mp.getTrackInfo())
                if (t.getTrackType() == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO) return;
        } catch (Exception e) { return; }
        App.I.ha.go2rtcHasSound(App.I.cfg.go2rtc(), cam.go2rtcSrc(), has -> {
            if (!has) return;
            AAC.add(cam.src);
            App.I.cfg.setAacCams(AAC);
            worked = false;
            retries = 0;
            restart.run();
        });
    }
}

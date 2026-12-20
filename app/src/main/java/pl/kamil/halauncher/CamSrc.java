package pl.kamil.halauncher;

import android.net.Uri;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;

/**
 * Źródło kamery z konfiguracji. Jedna linia = jedna kamera, opcjonalnie "Nazwa | źródło":
 *   camera.brama                       – encja HA (miniatura z HA, na żywo przez HLS z HA)
 *   go2rtc:brama                       – strumień z go2rtc (WebRTC Camera), HLS bez transkodowania
 *   Podjazd | rtsp://user:pass@ip/...  – RTSP; przez go2rtc jeśli ustawiony, inaczej bezpośrednio
 */
public class CamSrc {
    public static final int HA = 0, GO2RTC = 1, RTSP = 2;

    public final String src;
    public final String label; // null dla HA = nazwa z HA
    public final int type;
    /** Oryginalna linia z konfiguracji (do zapisu po zmianie kolejności). */
    public String line;

    CamSrc(String label, String src) {
        this.src = src;
        if (src.startsWith("go2rtc:")) type = GO2RTC;
        else if (src.contains("://")) type = RTSP;
        else type = HA;
        if (label != null && !label.isEmpty()) this.label = label;
        else if (type == GO2RTC) this.label = src.substring(7);
        else if (type == RTSP) {
            String host = null;
            try { host = Uri.parse(src).getHost(); } catch (Exception ignored) { }
            this.label = host != null ? host : "RTSP";
        } else this.label = null;
    }

    public static List<CamSrc> parse(String text) {
        List<CamSrc> out = new ArrayList<>();
        if (text == null) return out;
        for (String line : text.split("\\r?\\n")) {
            line = line.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            int p = line.indexOf('|');
            if (p >= 0) {
                String src = line.substring(p + 1).trim();
                if (!src.isEmpty()) { CamSrc c = new CamSrc(line.substring(0, p).trim(), src); c.line = line; out.add(c); }
            } else if (!line.contains("://")) {
                for (String s : line.split("[\\s,;]+")) if (!s.isEmpty()) { CamSrc c = new CamSrc(null, s); c.line = s; out.add(c); }
            } else {
                CamSrc c = new CamSrc(null, line); c.line = line; out.add(c);
            }
        }
        return out;
    }

    private String go2rtcSrc() { return type == GO2RTC ? src.substring(7) : src; }

    private static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    /** Adres miniatury JPEG albo null. */
    public String thumbUrl(Config c) {
        if (type == HA) return c.url() + "/api/camera_proxy/" + src;
        String g = c.go2rtc();
        return g.isEmpty() ? null : g + "/api/frame.jpeg?src=" + enc(go2rtcSrc());
    }

    /** Adres strumienia na żywo dla odtwarzacza (HA zwraca go przez WebSocket – wtedy null). */
    public String liveUrl(Config c) {
        if (type == HA) return null;
        String g = c.go2rtc();
        if (!g.isEmpty()) return g + "/api/stream.m3u8?src=" + enc(go2rtcSrc());
        return type == RTSP ? src : null;
    }

    public boolean thumbNeedsAuth() { return type == HA; }

    /** Nazwa do wyświetlenia: własna z launchera → z konfiguracji („Nazwa | …”) → z HA. */
    public String displayName() {
        String c = App.I.cfg.customName(src);
        if (c != null) return c;
        if (label != null) return label;
        return App.I.ha.haName(src);
    }

    /** Nazwa „fabryczna”, bez własnej nazwy z launchera. */
    public String defaultName() {
        return label != null ? label : App.I.ha.haName(src);
    }

    public String key() { return (label == null ? "" : label) + "|" + src; }
}

package pl.kamil.halauncher;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import okhttp3.Request;
import okhttp3.Response;

/** Pogoda z Open-Meteo (bez klucza). Lokalizacja: własna z Ustawień albo dom z Home Assistant. */
public final class Weather {
    private Weather() { }

    public static class Now {
        public String place;
        public double temp, tMin, tMax, wind;
        public int code, humidity;
        public long fetchedAt;
    }

    public static class Place {
        public String name, label;
        public double lat, lon;
    }

    public interface Callback { void onWeather(Now w, String error); }
    public interface PlacesCallback { void onPlaces(List<Place> places, String error); }

    public static volatile Now last;
    private static final Handler H = new Handler(Looper.getMainLooper());

    private static String get(String url, boolean haAuth) throws Exception {
        Request.Builder b = new Request.Builder().url(url).header("User-Agent", "ha-tv-launcher");
        if (haAuth) b.header("Authorization", "Bearer " + App.I.cfg.token());
        try (Response r = Updater.HTTP.newCall(b.build()).execute()) {
            if (!r.isSuccessful() || r.body() == null) throw new Exception("HTTP " + r.code());
            return r.body().string();
        }
    }

    public static void fetch(final Callback cb) {
        new Thread(() -> {
            Now w = null;
            String err = null;
            try {
                Config c = App.I.cfg;
                double lat, lon;
                String place;
                if (c.weatherCustom()) {
                    lat = c.weatherLat(); lon = c.weatherLon(); place = c.weatherName();
                } else {
                    if (!c.configured()) throw new Exception("brak lokalizacji");
                    JSONObject ha = new JSONObject(get(c.url() + "/api/config", true));
                    lat = ha.getDouble("latitude");
                    lon = ha.getDouble("longitude");
                    place = ha.optString("location_name", "Dom");
                }
                String url = String.format(Locale.US,
                        "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                                + "&current=temperature_2m,weather_code,wind_speed_10m,relative_humidity_2m"
                                + "&daily=temperature_2m_max,temperature_2m_min&forecast_days=1&timezone=auto", lat, lon);
                JSONObject o = new JSONObject(get(url, false));
                JSONObject cur = o.getJSONObject("current");
                JSONObject daily = o.getJSONObject("daily");
                w = new Now();
                w.place = place;
                w.temp = cur.getDouble("temperature_2m");
                w.code = cur.optInt("weather_code");
                w.wind = cur.optDouble("wind_speed_10m");
                w.humidity = cur.optInt("relative_humidity_2m");
                w.tMax = daily.getJSONArray("temperature_2m_max").getDouble(0);
                w.tMin = daily.getJSONArray("temperature_2m_min").getDouble(0);
                w.fetchedAt = System.currentTimeMillis();
                last = w;
            } catch (Exception e) {
                err = e.getMessage();
            }
            final Now fw = w;
            final String fe = err;
            H.post(() -> cb.onWeather(fw, fe));
        }, "weather").start();
    }

    /** Wyszukiwanie miasta (Open-Meteo Geocoding). */
    public static void search(final String name, final PlacesCallback cb) {
        new Thread(() -> {
            List<Place> out = new ArrayList<>();
            String err = null;
            try {
                out = searchSync(name);
                if (out.isEmpty()) err = "nie znaleziono „" + name + "”";
            } catch (Exception e) {
                err = e.getMessage();
            }
            final List<Place> fo = out;
            final String fe = err;
            H.post(() -> cb.onPlaces(fo, fe));
        }, "geocode").start();
    }

    public static List<Place> searchSync(String name) throws Exception {
        List<Place> out = new ArrayList<>();
        JSONObject o = new JSONObject(get("https://geocoding-api.open-meteo.com/v1/search?count=8&language=pl&name="
                + URLEncoder.encode(name.trim(), "UTF-8"), false));
        JSONArray res = o.optJSONArray("results");
        if (res != null) for (int i = 0; i < res.length(); i++) {
            JSONObject r = res.getJSONObject(i);
            Place p = new Place();
            p.name = r.optString("name");
            p.lat = r.getDouble("latitude");
            p.lon = r.getDouble("longitude");
            StringBuilder lb = new StringBuilder(p.name);
            if (!r.optString("admin1").isEmpty()) lb.append(", ").append(r.optString("admin1"));
            if (!r.optString("country").isEmpty()) lb.append(", ").append(r.optString("country"));
            p.label = lb.toString();
            out.add(p);
        }
        return out;
    }

    /** Kody pogody WMO → ikonka. */
    public static String icon(int code) {
        if (code == 0) return "\u2600\uFE0F";            // ☀️
        if (code <= 2) return "\uD83C\uDF24\uFE0F";      // 🌤️
        if (code == 3) return "\u2601\uFE0F";            // ☁️
        if (code == 45 || code == 48) return "\uD83C\uDF2B\uFE0F"; // 🌫️
        if (code >= 51 && code <= 67) return "\uD83C\uDF27\uFE0F"; // 🌧️
        if (code >= 71 && code <= 77) return "\u2744\uFE0F";       // ❄️
        if (code >= 80 && code <= 82) return "\uD83C\uDF26\uFE0F"; // 🌦️
        if (code == 85 || code == 86) return "\uD83C\uDF28\uFE0F"; // 🌨️
        if (code >= 95) return "\u26C8\uFE0F";           // ⛈️
        return "\uD83C\uDF21\uFE0F";
    }

    public static String desc(int code) {
        if (code == 0) return "bezchmurnie";
        if (code == 1) return "przeważnie słonecznie";
        if (code == 2) return "częściowe zachmurzenie";
        if (code == 3) return "pochmurno";
        if (code == 45 || code == 48) return "mgła";
        if (code >= 51 && code <= 57) return "mżawka";
        if (code >= 61 && code <= 67) return "deszcz";
        if (code >= 71 && code <= 77) return "śnieg";
        if (code >= 80 && code <= 82) return "przelotny deszcz";
        if (code == 85 || code == 86) return "przelotny śnieg";
        if (code >= 95) return "burza";
        return "";
    }

    public static String fmtTemp(double t) {
        return Math.round(t) + "°";
    }
}

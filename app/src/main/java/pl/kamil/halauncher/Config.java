package pl.kamil.halauncher;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

public class Config {
    public static final String URL = "url", TOKEN = "token", TILES = "tiles", SENSORS = "sensors",
            CAMERAS = "cameras", EVENT = "event";

    private final SharedPreferences p;

    public Config(Context c) {
        p = c.getSharedPreferences("config", Context.MODE_PRIVATE);
    }

    public String url() {
        String u = p.getString(URL, "http://192.168.100.180:8123").trim();
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        return u;
    }

    public String token() { return p.getString(TOKEN, "").trim(); }
    public String raw(String key) { return p.getString(key, ""); }
    public String event() {
        String e = p.getString(EVENT, "").trim();
        return e.isEmpty() ? "tv_launcher_notify" : e;
    }

    public boolean configured() { return !url().isEmpty() && !token().isEmpty(); }

    public List<String> list(String key) {
        List<String> out = new ArrayList<>();
        for (String s : p.getString(key, "").split("[\\s,;]+")) {
            s = s.trim();
            if (s.contains(".") && !out.contains(s)) out.add(s);
        }
        return out;
    }

    public List<String> allEntities() {
        LinkedHashSet<String> s = new LinkedHashSet<>();
        s.addAll(list(TILES));
        s.addAll(list(SENSORS));
        s.addAll(list(CAMERAS));
        return new ArrayList<>(s);
    }

    public void save(Map<String, String> values) {
        SharedPreferences.Editor e = p.edit();
        for (Map.Entry<String, String> v : values.entrySet()) {
            if (TOKEN.equals(v.getKey()) && v.getValue().trim().isEmpty()) continue; // puste = zostaw stary token
            e.putString(v.getKey(), v.getValue());
        }
        e.apply();
    }
}

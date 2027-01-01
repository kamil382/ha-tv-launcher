package pl.kamil.halauncher;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

public class Config {
    public static final String URL = "url", TOKEN = "token", TILES = "tiles", SENSORS = "sensors",
            CAMERAS = "cameras", EVENT = "event", GO2RTC = "go2rtc", HIDDEN_APPS = "hidden_apps", APP_ORDER = "app_order", SECTIONS = "section_order", NAMES = "names", DEVICE = "device_name", USAGE_KNOWN = "usage_known", W_NAME = "weather_name", W_LAT = "weather_lat", W_LON = "weather_lon", ICONS = "tile_icons", KEEP_CAM = "keep_on_camera", KEEP_HOME = "keep_on_home", MQTT_HOST = "mqtt_host", MQTT_PORT = "mqtt_port", MQTT_USER = "mqtt_user", MQTT_PASS = "mqtt_pass", INSTALL = "install_list";

    private final SharedPreferences p;

    public Config(Context c) {
        p = c.getSharedPreferences("config", Context.MODE_PRIVATE);
    }

    public String url() {
        String u = p.getString(URL, "http://192.168.100.180:8123").trim();
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        return u;
    }

    public java.util.Set<String> aacCams() { return new java.util.HashSet<>(p.getStringSet("aac_cams", new java.util.HashSet<>())); }
    public void setAacCams(java.util.Set<String> v) { p.edit().putStringSet("aac_cams", new java.util.HashSet<>(v)).apply(); }

    /** Kamery zaznaczone na ekranie „Wybierz kamery” (w kolejności z listy kamer; usunięte z konfiguracji odpadają). */
    public List<CamSrc> pickedCameras() {
        java.util.Set<String> s = p.getStringSet("picked_cams", new java.util.HashSet<>());
        List<CamSrc> out = new java.util.ArrayList<>();
        for (CamSrc c : cameras()) if (s.contains(c.src)) out.add(c);
        return out;
    }
    public void setPickedCameras(java.util.Set<String> v) { p.edit().putStringSet("picked_cams", new java.util.HashSet<>(v)).apply(); }

    public String go2rtc() {
        String u = p.getString(GO2RTC, "http://192.168.100.180:1984").trim();
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        return u;
    }

    public List<CamSrc> cameras() { return CamSrc.parse(raw(CAMERAS)); }

    public String token() { return p.getString(TOKEN, "").trim(); }
    public String raw(String key) { return p.getString(key, ""); }
    public String event() {
        String e = p.getString(EVENT, "").trim();
        return e.isEmpty() ? "tv_launcher_notify" : e;
    }

    public String deviceName() {
        String d = p.getString(DEVICE, "").trim();
        return d.isEmpty() ? android.os.Build.MODEL : d;
    }

    /** „TV Salon”, ale bez dublowania, gdy nazwa już zaczyna się od „TV”. */
    public String tvTitle() {
        String n = deviceName();
        return n.toLowerCase().startsWith("tv") ? n : "TV " + n;
    }

    public String deviceSlug() {
        String s = slug(deviceName());
        return s.isEmpty() ? "tv" : s;
    }

    /** Tekst → fragment entity_id (małe litery, cyfry, podkreślenia, bez polskich znaków). */
    public static String slug(String text) {
        return java.text.Normalizer.normalize(text.toLowerCase().replace("ł", "l"), java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
    }

    /** Aplikacje, które kiedykolwiek były liczone (pakiet → nazwa) – żeby po północy wysłać im 0. */
    public org.json.JSONObject usageKnown() {
        try { return new org.json.JSONObject(p.getString(USAGE_KNOWN, "{}")); }
        catch (Exception e) { return new org.json.JSONObject(); }
    }

    public void setUsageKnown(org.json.JSONObject o) {
        p.edit().putString(USAGE_KNOWN, o.toString()).apply();
    }

    public boolean weatherCustom() { return !p.getString(W_NAME, "").isEmpty(); }
    public String weatherName() { return p.getString(W_NAME, ""); }
    public double weatherLat() { try { return Double.parseDouble(p.getString(W_LAT, "0")); } catch (Exception e) { return 0; } }
    public double weatherLon() { try { return Double.parseDouble(p.getString(W_LON, "0")); } catch (Exception e) { return 0; } }

    /** name == null → lokalizacja z Home Assistant. */
    public void setWeatherPlace(String name, double lat, double lon) {
        weatherVersion++;
        p.edit().putString(W_NAME, name == null ? "" : name)
                .putString(W_LAT, String.valueOf(lat)).putString(W_LON, String.valueOf(lon)).apply();
    }

    public static volatile int weatherVersion;

    /** Nie wygaszaj ekranu, gdy kamera jest na pełnym ekranie / w okienku PiP. */
    public boolean keepOnCamera() { return p.getBoolean(KEEP_CAM, true); }
    /** Nie wygaszaj ekranu na ekranie głównym, gdy są na nim kamery. */
    public boolean keepOnHome() { return p.getBoolean(KEEP_HOME, false); }
    /** Utrzymuj sieć w uśpieniu, żeby telewizor dało się wybudzić przez MQTT (kosztem trochę większego poboru prądu). */
    public boolean wakeable() { return p.getBoolean("wakeable", false); }
    public void setWakeable(boolean v) { p.edit().putBoolean("wakeable", v).apply(); }
    /** Wejście telewizora otwierane po jego włączeniu zamiast launchera; puste = decyduje telewizor. */
    public String wakeInput() { return p.getString("wake_input", ""); }
    public void setWakeInput(String id) { p.edit().putString("wake_input", id).apply(); }
    public void setKeepOnCamera(boolean v) { p.edit().putBoolean(KEEP_CAM, v).apply(); }
    public void setKeepOnHome(boolean v) { p.edit().putBoolean(KEEP_HOME, v).apply(); }

    // ---------- MQTT ----------
    public String mqttHost() {
        String h = p.getString(MQTT_HOST, "").trim();
        if (!h.isEmpty()) return h;
        try { return android.net.Uri.parse(url()).getHost(); } catch (Exception e) { return ""; }
    }
    public int mqttPort() { try { return Integer.parseInt(p.getString(MQTT_PORT, "1883").trim()); } catch (Exception e) { return 1883; } }
    public String mqttUser() { return p.getString(MQTT_USER, "").trim(); }
    public String mqttPass() { return p.getString(MQTT_PASS, ""); }
    /** MQTT włączone, gdy podano użytkownika (Mosquitto w HA wymaga logowania). */
    public boolean mqttConfigured() { return !mqttUser().isEmpty() && mqttHost() != null && !mqttHost().isEmpty(); }

    /** Lista aplikacji do instalacji (domyślnie Delta Media Player z folderu www w HA). */
    public String installList() {
        String v = p.getString(INSTALL, AppInstaller.DEFAULT);
        // stara domyślna lokalizacja Delty (folder www w HA) → oficjalny link producenta
        if (v.contains(AppInstaller.OLD_DEFAULT_SRC))
            v = v.replace(AppInstaller.OLD_DEFAULT_SRC, "https://www.deltamediaplayer.com/playercode/download/DeltaMediaPlayer-4.2.4.apk");
        // nowe wbudowane aplikacje dopisz raz do zapisanej listy (usunięte przez użytkownika nie wracają)
        if (p.contains(INSTALL) && p.getInt("install_defaults_v", 1) < AppInstaller.DEFAULTS_VERSION) {
            StringBuilder sb = new StringBuilder(v.trim());
            // tylko pozycje nowsze niż zapisana lista – inaczej wróciłyby te usunięte przez użytkownika
            for (int i = p.getInt("install_defaults_v", 1); i < AppInstaller.DEFAULT_LINES.length; i++) {
                String line = AppInstaller.DEFAULT_LINES[i];
                String[] parts = line.split("\\|");
                String pkg = parts.length >= 3 ? parts[2].trim() : parts[1].trim();
                if (!v.contains(pkg)) sb.append(sb.length() > 0 ? "\n" : "").append(line);
            }
            v = sb.toString();
            p.edit().putString(INSTALL, v).putInt("install_defaults_v", AppInstaller.DEFAULTS_VERSION).apply();
        }
        return v;
    }

    /** Stały, losowy znacznik tej instalacji – odróżnia u brokera MQTT dwa telewizory o tej samej nazwie. */
    public synchronized String installId() {
        String id = p.getString("install_id", "");
        if (id.isEmpty()) p.edit().putString("install_id", id = Integer.toHexString(0x10000 + new java.util.Random().nextInt(0xF0000))).apply();
        return id;
    }

    /** Użytkownik właśnie zainstalował aktualizację z Ustawień → po niej otwórz launcher ponownie. */
    public void setUpdating() { p.edit().putLong("updating", System.currentTimeMillis()).commit(); }
    public boolean takeUpdating() {
        long t = p.getLong("updating", 0);
        if (t == 0) return false;
        p.edit().remove("updating").apply();
        return Math.abs(System.currentTimeMillis() - t) < 10 * 60_000;
    }

    /** Nazwa urządzenia, pod którą są teraz w HA stany z REST (na początku domyślna, czyli model). */
    public String restSlug() { return p.getString("rest_slug", slug(android.os.Build.MODEL)); }
    public void setRestSlug(String s) { p.edit().putString("rest_slug", s).apply(); }

    /** Nazwa urządzenia, pod którą encje MQTT są teraz w HA – po zmianie nazwy stare trzeba usunąć. */
    public String mqttSlug() { return p.getString("mqtt_slug", ""); }
    public void setMqttSlug(String s) { p.edit().putString("mqtt_slug", s).apply(); }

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
        for (CamSrc c : cameras()) if (c.type == CamSrc.HA) s.add(c.src);
        List<String> out = new ArrayList<>();
        for (String e : s) if (e.matches("[a-z0-9_]+\\.[a-z0-9_]+")) out.add(e); // tylko poprawne entity_id
        return out;
    }

    public Set<String> hiddenApps() {
        Set<String> out = new HashSet<>();
        for (String x : p.getString(HIDDEN_APPS, "").split(",")) if (!x.trim().isEmpty()) out.add(x.trim());
        return out;
    }

    /** Rośnie przy każdej zmianie widoczności aplikacji – launcher wie, kiedy odświeżyć listę. */
    public static volatile int appsVersion;

    public void setHiddenApps(Set<String> pkgs) {
        appsVersion++;
        p.edit().putString(HIDDEN_APPS, android.text.TextUtils.join(",", pkgs)).apply();
    }

    // ---------- własne nazwy (klucz = entity_id albo źródło kamery) ----------
    private org.json.JSONObject namesCache;

    private org.json.JSONObject names() {
        if (namesCache == null) {
            try { namesCache = new org.json.JSONObject(p.getString(NAMES, "{}")); }
            catch (Exception e) { namesCache = new org.json.JSONObject(); }
        }
        return namesCache;
    }

    public String customName(String key) {
        String n = names().optString(key, "").trim();
        return n.isEmpty() ? null : n;
    }

    public void setCustomName(String key, String name) {
        org.json.JSONObject o = names();
        try {
            if (name == null || name.trim().isEmpty()) o.remove(key); else o.put(key, name.trim());
        } catch (Exception ignored) { }
        p.edit().putString(NAMES, o.toString()).apply();
    }

    /** Wszystko, czemu można nadać nazwę: kafelki, pasek stanu, kamery. */
    public List<String> nameableKeys() {
        List<String> out = new ArrayList<>();
        for (String k : list(TILES)) if (!out.contains(k)) out.add(k);
        for (String k : list(SENSORS)) if (!out.contains(k)) out.add(k);
        for (CamSrc c : cameras()) if (!out.contains(c.src)) out.add(c.src);
        return out;
    }

    // ---------- ikony kafelków ----------
    private org.json.JSONObject iconsCache;

    private org.json.JSONObject icons() {
        if (iconsCache == null) {
            try { iconsCache = new org.json.JSONObject(p.getString(ICONS, "{}")); }
            catch (Exception e) { iconsCache = new org.json.JSONObject(); }
        }
        return iconsCache;
    }

    /** Nazwa ikony mdi wybranej dla encji albo null (= automatyczna). */
    public String tileIcon(String id) {
        String n = icons().optString(id, "");
        return n.isEmpty() ? null : n;
    }

    public void setTileIcon(String id, String name) {
        org.json.JSONObject o = icons();
        try { if (name == null || name.isEmpty() || name.equals("auto")) o.remove(id); else o.put(id, name); }
        catch (Exception ignored) { }
        p.edit().putString(ICONS, o.toString()).apply();
    }

    public static final String[] SECTION_KEYS = {"dom", "kamery", "aplikacje"};
    /** Rośnie przy zmianie kolejności sekcji ekranu głównego. */
    public static volatile int layoutVersion;

    public List<String> sections() {
        List<String> out = new ArrayList<>();
        for (String x : p.getString(SECTIONS, "").split(","))
            for (String k : SECTION_KEYS) if (k.equals(x.trim()) && !out.contains(k)) out.add(k);
        for (String k : SECTION_KEYS) if (!out.contains(k)) out.add(k);
        return out;
    }

    public void setSections(List<String> order) {
        layoutVersion++;
        p.edit().putString(SECTIONS, android.text.TextUtils.join(",", order)).apply();
    }

    public static String sectionName(String key) {
        switch (key) {
            case "dom": return "Dom (kafelki sterowania)";
            case "kamery": return "Kamery";
            default: return "Aplikacje";
        }
    }

    public List<String> appOrder() {
        List<String> out = new ArrayList<>();
        for (String x : p.getString(APP_ORDER, "").split(",")) if (!x.trim().isEmpty()) out.add(x.trim());
        return out;
    }

    public void setAppOrder(List<String> pkgs) {
        appsVersion++;
        p.edit().putString(APP_ORDER, android.text.TextUtils.join(",", pkgs)).apply();
    }

    /** Rośnie przy zmianie kolejności kafelków / paska stanu / kamer. */
    public static volatile int listsVersion;

    /** Zapisuje listę (jedna pozycja na linię) – używane przy zmianie kolejności. */
    public void setLines(String key, List<String> lines) {
        listsVersion++;
        p.edit().putString(key, android.text.TextUtils.join("\n", lines)).apply();
    }

    private static String host(String url) {
        try { String h = android.net.Uri.parse(url.trim()).getHost(); return h == null ? "" : h.toLowerCase(); }
        catch (Exception e) { return ""; }
    }

    /** Zapis ze strony konfiguracji. Zwraca true, gdy zmienił się adres HA i trzeba podać token od nowa. */
    public boolean save(Map<String, String> values) {
        String oldHost = host(url()), oldMqtt = String.valueOf(mqttHost());
        SharedPreferences.Editor e = p.edit();
        for (Map.Entry<String, String> v : values.entrySet()) {
            if ((TOKEN.equals(v.getKey()) || MQTT_PASS.equals(v.getKey())) && v.getValue().trim().isEmpty()) continue; // puste = zostaw stare
            e.putString(v.getKey(), v.getValue());
        }
        e.commit();
        listsVersion++; // ekran główny odświeży się także wtedy, gdy teraz widać inną aplikację
        // Sekrety należą do serwera, dla którego je wpisano – nie wysyłaj ich pod nowy adres
        String t = values.get(TOKEN), mp = values.get(MQTT_PASS);
        boolean askToken = !oldHost.equals(host(url())) && !token().isEmpty() && (t == null || t.trim().isEmpty());
        if (askToken) p.edit().remove(TOKEN).commit();
        if (!oldMqtt.equalsIgnoreCase(String.valueOf(mqttHost())) && (mp == null || mp.trim().isEmpty())) p.edit().remove(MQTT_PASS).commit();
        return askToken;
    }
}

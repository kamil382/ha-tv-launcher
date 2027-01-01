package pl.kamil.halauncher;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Mini serwer HTTP na porcie 8765 – konfiguracja z telefonu/komputera zamiast pisania pilotem. */
public class ConfigServer extends Thread {
    public static final int PORT = 8765;
    private final App app;
    private volatile ServerSocket ss;
    private volatile boolean running = true;
    /** Kilka połączeń naraz – przeglądarki otwierają zapasowe połączenia, które nie mogą blokować strony. */
    private final java.util.concurrent.ThreadPoolExecutor pool = new java.util.concurrent.ThreadPoolExecutor(
            0, 8, 20, java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.SynchronousQueue<>());

    public ConfigServer(App app) {
        super("ConfigServer");
        this.app = app;
        setDaemon(true);
    }

    public void shutdown() {
        running = false;
        try { if (ss != null) ss.close(); } catch (IOException ignored) { }
        pool.shutdownNow();
    }

    @Override
    public void run() {
        while (running) {
            try {
                ss = new ServerSocket();
                ss.setReuseAddress(true);
                ss.bind(new InetSocketAddress(PORT));
                while (running) {
                    final Socket s = ss.accept();
                    try {
                        pool.execute(() -> {
                            try { handle(s); } catch (Throwable ignored) { } finally { close(s); }
                        });
                    } catch (java.util.concurrent.RejectedExecutionException e) {
                        close(s);
                    }
                }
            } catch (IOException e) {
                try { if (ss != null) ss.close(); } catch (IOException ignored) { }
                if (running) try { Thread.sleep(5000); } catch (InterruptedException ie) { return; }
            }
        }
    }

    private static void close(Socket s) { try { s.close(); } catch (IOException ignored) { } }

    /** Formularz wysłany z cudzej strony WWW (Origin inny niż adres telewizora) jest odrzucany. */
    private static boolean sameSite(Map<String, String> head) {
        String from = head.get("origin");
        if (from == null) from = head.get("referer");
        if (from == null) return true; // np. curl
        String f = from.replaceFirst("^[a-zA-Z]+://", "").replaceFirst("/.*$", "");
        return f.equalsIgnoreCase(head.get("host")) || f.equalsIgnoreCase(head.get("x-forwarded-host"));
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1 && c != '\n') if (c != '\r') b.write(c);
        if (c == -1 && b.size() == 0) return null;
        return b.toString("ISO-8859-1");
    }

    private void handle(Socket s) throws IOException {
        s.setSoTimeout(8000);
        InputStream in = s.getInputStream();
        String first = readLine(in);
        if (first == null) return;
        String[] parts = first.split(" ");
        if (parts.length < 2) return;
        String method = parts[0], path = parts[1];
        int len = 0;
        String line;
        Map<String, String> head = new HashMap<>();
        while ((line = readLine(in)) != null && !line.isEmpty()) {
            int i = line.indexOf(':');
            if (i > 0) head.put(line.substring(0, i).trim().toLowerCase(), line.substring(i + 1).trim());
        }
        if (head.containsKey("content-length")) len = Math.max(0, Integer.parseInt(head.get("content-length")));
        byte[] body = new byte[Math.min(len, 200_000)];
        int off = 0;
        while (off < body.length) {
            int r = in.read(body, off, body.length - off);
            if (r < 0) break;
            off += r;
        }
        OutputStream out = s.getOutputStream();

        if ("POST".equals(method) && !sameSite(head)) {
            respond(out, "403 Forbidden", "Zapis z innej strony jest zablokowany.");
        } else if ("POST".equals(method) && path.startsWith("/save")) {
            String bodyStr = new String(body, 0, off, StandardCharsets.UTF_8);
            Map<String, String> form = parseForm(bodyStr);
            if (form.containsKey("weather_city")) {
                String city = form.get("weather_city").trim();
                if (city.isEmpty()) app.cfg.setWeatherPlace(null, 0, 0);
                else if (!city.equals(app.cfg.weatherName())) {
                    try {
                        java.util.List<Weather.Place> pl = Weather.searchSync(city);
                        if (!pl.isEmpty()) app.cfg.setWeatherPlace(pl.get(0).name, pl.get(0).lat, pl.get(0).lon);
                    } catch (Exception ignored) { }
                }
            }
            if (form.containsKey("keep_form")) {
                app.cfg.setKeepOnCamera(form.containsKey("keep_cam"));
                app.cfg.setKeepOnHome(form.containsKey("keep_home"));
                app.cfg.setWakeable(form.containsKey("wakeable"));
                TvEntity.applyWakeable();
                app.cfg.setStayAwake(form.containsKey("stay_awake"));
                StayAwake.apply();
            }
            if (form.containsKey("icons_form")) {
                java.util.List<String> iconIds = new java.util.ArrayList<>(app.cfg.list(Config.TILES));
                iconIds.addAll(app.cfg.list(Config.SENSORS));
                for (String id : iconIds) {
                    String v = form.get("i|" + id);
                    if (v != null) app.cfg.setTileIcon(id, v);
                }
            }
            if (form.containsKey("names_form")) {
                for (String k : app.cfg.nameableKeys()) {
                    String v = form.get("n|" + Integer.toHexString(k.hashCode()));
                    if (v != null) app.cfg.setCustomName(k, v);
                }
            }
            if (form.containsKey("apps_form")) {
                java.util.Set<String> shown = new java.util.HashSet<>(parseMulti(bodyStr, "app"));
                java.util.Set<String> hidden = new java.util.HashSet<>();
                for (AppList.Item it : AppList.load(app, false)) if (!shown.contains(it.pkg)) hidden.add(it.pkg);
                app.cfg.setHiddenApps(hidden);
            }
            Map<String, String> v = new HashMap<>();
            for (String k : new String[]{Config.URL, Config.TOKEN, Config.TILES, Config.SENSORS, Config.CAMERAS, Config.EVENT, Config.GO2RTC, Config.DEVICE, Config.MQTT_HOST, Config.MQTT_PORT, Config.MQTT_USER, Config.MQTT_PASS, Config.INSTALL})
                if (form.containsKey(k)) v.put(k, form.get(k));
            if (v.containsKey(Config.CAMERAS)) v.put(Config.CAMERAS, CamSrc.unmask(v.get(Config.CAMERAS), app.cfg.raw(Config.CAMERAS)));
            boolean askToken = app.cfg.save(v);
            if (v.containsKey(Config.INSTALL)) app.cfg.installListSaved();
            app.configChanged();
            redirect(out, askToken ? "/?saved=1&token=1" : "/?saved=1");
        } else if (path.startsWith("/test")) {
            app.ha.fireNotify("Test powiadomienia", "Tak będą wyglądać powiadomienia z Home Assistant.", 8);
            redirect(out, "/?test=1");
        } else if (path.equals("/") || path.startsWith("/?")) {
            respond(out, "200 OK", page(path.contains("saved=1"), path.contains("token=1")));
        } else {
            respond(out, "404 Not Found", "Nie znaleziono");
        }
    }

    private static Map<String, String> parseForm(String b) {
        Map<String, String> m = new HashMap<>();
        for (String pair : b.split("&")) {
            int i = pair.indexOf('=');
            if (i <= 0) continue;
            try {
                m.put(URLDecoder.decode(pair.substring(0, i), "UTF-8"), URLDecoder.decode(pair.substring(i + 1), "UTF-8"));
            } catch (Exception ignored) { }
        }
        return m;
    }

    private static List<String> parseMulti(String b, String key) {
        List<String> out = new ArrayList<>();
        for (String pair : b.split("&")) {
            int i = pair.indexOf('=');
            if (i <= 0) continue;
            try {
                if (URLDecoder.decode(pair.substring(0, i), "UTF-8").equals(key))
                    out.add(URLDecoder.decode(pair.substring(i + 1), "UTF-8"));
            } catch (Exception ignored) { }
        }
        return out;
    }

    private static void redirect(OutputStream out, String loc) throws IOException {
        out.write(("HTTP/1.1 303 See Other\r\nLocation: " + loc + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private static void respond(OutputStream out, String status, String html) throws IOException {
        byte[] b = html.getBytes(StandardCharsets.UTF_8);
        out.write(("HTTP/1.1 " + status + "\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: " + b.length
                + "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(b);
        out.flush();
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private String page(boolean saved, boolean askToken) {
        Config c = app.cfg;
        StringBuilder h = new StringBuilder();
        h.append("<!doctype html><html lang=pl><head><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>")
         .append("<title>HA TV Launcher</title><style>")
         .append("body{font-family:system-ui,sans-serif;background:#111820;color:#e6edf3;margin:0;padding:20px;max-width:900px}")
         .append("h1{font-size:22px}label{display:block;margin:16px 0 4px;font-weight:600}")
         .append("input,textarea{width:100%;box-sizing:border-box;background:#1b2733;color:#fff;border:1px solid #33475b;border-radius:8px;padding:10px;font:14px monospace}")
         .append("textarea{height:110px}button,.b{background:#41bdf5;color:#000;border:0;border-radius:8px;padding:10px 18px;font-weight:700;margin-top:16px;cursor:pointer;text-decoration:none;display:inline-block}")
         .append(".s{color:#8b98a5;font-size:13px}.ok{background:#1f4d3a;padding:10px;border-radius:8px}")
         .append("details{margin:6px 0}summary{cursor:pointer;font-weight:600}.e{display:flex;gap:6px;align-items:center;padding:3px 0;font-size:13px}")
         .append(".e span{flex:1;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}.e a{background:#26384a;color:#9fd8f7;border-radius:6px;padding:3px 8px;font-size:12px;text-decoration:none}")
         .append(".apps{columns:2;column-gap:24px}.app{display:flex;gap:8px;align-items:center;font-weight:400;margin:4px 0;break-inside:avoid}.app input{width:auto}")
         .append("@media(max-width:600px){.apps{columns:1}}")
         .append("</style></head><body><h1>HA TV Launcher</h1>");
        h.append("<p class=s>Wersja ").append(esc(Updater.currentName(app))).append(" · by iHomeTech</p>");
        // czas korzystania dziś
        if (UsageTracker.hasPermission(app)) {
            java.util.List<UsageTracker.Entry> use = UsageTracker.today(app);
            h.append("<details open><summary><b>Czas korzystania dziś: ").append(UsageTracker.fmt(UsageTracker.totalMs(use)))
             .append("</b></summary><table style='width:100%;font-size:14px;margin:8px 0'>");
            for (UsageTracker.Entry e : use)
                h.append("<tr><td>").append(esc(e.label)).append("</td><td class=s>sensor.ha_launcher_").append(esc(c.deviceSlug())).append("_").append(esc(Config.slug(e.label)))
                 .append("</td><td style='text-align:right'>").append(UsageTracker.fmt(e.ms)).append("</td></tr>");
            h.append("</table></details>");
        } else {
            h.append("<p class=s>Czas korzystania z aplikacji: brak dostępu do statystyk użycia (nadaj w Ustawieniach aplikacji na TV).</p>");
        }
        String crash = app.lastCrash();
        if (crash != null) h.append("<details><summary class=s>Ostatnia awaria aplikacji</summary><pre style='white-space:pre-wrap;font-size:11px;color:#f0a0a0'>")
                .append(esc(crash)).append("</pre></details>");
        h.append("<p class=s>Status połączenia: <b>").append(esc(app.ha.status)).append("</b></p>");
        if (saved) h.append("<p class=ok>Zapisano – launcher łączy się ponownie.</p>");
        if (askToken) h.append("<p class=ok style='background:#5a3a14'>Adres Home Assistant się zmienił, dlatego stary token został usunięty. Wklej token dla nowego adresu.</p>");
        h.append("<form method=post action=/save>")
         .append("<label>Adres Home Assistant</label><input name=url value=\"").append(esc(c.url())).append("\">")
         .append("<label>Long-lived access token</label><input name=token type=password placeholder=\"")
         .append(c.token().isEmpty() ? "wklej token (Profil → Bezpieczeństwo → Tokeny)" : "••• zapisany – zostaw puste, żeby nie zmieniać")
         .append("\">")
         .append("<label>Kafelki sterowania (światła, rolety, sceny, skrypty…) – jeden na linię</label><textarea id=tiles name=tiles>").append(esc(c.raw(Config.TILES))).append("</textarea>")
         .append("<label>Pasek stanu (temperatury, pogoda, PV, bateria…)</label><textarea id=sensors name=sensors>").append(esc(c.raw(Config.SENSORS))).append("</textarea>")
         .append("<label>Kamery – jedna na linię, opcjonalnie <code>Nazwa | źródło</code></label>")
         .append("<p class=s>Źródła: <code>camera.brama</code> (encja HA, na żywo przez HA) · <code>go2rtc:brama</code> (strumień z go2rtc / WebRTC Camera) · ")
         .append("<code>Podjazd | rtsp://user:hasło@192.168.100.50:554/stream1</code> (RTSP – przez go2rtc, a bez go2rtc bezpośrednio)</p>")
         .append("<textarea id=cameras name=cameras>").append(esc(CamSrc.mask(c.raw(Config.CAMERAS)))).append("</textarea>")
         .append("<p class=s>Zapisane hasła są pokazane jako \u2022\u2022\u2022 – zostaw je tak, a się nie zmienią.</p>")
         .append("<label>Adres go2rtc (WebRTC Camera / go2rtc, port 1984) – zostaw puste, jeśli nie używasz</label><input name=go2rtc value=\"").append(esc(c.go2rtc())).append("\">")
         .append("<label>Nazwa urządzenia (czujnik w HA: sensor.ha_launcher_").append(esc(c.deviceSlug())).append("_czas_korzystania)</label><input name=device_name value=\"").append(esc(c.raw(Config.DEVICE))).append("\" placeholder=\"").append(esc(android.os.Build.MODEL)).append("\">")
         .append("<label>Telewizor jako urządzenie w HA (MQTT) – status: ").append(esc(TvEntity.status)).append("</label>")
         .append("<p class=s>Broker MQTT (np. Mosquitto w HA). Pusty adres = adres Home Assistant. Pusty użytkownik = MQTT wyłączone (wtedy tylko stany przez REST).</p>")
         .append("<div style='display:flex;gap:8px'><input name=mqtt_host placeholder=\"").append(esc(c.mqttHost())).append("\" value=\"").append(esc(c.raw(Config.MQTT_HOST)))
         .append("\"><input style='max-width:110px' name=mqtt_port placeholder=1883 value=\"").append(esc(c.raw(Config.MQTT_PORT))).append("\"></div>")
         .append("<div style='display:flex;gap:8px;margin-top:8px'><input name=mqtt_user placeholder=\"użytkownik MQTT\" value=\"").append(esc(c.mqttUser()))
         .append("\"><input name=mqtt_pass type=password placeholder=\"").append(c.mqttPass().isEmpty() ? "hasło MQTT" : "••• zapisane – zostaw puste").append("\"></div>")
         .append("<label>Instalator aplikacji – jedna na linię: <code>Nazwa | link do APK albo play:pakiet | pakiet</code></label>")
         .append("<p class=s>Link do APK (np. ze strony producenta) albo <code>{HA}/local/…</code> dla pliku z folderu <code>/config/www</code> w Home Assistant.</p>")
         .append("<textarea name=install_list>").append(esc(c.installList())).append("</textarea>")
         .append("<label>Pogoda – miasto (puste = lokalizacja domu z Home Assistant)</label><input name=weather_city value=\"").append(esc(c.weatherName())).append("\" placeholder=\"np. Kraków\">")
         .append("<label>Nazwa zdarzenia powiadomień</label><input name=event value=\"").append(esc(c.event())).append("\">")
         ;
        // wygaszacz
        h.append("<label>Wygaszacz i uśpienie</label><input type=hidden name=keep_form value=1>")
         .append("<label class=app><input type=checkbox name=stay_awake").append(c.stayAwake() ? " checked" : "")
         .append("> Nigdy nie usypiaj: bez wygaszacza i bez uśpienia, w każdej aplikacji</label>")
         .append("<label class=app><input type=checkbox name=keep_cam").append(c.keepOnCamera() ? " checked" : "")
         .append("> Nie wygaszaj, gdy kamera jest otwarta (pełny ekran / okienko PiP)</label>")
         .append("<label class=app><input type=checkbox name=keep_home").append(c.keepOnHome() ? " checked" : "")
         .append("> Nie wygaszaj na ekranie głównym, gdy są na nim kamery</label>")
         .append("<label class=app><input type=checkbox name=wakeable").append(c.wakeable() ? " checked" : "")
         .append("> Wybudzanie przez MQTT: utrzymuj połączenie w uśpieniu (trochę większy pobór prądu)</label>");
        // ikony kafelków
        java.util.List<String> tileIds = new java.util.ArrayList<>(c.list(Config.TILES));
        for (String sid : c.list(Config.SENSORS)) if (!tileIds.contains(sid)) tileIds.add(sid);
        if (!tileIds.isEmpty()) {
            h.append("<label>Ikony kafelków i czujników</label><p class=s>„automatyczna” = ikona z Home Assistant albo wg typu urządzenia.</p>")
             .append("<input type=hidden name=icons_form value=1>");
            for (String id : tileIds) {
                Icons.Icon cur = TileIcon.resolve(id, app.ha.state(id), app.ha.attrs(id));
                String chosen = c.tileIcon(id);
                String sel = "i_" + Math.abs(id.hashCode());
                h.append("<div class=e style='gap:12px'><svg id=").append(sel).append("_svg viewBox='0 0 24 24' width=28 height=28 fill='#ffc14d'><path d='")
                 .append(cur.svgPath).append("'/></svg><span>").append(esc(app.ha.name(id))).append(" <i class=s>").append(esc(id)).append("</i></span>")
                 .append("<select style='width:auto;background:#1b2733;color:#fff;border:1px solid #33475b;border-radius:8px;padding:6px' name=\"i|")
                 .append(esc(id)).append("\" onchange=\"ico('").append(sel).append("',this.value)\"><option value=auto>automatyczna</option>");
                for (Icons.Icon ic : Icons.ALL)
                    h.append("<option value=").append(ic.name).append(ic.name.equals(chosen) ? " selected" : "").append(">").append(esc(ic.label)).append("</option>");
                h.append("</select></div>");
            }
            h.append("<script>var IC={");
            for (Icons.Icon ic : Icons.ALL) h.append("'").append(ic.name).append("':'").append(ic.svgPath).append("',");
            h.append("};function ico(id,n){var p=IC[n];if(p)document.querySelector('#'+id+'_svg path').setAttribute('d',p);}</script>");
        }
        // własne nazwy
        java.util.List<String> keys = c.nameableKeys();
        if (!keys.isEmpty()) {
            h.append("<label>Nazwy wyświetlane na TV</label><p class=s>Puste pole = nazwa z Home Assistant / z listy kamer.</p>")
             .append("<input type=hidden name=names_form value=1><div>");
            for (String k : keys) {
                String def = k.contains("://") || k.startsWith("go2rtc:") ? null : app.ha.haName(k);
                for (CamSrc cs : c.cameras()) if (cs.src.equals(k)) def = cs.defaultName();
                String cur = c.customName(k);
                String shown = CamSrc.mask(k);
                h.append("<div class=e style='gap:12px'><span title=\"").append(esc(shown)).append("\"><i class=s>")
                 .append(esc(shown.length() > 60 ? shown.substring(0, 57) + "…" : shown)).append("</i></span>")
                 .append("<input style='flex:1' name=\"n|").append(Integer.toHexString(k.hashCode())).append("\" value=\"").append(esc(cur == null ? "" : cur))
                 .append("\" placeholder=\"").append(esc(def == null ? "" : def)).append("\"></div>");
            }
            h.append("</div>");
        }
        // aplikacje na ekranie głównym
        java.util.Set<String> hidden = c.hiddenApps();
        h.append("<label>Aplikacje na ekranie głównym</label><p class=s>Zaznaczone są widoczne. Na TV zmienisz to w Ustawienia aplikacji → Aplikacje.</p>")
         .append("<p class=s><a href=# onclick=\"return all(true)\">zaznacz wszystkie</a> · <a href=# onclick=\"return all(false)\">odznacz wszystkie</a></p>")
         .append("<input type=hidden name=apps_form value=1><div class=apps>");
        for (AppList.Item it : AppList.load(app, false)) {
            h.append("<label class=app><input type=checkbox name=app value=\"").append(esc(it.pkg)).append("\"")
             .append(hidden.contains(it.pkg) ? "" : " checked").append("> ").append(esc(it.label))
             .append(" <i class=s>").append(esc(it.pkg)).append("</i></label>");
        }
        h.append("</div><button type=submit>Zapisz</button> <a class=b href=/test>Testowe powiadomienie</a></form>");

        JSONArray all = app.ha.fetchAllStates();
        if (all != null) {
            TreeMap<String, List<String[]>> byDomain = new TreeMap<>();
            for (int i = 0; i < all.length(); i++) {
                JSONObject o = all.optJSONObject(i);
                if (o == null) continue;
                String id = o.optString("entity_id");
                JSONObject a = o.optJSONObject("attributes");
                String name = a != null ? a.optString("friendly_name", id) : id;
                String d = id.substring(0, Math.max(0, id.indexOf('.')));
                List<String[]> l = byDomain.get(d);
                if (l == null) { l = new ArrayList<>(); byDomain.put(d, l); }
                l.add(new String[]{id, name});
            }
            h.append("<h1 style='margin-top:32px'>Encje w Home Assistant</h1><p class=s>Kliknij, żeby dodać do listy powyżej, potem Zapisz.</p>");
            for (Map.Entry<String, List<String[]>> e : byDomain.entrySet()) {
                h.append("<details><summary>").append(esc(e.getKey())).append(" (").append(e.getValue().size()).append(")</summary>");
                for (String[] en : e.getValue()) {
                    String id = esc(en[0]);
                    h.append("<div class=e><span title=\"").append(id).append("\">").append(esc(en[1]))
                     .append(" <i class=s>").append(id).append("</i></span>")
                     .append("<a href=# onclick=\"return add('tiles','").append(id).append("')\">+ kafel</a>")
                     .append("<a href=# onclick=\"return add('sensors','").append(id).append("')\">+ stan</a>");
                    if (en[0].startsWith("camera."))
                        h.append("<a href=# onclick=\"return add('cameras','").append(id).append("')\">+ kamera</a>");
                    h.append("</div>");
                }
                h.append("</details>");
            }
        } else if (c.configured()) {
            h.append("<p class=s>Nie udało się pobrać listy encji – sprawdź adres i token.</p>");
        }
        h.append("<script>function all(v){document.querySelectorAll('input[name=app]').forEach(function(e){e.checked=v});return false;}")
         .append("function add(t,id){var e=document.getElementById(t);var v=e.value.trim();")
         .append("if((v+'\\n').indexOf(id+'\\n')<0)e.value=(v?v+'\\n':'')+id;e.scrollIntoView({block:'center'});return false;}</script>")
         .append("</body></html>");
        return h.toString();
    }
}

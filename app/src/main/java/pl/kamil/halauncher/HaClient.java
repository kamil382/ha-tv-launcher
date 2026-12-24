package pl.kamil.halauncher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;

/** Lekki klient WebSocket API Home Assistant: stany wybranych encji, wywołania usług, powiadomienia. */
public class HaClient {

    public interface Listener {
        void onStates();
        void onStatus(String status, boolean connected);
        void onNotify(String title, String message, int seconds);
    }

    public interface BitmapCallback { void onBitmap(Bitmap b); }
    public interface ResultCallback { void onResult(JSONObject result, String error); }

    private final ConcurrentHashMap<Integer, ResultCallback> pending = new ConcurrentHashMap<>();
    private final java.util.Set<String> inFlight = java.util.Collections.newSetFromMap(new ConcurrentHashMap<>());
    private volatile boolean statesPosted;
    /** Lista encji przyszła z HA – brak encji na liście znaczy, że HA jej nie zna. */
    public volatile boolean statesLoaded;
    private volatile boolean freshStates, authFailed;
    private volatile long connectingSince, heard;
    private String lastUrl = "";

    public final ConcurrentHashMap<String, JSONObject> states = new ConcurrentHashMap<>();
    public volatile String status = "rozłączony";
    public volatile boolean connected;

    private final Config cfg;
    private final OkHttpClient http;      // WebSocket (bez limitu odczytu)
    private final OkHttpClient rest;      // obrazy i REST – zawsze z limitem czasu
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final AtomicInteger ids = new AtomicInteger(1);

    private WebSocket ws;
    private volatile int gen;
    private volatile int subEntitiesId = -1, subNotifyId = -1, subCmdId = -1;
    private long backoff = 2000;

    public HaClient(Context c, Config cfg) {
        this.cfg = cfg;
        http = Tls.apply(new OkHttpClient.Builder())
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.SECONDS)
                .pingInterval(30, TimeUnit.SECONDS)
                .build();
        rest = Tls.apply(new OkHttpClient.Builder())
                .connectTimeout(6, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .callTimeout(15, TimeUnit.SECONDS)
                .build();
    }

    public void addListener(Listener l) { if (!listeners.contains(l)) listeners.add(l); }
    public void removeListener(Listener l) { listeners.remove(l); }

    // ---------------- połączenie ----------------

    public synchronized void connect() {
        final int g = ++gen;
        if (ws != null) { ws.cancel(); ws = null; }
        connected = false;
        authFailed = false;
        failPending();
        // krótka przerwa w sieci nie czyści kafelków – stare stany znikają dopiero po odebraniu nowych
        if (!lastUrl.equals(cfg.url()) || !cfg.configured()) { states.clear(); statesLoaded = false; fireStates(); }
        lastUrl = cfg.url();
        if (!cfg.configured()) { setStatus("brak konfiguracji", false); return; }
        connectingSince = android.os.SystemClock.elapsedRealtime();
        String wsUrl = cfg.url().replaceFirst("^http", "ws") + "/api/websocket";
        setStatus("łączenie…", false);
        try {
            Request req = new Request.Builder().url(wsUrl).build();
            ws = http.newWebSocket(req, new WsListener(g));
        } catch (Exception e) {
            setStatus("zły adres HA", false);
        }
    }

    public void ensureConnected() {
        if (connected || authFailed || !cfg.configured()) return;
        // nie przerywaj trwającego łączenia
        if (connectingSince != 0 && android.os.SystemClock.elapsedRealtime() - connectingSince < 15_000) return;
        connect();
    }

    /** Sieć wróciła albo telewizor się obudził: łącz od razu, a gdy połączenie niby jest – sprawdź, czy HA odpowiada. */
    public void wake() {
        main.post(() -> {
            if (!connected) {
                backoff = 2000;
                ensureConnected();
                return;
            }
            final WebSocket w = ws;
            final int g = gen;
            final long asked = android.os.SystemClock.elapsedRealtime();
            if (w == null) return;
            try { send(w, new JSONObject().put("type", "ping"), null); } catch (JSONException e) { return; }
            main.postDelayed(() -> { if (g == gen && heard < asked) connect(); }, 8000);
        });
    }

    /** Zerwane połączenie: kto czekał na odpowiedź (np. kamera), dostaje błąd zamiast czekać bez końca. */
    private void failPending() {
        for (Integer id : pending.keySet()) {
            final ResultCallback cb = pending.remove(id);
            if (cb != null) main.post(() -> cb.onResult(null, "brak połączenia z HA"));
        }
    }

    /** Numer i wysyłka razem – HA wymaga rosnących numerów, a wysyłają różne wątki. */
    private synchronized int send(WebSocket w, JSONObject msg, ResultCallback cb) throws JSONException {
        final int id = ids.getAndIncrement();
        msg.put("id", id);
        if (cb != null) {
            pending.put(id, cb);
            main.postDelayed(() -> { ResultCallback c = pending.remove(id); if (c != null) c.onResult(null, "HA nie odpowiada"); }, 20_000);
        }
        w.send(msg.toString());
        return id;
    }

    private void toast(final String s) {
        main.post(() -> android.widget.Toast.makeText(App.I, s, android.widget.Toast.LENGTH_LONG).show());
    }

    private void scheduleReconnect(final int g, long delay) {
        main.postDelayed(() -> { if (g == gen) connect(); }, delay);
    }

    private class WsListener extends WebSocketListener {
        final int g;
        WsListener(int g) { this.g = g; }

        @Override public void onMessage(WebSocket w, String text) {
            if (g != gen) return;
            heard = android.os.SystemClock.elapsedRealtime();
            try { handle(w, text); } catch (JSONException ignored) { }
        }

        @Override public void onFailure(WebSocket w, Throwable t, Response r) {
            if (g != gen) return;
            connected = false;
            connectingSince = 0;
            failPending();
            if (authFailed) return; // zły token: bez ponawiania co kilka sekund
            setStatus("brak połączenia, ponawiam…", false);
            scheduleReconnect(g, backoff);
            backoff = Math.min(backoff * 2, 30000);
        }

        @Override public void onClosing(WebSocket w, int code, String reason) {
            w.close(1000, null);
            onFailure(w, null, null);
        }
    }

    private void handle(WebSocket w, String text) throws JSONException {
        JSONObject m = new JSONObject(text);
        switch (m.optString("type")) {
            case "auth_required":
                w.send(new JSONObject().put("type", "auth").put("access_token", cfg.token()).toString());
                break;
            case "auth_ok":
                backoff = 2000;
                connected = true;
                setStatus("połączono", true);
                subscribe(w);
                break;
            case "auth_invalid":
                connected = false;
                authFailed = true;
                setStatus("nieprawidłowy token – wklej nowy na stronie konfiguracji", false);
                scheduleReconnect(gen, 15 * 60_000);
                break;
            case "event": {
                int id = m.optInt("id");
                JSONObject ev = m.optJSONObject("event");
                if (ev == null) break;
                if (id == subEntitiesId) {
                    if (freshStates) { states.clear(); freshStates = false; }
                    applyCompressed(ev);
                    statesLoaded = true;
                    fireStates();
                } else if (id == subCmdId) {
                    JSONObject d = ev.optJSONObject("data");
                    if (d == null) break;
                    String dev = d.optString("device", "");
                    if (!dev.isEmpty() && !dev.equalsIgnoreCase(cfg.deviceName()) && !dev.equalsIgnoreCase(cfg.deviceSlug())) break;
                    final String cmd = d.optString("command", "");
                    final String val = d.has("value") ? d.optString("value") : d.optString("app", null);
                    main.post(() -> TvEntity.command(cmd, val));
                } else if (id == subNotifyId) {
                    JSONObject d = ev.optJSONObject("data");
                    if (d == null) d = new JSONObject();
                    final int dur = d.optInt("duration", 10);
                    if (d.optBoolean("close_cameras")) main.post(PipManager::closeAll);
                    final String cam = d.optString("camera", "");
                    if (!cam.isEmpty()) {
                        final int camDur = d.optInt("camera_duration", d.has("duration") ? dur : 60);
                        main.post(() -> PipManager.open(App.I, PipManager.find(cam), camDur));
                    }
                    if (d.has("title") || d.has("message") || (cam.isEmpty() && !d.optBoolean("close_cameras")))
                        fireNotify(d.optString("title", "Home Assistant"), d.optString("message", ""), dur);
                }
                break;
            }
            case "result": {
                final ResultCallback cb = pending.remove(m.optInt("id"));
                if (cb != null) {
                    final JSONObject res = m.optJSONObject("result");
                    JSONObject er = m.optJSONObject("error");
                    final String err = m.optBoolean("success") ? null : (er != null ? er.optString("message") : "błąd");
                    main.post(() -> cb.onResult(res, err));
                    break;
                }
                if (!m.optBoolean("success", true)) {
                    JSONObject err = m.optJSONObject("error");
                    if (err != null) toast("Home Assistant: " + err.optString("message"));
                }
                break;
            }
        }
    }

    private void subscribe(WebSocket w) throws JSONException {
        List<String> ents = cfg.allEntities();
        if (!ents.isEmpty()) {
            JSONArray arr = new JSONArray();
            for (String e : ents) arr.put(e);
            freshStates = true;
            subEntitiesId = send(w, new JSONObject().put("type", "subscribe_entities").put("entity_ids", arr), null);
        } else {
            states.clear();
        }
        subNotifyId = send(w, new JSONObject().put("type", "subscribe_events").put("event_type", cfg.event()), null);
        subCmdId = send(w, new JSONObject().put("type", "subscribe_events").put("event_type", "tv_launcher_command"), null);
    }

    /** Format "compressed state" z subscribe_entities: a = dodane, c = zmiany (+/-), r = usunięte. */
    private void applyCompressed(JSONObject ev) throws JSONException {
        JSONObject add = ev.optJSONObject("a");
        if (add != null) {
            Iterator<String> it = add.keys();
            while (it.hasNext()) {
                String id = it.next();
                JSONObject e = add.getJSONObject(id);
                JSONObject st = new JSONObject();
                st.put("s", e.optString("s"));
                JSONObject a = e.optJSONObject("a");
                st.put("a", a != null ? a : new JSONObject());
                states.put(id, st);
            }
        }
        JSONObject ch = ev.optJSONObject("c");
        if (ch != null) {
            Iterator<String> it = ch.keys();
            while (it.hasNext()) {
                String id = it.next();
                JSONObject cur = states.get(id);
                if (cur == null) continue;
                JSONObject n = new JSONObject(cur.toString());
                JSONObject attrs = n.optJSONObject("a");
                if (attrs == null) { attrs = new JSONObject(); n.put("a", attrs); }
                JSONObject diff = ch.getJSONObject(id);
                JSONObject plus = diff.optJSONObject("+");
                if (plus != null) {
                    if (plus.has("s")) n.put("s", plus.optString("s"));
                    JSONObject pa = plus.optJSONObject("a");
                    if (pa != null) {
                        Iterator<String> ki = pa.keys();
                        while (ki.hasNext()) { String k = ki.next(); attrs.put(k, pa.get(k)); }
                    }
                }
                JSONObject minus = diff.optJSONObject("-");
                if (minus != null) {
                    JSONArray ma = minus.optJSONArray("a");
                    if (ma != null) for (int i = 0; i < ma.length(); i++) attrs.remove(ma.optString(i));
                }
                states.put(id, n);
            }
        }
        JSONArray rem = ev.optJSONArray("r");
        if (rem != null) for (int i = 0; i < rem.length(); i++) states.remove(rem.optString(i));
    }

    // ---------------- akcje ----------------

    public void toggle(String entityId) {
        String domain = entityId.substring(0, entityId.indexOf('.'));
        String d = domain, s;
        switch (domain) {
            case "light": case "switch": case "fan": case "input_boolean": case "automation":
            case "cover": case "media_player": case "climate": case "humidifier": case "siren": case "valve":
                s = "toggle"; break;
            case "scene": case "script":
                s = "turn_on"; break;
            case "button": case "input_button":
                s = "press"; break;
            case "lock":
                s = "locked".equals(state(entityId)) ? "unlock" : "lock"; break;
            default:
                d = "homeassistant"; s = "toggle";
        }
        WebSocket w = ws;
        if (w == null || !connected) { toast("Brak połączenia z Home Assistant"); ensureConnected(); return; }
        try {
            send(w, new JSONObject()
                    .put("type", "call_service")
                    .put("domain", d)
                    .put("service", s)
                    .put("target", new JSONObject().put("entity_id", entityId)), null);
        } catch (JSONException ignored) { }
    }

    /** Prosi HA o adres HLS kamery (camera/stream). Wynik: {"url": "/api/hls/.../master_playlist.m3u8"}. */
    public void requestStream(String entityId, ResultCallback cb) {
        WebSocket w = ws;
        if (w == null || !connected) { cb.onResult(null, "brak połączenia z HA"); return; }
        try {
            send(w, new JSONObject().put("type", "camera/stream").put("entity_id", entityId), cb);
        } catch (JSONException e) {
            cb.onResult(null, e.getMessage());
        }
    }

    /** Statystyki godzinowe z HA (dla długich okresów – lekkie nawet przy czujniku zmieniającym się co sekundę). */
    public void requestStatistics(String entityId, String startIso, ResultCallback cb) {
        WebSocket w = ws;
        if (w == null || !connected) { cb.onResult(null, "brak połączenia z HA"); return; }
        try {
            send(w, new JSONObject().put("type", "recorder/statistics_during_period").put("start_time", startIso)
                    .put("period", "hour").put("statistic_ids", new JSONArray().put(entityId))
                    .put("types", new JSONArray().put("mean").put("min").put("max")), cb);
        } catch (JSONException e) {
            cb.onResult(null, e.getMessage());
        }
    }

    public void fetchCamera(String entityId, final int maxWidth, final BitmapCallback cb) {
        fetchImage(cfg.url() + "/api/camera_proxy/" + entityId, true, maxWidth, cb);
    }

    // ---------- go2rtc ----------

    public interface BoolCallback { void on(boolean v); }

    /**
     * go2rtc odtwarza po adresie (rtsp://…) tylko strumienie, które zna. Nieznany dopisujemy
     * tymczasowo (PATCH – bez zapisu w jego konfiguracji). „then” zawsze wraca w wątku głównym.
     */
    public void go2rtcEnsure(final String base, final String src, final Runnable then) {
        final String q = CamSrc.enc(src);
        go2rtcGet(base + "/api/streams?src=" + q, false, (code, body) -> {
            if (code != 404) { main.post(then); return; }
            go2rtcGet(base + "/api/streams?name=" + q + "&src=" + q, true, (c2, b2) -> main.post(then));
        });
    }

    /** Czy kamera ma dźwięk (w jakimkolwiek formacie) – działa, gdy strumień jest właśnie otwarty. */
    public void go2rtcHasSound(String base, String src, final BoolCallback cb) {
        go2rtcGet(base + "/api/streams?src=" + CamSrc.enc(src), false,
                (code, body) -> main.post(() -> cb.on(code == 200 && body.contains("\"audio, recvonly"))));
    }

    private interface TextCallback { void on(int code, String body); }

    private void go2rtcGet(String url, boolean patch, final TextCallback cb) {
        Request req;
        try {
            Request.Builder b = new Request.Builder().url(url);
            if (patch) b.patch(okhttp3.RequestBody.create(null, new byte[0]));
            req = b.build();
        } catch (Exception e) { cb.on(0, ""); return; }
        rest.newCall(req).enqueue(new Callback() {
            @Override public void onFailure(Call call, IOException e) { cb.on(0, ""); }
            @Override public void onResponse(Call call, Response response) {
                String s = "";
                try (ResponseBody b = response.body()) { if (b != null) s = b.string(); } catch (Exception ignored) { }
                cb.on(response.code(), s);
            }
        });
    }

    public void fetchImage(final String url, boolean auth, final int maxWidth, final BitmapCallback cb) {
        if (url == null || (auth && !cfg.configured())) return;
        if (!inFlight.add(url)) return; // poprzednie pobranie jeszcze trwa
        Request req;
        try {
            Request.Builder b = new Request.Builder().url(url);
            if (auth) b.header("Authorization", "Bearer " + cfg.token());
            req = b.build();
        } catch (Exception e) { inFlight.remove(url); return; }
        rest.newCall(req).enqueue(new Callback() {
            @Override public void onFailure(Call call, IOException e) { inFlight.remove(url); }
            @Override public void onResponse(Call call, Response response) {
                inFlight.remove(url);
                try (ResponseBody body = response.body()) {
                    if (!response.isSuccessful() || body == null) return;
                    byte[] bytes = body.bytes();
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
                    int sample = 1;
                    while (o.outWidth / (sample * 2) >= maxWidth) sample *= 2;
                    BitmapFactory.Options o2 = new BitmapFactory.Options();
                    o2.inSampleSize = sample;
                    o2.inPreferredConfig = Bitmap.Config.RGB_565;
                    final Bitmap b = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o2);
                    if (b != null) main.post(() -> cb.onBitmap(b));
                } catch (Exception ignored) { }
            }
        });
    }

    /** Ustawia stan encji w HA przez REST (POST /api/states/<id>). Asynchronicznie. */
    public void postState(String entityId, JSONObject body) {
        if (!cfg.configured()) return;
        try {
            rest.newCall(stateUrl(entityId)
                    .post(okhttp3.RequestBody.create(okhttp3.MediaType.parse("application/json"), body.toString()))
                    .build()).enqueue(IGNORE);
        } catch (Exception ignored) { }
    }

    /** Usuwa z HA stan założony wcześniej przez postState (DELETE /api/states/<id>). */
    public void deleteState(String entityId) {
        if (!cfg.configured()) return;
        try { rest.newCall(stateUrl(entityId).delete().build()).enqueue(IGNORE); } catch (Exception ignored) { }
    }

    private Request.Builder stateUrl(String entityId) {
        return new Request.Builder().url(cfg.url() + "/api/states/" + entityId).header("Authorization", "Bearer " + cfg.token());
    }

    private static final Callback IGNORE = new Callback() {
        @Override public void onFailure(Call call, IOException e) { }
        @Override public void onResponse(Call call, Response response) { response.close(); }
    };

    /** Historia encji z HA (REST /api/history/period) jako strumień – czytać na bieżąco i zamknąć. Tylko z wątku tła. */
    public Response openHistory(String entityId, String startIso, String endIso) {
        if (!cfg.configured()) return null;
        try {
            String url = cfg.url() + "/api/history/period/" + java.net.URLEncoder.encode(startIso, "UTF-8")
                    + "?filter_entity_id=" + entityId + "&minimal_response&no_attributes&end_time="
                    + java.net.URLEncoder.encode(endIso, "UTF-8");
            Request req = new Request.Builder().url(url).header("Authorization", "Bearer " + cfg.token()).build();
            OkHttpClient slow = rest.newBuilder().readTimeout(40, TimeUnit.SECONDS).callTimeout(60, TimeUnit.SECONDS).build();
            Response r = slow.newCall(req).execute();
            if (r.isSuccessful() && r.body() != null) return r;
            r.close();
        } catch (Exception ignored) { }
        return null;
    }

    /** Synchronicznie – tylko z wątku tła (strona konfiguracji). */
    public JSONArray fetchAllStates() {
        if (!cfg.configured()) return null;
        try {
            Request req = new Request.Builder().url(cfg.url() + "/api/states")
                    .header("Authorization", "Bearer " + cfg.token()).build();
            try (Response r = rest.newCall(req).execute()) {
                if (!r.isSuccessful() || r.body() == null) return null;
                return new JSONArray(r.body().string());
            }
        } catch (Exception e) {
            return null;
        }
    }

    // ---------------- odczyt stanów ----------------

    public String state(String id) {
        JSONObject st = states.get(id);
        return st == null ? null : st.optString("s");
    }

    public JSONObject attrs(String id) {
        JSONObject st = states.get(id);
        JSONObject a = st == null ? null : st.optJSONObject("a");
        return a == null ? new JSONObject() : a;
    }

    public String name(String id) {
        String custom = cfg.customName(id);
        return custom != null ? custom : haName(id);
    }

    /** Nazwa z Home Assistant (bez własnej nazwy z launchera). */
    public String haName(String id) {
        if (!id.contains(".") || id.contains("://")) return id;
        String n = attrs(id).optString("friendly_name", "");
        return n.isEmpty() ? id.substring(id.indexOf('.') + 1).replace('_', ' ') : n;
    }

    // ---------------- zdarzenia ----------------

    private void setStatus(final String s, final boolean ok) {
        status = s;
        main.post(() -> { for (Listener l : listeners) l.onStatus(s, ok); });
    }

    /** Najwyżej ~4 odświeżenia ekranu na sekundę, nawet przy lawinie zmian stanów. */
    private void fireStates() {
        if (statesPosted) return;
        statesPosted = true;
        main.postDelayed(() -> {
            statesPosted = false;
            for (Listener l : listeners) {
                try { l.onStates(); } catch (Exception ignored) { }
            }
        }, 250);
    }

    public void fireNotify(final String title, final String msg, final int sec) {
        main.post(() -> { for (Listener l : listeners) l.onNotify(title, msg, Math.max(3, sec)); });
    }
}

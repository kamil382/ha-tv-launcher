package pl.kamil.halauncher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkRequest;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Telewizor jako urządzenie w Home Assistant.
 * MQTT Discovery: aplikacja na ekranie, ekran wł./wył., głośność, wyciszenie, uruchamianie aplikacji,
 * przyciski Ekran główny / Wstecz / Uśpij. Bez MQTT: stany przez REST + polecenia zdarzeniem tv_launcher_command.
 */
public final class TvEntity {
    private TvEntity() { }

    public static volatile String status = "wyłączone";
    private static Context ctx;
    private static final Handler H = new Handler(Looper.getMainLooper());
    /** Odczyt stanu co 3 s w tle – zapytania do systemu nie przycinają pilota. */
    private static final Handler W;
    static {
        android.os.HandlerThread t = new android.os.HandlerThread("tv-poll", android.os.Process.THREAD_PRIORITY_BACKGROUND);
        t.start();
        W = new Handler(t.getLooper());
    }
    private static final String HOME = "Ekran główny", SAVER = "Wygaszacz ekranu";
    private static final ExecutorService NET = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "tv-entity");
        t.setDaemon(true);
        return t;
    });
    private static volatile MqttLite mqtt;
    private static volatile boolean running;
    private static volatile Thread mqttThread;

    // ostatnio wysłane stany
    private static String curPkg = "", curLabel = "";
    private static boolean screenOn = true, saver;
    /** awake = false: wygaszacz albo uśpienie (podczas wygaszacza isInteractive() nadal zwraca true); dream: okno wygaszacza (Android 12+). */
    private static boolean awake = true, dream;
    private static int volume = -1;
    private static boolean muted;
    private static long lastQuery, lastFull, lastUsage;
    private static String usagePkg = "";
    private static volatile Map<String, String> labelToPkg = new LinkedHashMap<>();
    /** Aplikacje, dla których w tym połączeniu MQTT wysłano już konfigurację encji czasu. */
    private static final java.util.Set<String> usageDiscovered = java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    private static String base() { return "halauncher/" + App.I.cfg.deviceSlug(); }
    private static String node() { return "ha_launcher_" + App.I.cfg.deviceSlug(); }

    // ================= start / stop =================

    public static void start(Context c) {
        ctx = c.getApplicationContext();
        if (running) return;
        running = true;
        W.post(poll);
        restartMqtt();
        applyWakeable();
        if (SystemClock.elapsedRealtime() < 120_000) poweredOn(); // telewizor startuje od zera
        IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_DREAMING_STARTED);
        f.addAction(Intent.ACTION_DREAMING_STOPPED);
        ctx.registerReceiver(POWER, f, null, W);
        try { net().registerNetworkCallback(new NetworkRequest.Builder().build(), NETWORK); } catch (Exception ignored) { }
    }

    public static void stop() {
        if (!running) return;
        running = false;
        W.removeCallbacks(poll);
        W.removeCallbacks(KICK);
        try { ctx.unregisterReceiver(POWER); } catch (Exception ignored) { }
        try { net().unregisterNetworkCallback(NETWORK); } catch (Exception ignored) { }
        UsageTracker.flush(ctx);
        stopMqtt();
        hold(false);
    }

    // ================= wejście po włączeniu =================

    private static volatile long onAt = -60_000;
    private static int switches;

    private static void poweredOn() {
        onAt = SystemClock.elapsedRealtime();
        switches = 0;
        if (App.I.cfg.wakeInput().isEmpty()) return;
        for (long t : new long[]{1000, 2500, 4000, 6000, 9000}) W.postDelayed(INPUT, t);
    }

    /** Telewizor włączono przed chwilą (z uśpienia albo od zera) – może jeszcze przechodzić na ostatnie wejście. */
    static boolean justPoweredOn() {
        long now = SystemClock.elapsedRealtime();
        return now - onAt < 10_000 || now < 90_000;
    }

    /** Tylko gdy na ekranie jest launcher: aplikacja włączona np. przyciskiem Netflix na pilocie zostaje. */
    private static final Runnable INPUT = new Runnable() {
        @Override public void run() { if (App.uiVisible) openWakeInput(ctx); }
    };

    /** Zaraz po włączeniu przechodzi na wybrane wejście (najwyżej 2 razy, żeby Home na pilocie dalej działał). */
    static boolean openWakeInput(Context c) {
        String id = App.I.cfg.wakeInput();
        if (id.isEmpty() || switches >= 2 || !justPoweredOn()) return false;
        switches++;
        return TvInputs.open(c, id);
    }

    // ================= wybudzanie =================

    private static PowerManager.WakeLock cpu;
    private static android.net.wifi.WifiManager.WifiLock wifi;

    /** Opcja „Wybudzanie przez MQTT”: bez niej uśpione urządzenie odcina sieć i polecenie nie ma jak dojść. */
    public static void applyWakeable() { if (running) hold(App.I.cfg.wakeable()); }

    @SuppressWarnings("deprecation")
    private static synchronized void hold(boolean on) {
        try {
            if (on && cpu == null) {
                cpu = ((PowerManager) ctx.getSystemService(Context.POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "halauncher:mqtt");
                cpu.setReferenceCounted(false);
                wifi = ((android.net.wifi.WifiManager) ctx.getSystemService(Context.WIFI_SERVICE))
                        .createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "halauncher:mqtt");
                wifi.setReferenceCounted(false);
                cpu.acquire();
                wifi.acquire();
            } else if (!on && cpu != null) {
                cpu.release();
                if (wifi != null) wifi.release();
                cpu = null;
                wifi = null;
            }
        } catch (Exception ignored) { }
    }

    /** Włącza ekran (z uśpienia i z wygaszacza). */
    @SuppressWarnings("deprecation")
    private static void wakeScreen() {
        final PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
        pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP | PowerManager.ON_AFTER_RELEASE,
                "halauncher:wybudz").acquire(3000);
        W.postDelayed(() -> {
            if (!pm.isInteractive() || !awake || dream) try {
                ctx.startActivity(new Intent(ctx, WakeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
            } catch (Exception ignored) { }
        }, 700);
    }

    private static ConnectivityManager net() { return (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE); }

    /** Ekran i wygaszacz: stan od razu trafia do HA, a po obudzeniu nie czekamy z połączeniem na kolejną próbę. */
    private static final BroadcastReceiver POWER = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String a = String.valueOf(i.getAction());
            boolean up = a.equals(Intent.ACTION_SCREEN_ON) || a.equals(Intent.ACTION_DREAMING_STOPPED);
            if (up) { awake = true; dream = false; kick(500); }
            if (a.equals(Intent.ACTION_SCREEN_ON)) poweredOn();
            else if (a.equals(Intent.ACTION_DREAMING_STARTED)) awake = false;
            W.removeCallbacks(poll);
            W.post(poll);
        }
    };

    private static final ConnectivityManager.NetworkCallback NETWORK = new ConnectivityManager.NetworkCallback() {
        @Override public void onAvailable(Network n) { kick(1000); }
    };

    // ================= powrót połączenia =================

    private static final Object NAP = new Object();
    private static boolean hurry;

    /** Przerwa przed kolejną próbą połączenia; true = przerwana, bo wróciła sieć albo telewizor się obudził. */
    private static boolean nap(long ms) throws InterruptedException {
        synchronized (NAP) {
            if (!hurry) NAP.wait(ms);
            boolean h = hurry;
            hurry = false;
            return h;
        }
    }

    private static void hurry() { synchronized (NAP) { hurry = true; NAP.notifyAll(); } }

    private static void kick(long delay) {
        W.removeCallbacks(KICK);
        W.postDelayed(KICK, delay);
    }

    /** Połącz od razu; gdy połączenie niby jest, sprawdź, czy broker odpowiada (po uśpieniu bywa martwe). */
    private static final Runnable KICK = new Runnable() {
        @Override public void run() {
            App.I.ha.wake();
            final MqttLite m = mqtt;
            if (m == null) { hurry(); return; }
            final long asked = System.nanoTime();
            NET.execute(() -> { try { m.ping(); } catch (Exception e) { m.abort(); } });
            W.postDelayed(() -> { if (mqtt == m && !m.heardSince(asked)) { hurry(); m.abort(); } }, 8000);
        }
    };

    private static String openBase = "";

    private static void closeMqtt() {
        final MqttLite m = mqtt;
        final String topic = openBase + "/status";
        mqtt = null;
        if (m != null) NET.execute(() -> m.close(topic));
    }

    private static void stopMqtt() {
        Thread t = mqttThread;
        mqttThread = null;
        if (t != null) t.interrupt();
        closeMqtt();
    }

    /** Po zmianie ustawień MQTT / nazwy urządzenia. */
    public static void restartMqtt() {
        stopMqtt();
        lastFull = 0;
        mqttDownAt = SystemClock.elapsedRealtime();
        if (!App.I.cfg.mqttConfigured()) { status = "MQTT nie ustawiony – stany przez REST"; return; }
        Thread t = new Thread(TvEntity::mqttLoop, "mqtt");
        t.setDaemon(true);
        mqttThread = t;
        t.start();
    }

    /** Od kiedy nie ma MQTT i czy w HA mogą być stany zastępcze z REST (także po poprzednim uruchomieniu). */
    private static volatile long mqttDownAt;
    private static volatile boolean restStates = true;

    private static void mqttLoop() {
        long backoff = 3000;
        Thread me = Thread.currentThread();
        while (running && mqttThread == me) {
            Config c = App.I.cfg;
            MqttLite m = new MqttLite();
            try {
                status = "łączenie z " + c.mqttHost() + "…";
                // stały identyfikator: broker najpierw zamyka zerwane wcześniej połączenie (i ogłasza „offline”), a dopiero
                // potem przyjmuje nasze „online”; przy losowym „offline” przychodziło po „online” i encje zostawały niedostępne
                m.connect(c.mqttHost(), c.mqttPort(), node() + "_" + c.installId(),
                        c.mqttUser(), c.mqttPass(), base() + "/status", "offline");
                if (mqttThread != me) { m.abort(); return; }
                mqtt = m;
                openBase = base();
                backoff = 3000;
                status = "połączono z " + c.mqttHost();
                m.publish(base() + "/status", "online", true);
                m.subscribe(base() + "/+/set");
                m.subscribe(base() + "/cmd");
                m.subscribe(base() + "/status");
                lastFull = 0;
                usageDiscovered.clear();
                removeOldDevice(m);
                W.post(() -> { buildAppList(); publishDiscovery(); });
                // ping co 30 s w osobnym wątku
                final MqttLite pm = m;
                Thread pinger = new Thread(() -> {
                    try { while (mqtt == pm) { Thread.sleep(30_000); pm.ping(); } } catch (Exception e) { pm.abort(); }
                }, "mqtt-ping");
                pinger.setDaemon(true);
                pinger.start();
                m.loop((topic, payload) -> H.post(() -> onMqtt(topic, payload)));
            } catch (Exception e) {
                if (mqttThread == me) status = "MQTT: " + (e.getMessage() != null ? e.getMessage() : e.toString());
            }
            if (mqtt == m) { mqtt = null; mqttDownAt = SystemClock.elapsedRealtime(); }
            m.abort();
            try { backoff = nap(backoff) ? 3000 : Math.min(backoff * 2, 60_000); } catch (InterruptedException ie) { return; }
        }
    }

    private static void pub(final String topic, final String payload, final boolean retain) {
        final MqttLite m = mqtt;
        if (m == null) return;
        NET.execute(() -> {
            try { m.publish(topic, payload, retain); } catch (Exception e) { m.abort(); }
        });
    }

    // ================= discovery =================

    /** Po zmianie nazwy urządzenia usuwa z HA encje założone pod starą nazwą (inaczej zostałby martwy „duch” telewizora). */
    private static void removeOldDevice(MqttLite m) throws java.io.IOException {
        Config c = App.I.cfg;
        String now = c.deviceSlug(), old = c.mqttSlug();
        if (!old.isEmpty() && !old.equals(now)) {
            String node = "/ha_launcher_" + old + "/";
            List<String> ids = new ArrayList<>();
            for (String x : new String[]{"sensor/aplikacja", "binary_sensor/ekran", "select/uruchom", "number/glosnosc", "switch/wycisz",
                    "button/home", "button/wstecz", "button/usypij", "button/wybudz", "button/kamery", "button/wybrane", "sensor/czas", "sensor/adres"}) ids.add(x);
            JSONObject known = c.usageKnown();
            java.util.Iterator<String> it = known.keys();
            while (it.hasNext()) {
                String pkg = it.next(), slug = UsageTracker.slug(pkg, known.optString(pkg, pkg));
                ids.add("sensor/czas_" + slug);
                m.publish("halauncher/" + old + "/usage/" + slug, "", true);
                m.publish("halauncher/" + old + "/usage/" + slug + "/attr", "", true);
            }
            for (String x : ids) m.publish("homeassistant/" + x.replaceFirst("/", node) + "/config", "", true);
            for (String x : new String[]{"app", "app_attr", "app_select", "screen", "volume", "mute", "usage", "address", "address_attr", "status"})
                m.publish("halauncher/" + old + "/" + x, "", true);
        }
        if (!now.equals(old)) c.setMqttSlug(now);
    }

    /** Usuwa z HA stany z REST, które już się nie zmieniają: spod starej nazwy telewizora i zastępcze, gdy działa MQTT. */
    private static void cleanRest() {
        if (!App.I.ha.connected) return;
        Config c = App.I.cfg;
        String now = c.deviceSlug(), old = c.restSlug();
        if (!old.equals(now)) {
            c.setRestSlug(now);
            deleteRest(old);
            App.I.ha.deleteState("sensor.ha_launcher_" + old + "_czas_korzystania");
            for (String s : UsageTracker.knownSlugs()) App.I.ha.deleteState("sensor.ha_launcher_" + old + "_" + s);
        }
        if (restStates && mqtt != null) { restStates = false; deleteRest(now); }
    }

    private static void deleteRest(String dev) {
        App.I.ha.deleteState("sensor.ha_launcher_" + dev + "_aplikacja");
        App.I.ha.deleteState("binary_sensor.ha_launcher_" + dev + "_ekran");
        App.I.ha.deleteState("sensor.ha_launcher_" + dev + "_adres");
    }

    private static void buildAppList() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put(HOME, ctx.getPackageName());
        for (AppList.Item it : AppList.load(ctx, false)) {
            String l = it.label;
            if (m.containsKey(l)) l = l + " (" + it.pkg + ")";
            m.put(l, it.pkg);
        }
        labelToPkg = m;
    }

    private static JSONObject device() throws Exception {
        Config c = App.I.cfg;
        return new JSONObject()
                .putOpt("configuration_url", Ui.configUrl()) // link „Odwiedź” na stronie urządzenia
                .put("identifiers", new JSONArray().put(node()))
                .put("name", c.tvTitle())
                .put("manufacturer", "iHomeTech")
                .put("model", "HA TV Launcher (" + Build.MODEL + ")")
                .put("sw_version", Updater.currentName(ctx));
    }

    private static JSONObject ent(String name, String id, String icon) throws Exception {
        JSONObject o = new JSONObject()
                .put("name", name)
                .put("unique_id", node() + "_" + id)
                .put("availability_topic", base() + "/status")
                .put("device", device());
        if (icon != null) o.put("icon", icon);
        return o;
    }

    private static void disc(String component, String id, JSONObject cfg) {
        pub("homeassistant/" + component + "/" + node() + "/" + id + "/config", cfg.toString(), true);
    }

    private static void publishDiscovery() {
        try {
            String b = base();
            disc("sensor", "aplikacja", ent("Aplikacja", "aplikacja", "mdi:application")
                    .put("state_topic", b + "/app").put("json_attributes_topic", b + "/app_attr"));
            disc("binary_sensor", "ekran", ent("Ekran", "ekran", null)
                    .put("device_class", "power").put("state_topic", b + "/screen")
                    .put("payload_on", "ON").put("payload_off", "OFF"));
            JSONArray opts = new JSONArray();
            for (String l : labelToPkg.keySet()) opts.put(l);
            disc("select", "uruchom", ent("Uruchom aplikację", "uruchom", "mdi:apps")
                    .put("command_topic", b + "/app/set").put("state_topic", b + "/app_select").put("options", opts));
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            disc("number", "glosnosc", ent("Głośność", "glosnosc", "mdi:volume-high")
                    .put("command_topic", b + "/volume/set").put("state_topic", b + "/volume")
                    .put("min", 0).put("max", am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)).put("step", 1).put("mode", "slider"));
            disc("switch", "wycisz", ent("Wyciszenie", "wycisz", "mdi:volume-off")
                    .put("command_topic", b + "/mute/set").put("state_topic", b + "/mute")
                    .put("payload_on", "ON").put("payload_off", "OFF"));
            disc("button", "home", ent("Ekran główny", "home", "mdi:home")
                    .put("command_topic", b + "/cmd").put("payload_press", "home"));
            disc("button", "wstecz", ent("Wstecz", "wstecz", "mdi:arrow-left")
                    .put("command_topic", b + "/cmd").put("payload_press", "back"));
            disc("button", "usypij", ent("Uśpij", "usypij", "mdi:power-sleep")
                    .put("command_topic", b + "/cmd").put("payload_press", "sleep"));
            disc("button", "wybudz", ent("Wybudź", "wybudz", "mdi:power")
                    .put("command_topic", b + "/cmd").put("payload_press", "wake"));
            if (App.I.cfg.cameras().size() > 0) {
                disc("button", "kamery", ent("Wszystkie kamery", "kamery", "mdi:cctv")
                        .put("command_topic", b + "/cmd").put("payload_press", "all_cameras"));
                disc("button", "wybrane", ent("Wybrane kamery", "wybrane", "mdi:play-circle")
                        .put("command_topic", b + "/cmd").put("payload_press", "picked_cameras"));
            }
            disc("sensor", "czas", ent("Czas korzystania dziś", "czas", "mdi:television-play")
                    .put("state_topic", b + "/usage").put("unit_of_measurement", "min")
                    .put("device_class", "duration").put("state_class", "total_increasing"));
            disc("sensor", "adres", ent("Adres konfiguracji", "adres", "mdi:web").put("entity_category", "diagnostic")
                    .put("state_topic", b + "/address").put("json_attributes_topic", b + "/address_attr"));
        } catch (Exception ignored) { }
        publishAll();
    }

    // ================= odczyt stanu (co 3 s) =================

    private static final Runnable poll = new Runnable() {
        @Override public void run() {
            if (!running) return;
            try { check(); } catch (Exception ignored) { }
            W.postDelayed(this, 3000);
        }
    };

    private static void check() {
        boolean changed = false;
        // ekran
        PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
        boolean on = pm.isInteractive();
        if (on != screenOn) { screenOn = on; changed = true; }
        // aplikacja na wierzchu, wygaszacz i licznik czasu
        if (UsageTracker.hasPermission(ctx)) {
            String pkg = readEvents();
            if (pkg != null && !pkg.equals(curPkg)) {
                curPkg = pkg;
                curLabel = labelOf(pkg);
                changed = true;
            }
            UsageTracker.tick(ctx, on && awake && !dream && !curPkg.isEmpty() ? curPkg : null);
        }
        if (saver != (on && (!awake || dream))) { saver = !saver; changed = true; }
        // głośność
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        int vol = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        boolean mute = Build.VERSION.SDK_INT >= 23 && am.isStreamMute(AudioManager.STREAM_MUSIC);
        if (vol != volume || mute != muted) { volume = vol; muted = mute; changed = true; }

        if (changed || SystemClock.elapsedRealtime() - lastFull > 60_000) publishAll();
    }

    /** Nowe zdarzenia Androida: zwraca aplikację, która weszła na wierzch (albo null), i zapamiętuje, czy działa wygaszacz. */
    private static String readEvents() {
        long now = System.currentTimeMillis();
        // na początku 6 h wstecz; potem od ostatniego odczytu, także gdy zegar w międzyczasie się przestawił
        long from = Math.max(now - 6 * 3600_000L, Math.min(lastQuery, now) - 2000);
        lastQuery = now;
        String found = null;
        for (UsageMath.Ev e : UsageTracker.events(ctx, from, now)) {
            if (e.type == UsageMath.FOREGROUND) {
                dream = UsageMath.DREAM.equals(e.cls);
                if (!dream) found = e.pkg;
            } else if (e.type == UsageMath.SCREEN_OFF) awake = false; // także początek wygaszacza
            else if (e.type == UsageMath.SCREEN_ON || e.type == UsageMath.STARTUP) awake = true;
        }
        return found;
    }

    private static String labelOf(String pkg) {
        if (pkg.equals(ctx.getPackageName())) return HOME;
        try {
            android.content.pm.PackageManager pm = ctx.getPackageManager();
            return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
        } catch (Exception e) {
            return App.I.cfg.usageKnown().optString(pkg, pkg);
        }
    }

    private static void publishAll() {
        lastFull = SystemClock.elapsedRealtime();
        cleanRest();
        final boolean scr = screenOn;
        final String label = !scr ? "wyłączony" : saver ? SAVER : curLabel.isEmpty() ? "nieznana" : curLabel;
        final String url = Ui.configUrl();
        if (mqtt != null) {
            String b = base();
            if (url != null) {
                pub(b + "/address", url, true);
                try {
                    pub(b + "/address_attr", new JSONObject().put("ip", Ui.localIp()).put("port", ConfigServer.PORT).toString(), true);
                } catch (Exception ignored) { }
            }
            pub(b + "/app", label, true);
            try {
                pub(b + "/app_attr", new JSONObject().put("pakiet", curPkg).put("urzadzenie", App.I.cfg.deviceName()).toString(), true);
            } catch (Exception ignored) { }
            // lista wyboru pokazuje to, co jest na ekranie – inaczej nie dałoby się ponownie wybrać ostatniej aplikacji
            pub(b + "/app_select", !saver && labelToPkg.containsKey(curLabel) ? curLabel : "None", true);
            pub(b + "/screen", scr ? "ON" : "OFF", true);
            if (volume >= 0) pub(b + "/volume", String.valueOf(volume), true);
            pub(b + "/mute", muted ? "ON" : "OFF", true);
            long now = SystemClock.elapsedRealtime();
            if (now - lastUsage > 55_000 || !usagePkg.equals(curPkg) || usageDiscovered.isEmpty()) { // nie przy każdym kroku głośności
                lastUsage = now;
                usagePkg = curPkg;
                NET.execute(TvEntity::publishUsage);
            }
        } else if (App.I.cfg.configured()
                && (!App.I.cfg.mqttConfigured() || SystemClock.elapsedRealtime() - mqttDownAt > 120_000)) {
            // bez MQTT (albo gdy broker nie działa dłużej): same stany przez REST
            restStates = true;
            try {
                String dev = App.I.cfg.deviceSlug();
                App.I.ha.postState("sensor.ha_launcher_" + dev + "_aplikacja", new JSONObject()
                        .put("state", label)
                        .put("attributes", new JSONObject().put("pakiet", curPkg).put("icon", "mdi:application")
                                .put("friendly_name", App.I.cfg.tvTitle() + " – aplikacja")));
                App.I.ha.postState("binary_sensor.ha_launcher_" + dev + "_ekran", new JSONObject()
                        .put("state", scr ? "on" : "off")
                        .put("attributes", new JSONObject().put("device_class", "power")
                                .put("friendly_name", App.I.cfg.tvTitle() + " – ekran")));
                if (url != null) App.I.ha.postState("sensor.ha_launcher_" + dev + "_adres", new JSONObject()
                        .put("state", url)
                        .put("attributes", new JSONObject().put("ip", Ui.localIp()).put("port", ConfigServer.PORT).put("icon", "mdi:web")
                                .put("friendly_name", App.I.cfg.tvTitle() + " – adres konfiguracji")));
            } catch (Exception ignored) { }
        }
    }

    /**
     * Czas korzystania: suma (min) + osobna encja dla każdej aplikacji (godziny).
     * Aplikacje używane wcześniej, a dziś nie, dostają 0 – reset o północy.
     */
    private static void publishUsage() {
        MqttLite m = mqtt;
        if (m == null) return;
        List<UsageTracker.Entry> today = UsageTracker.today(ctx);
        try {
            m.publish(base() + "/usage", String.valueOf(UsageTracker.totalMs(today) / 60000), true);
            Map<String, UsageTracker.Entry> all = UsageTracker.sensors(ctx, today);
            for (Map.Entry<String, UsageTracker.Entry> x : all.entrySet()) {
                String slug = x.getKey(), topic = base() + "/usage/" + slug;
                UsageTracker.Entry e = x.getValue();
                usageDiscovered.remove("-" + slug);
                if (usageDiscovered.add(slug)) {
                    JSONObject cfg = ent("Czas – " + e.label, "czas_" + slug, "mdi:timer-outline")
                            .put("state_topic", topic)
                            .put("json_attributes_topic", topic + "/attr")
                            .put("unit_of_measurement", "h")
                            .put("device_class", "duration")
                            .put("state_class", "total_increasing")
                            .put("suggested_display_precision", 2);
                    m.publish("homeassistant/sensor/" + node() + "/czas_" + slug + "/config", cfg.toString(), true);
                }
                m.publish(topic, String.format(java.util.Locale.US, "%.3f", e.ms / 3600000.0), true);
                m.publish(topic + "/attr", new JSONObject()
                        .put("minuty", e.ms / 60000)
                        .put("czytelnie", UsageTracker.fmt(e.ms))
                        .put("aplikacja", e.label)
                        .put("pakiet", e.pkg).toString(), true);
            }
            for (String slug : UsageTracker.leftovers(all)) if (usageDiscovered.add("-" + slug)) {
                usageDiscovered.remove(slug);
                m.publish("homeassistant/sensor/" + node() + "/czas_" + slug + "/config", "", true);
                m.publish(base() + "/usage/" + slug, "", true);
                m.publish(base() + "/usage/" + slug + "/attr", "", true);
            }
        } catch (Exception e) {
            m.abort();
        }
    }

    // ================= polecenia =================

    private static void onMqtt(String topic, String payload) {
        String b = base();
        if (topic.equals(b + "/app/set")) command("open_app", payload);
        else if (topic.equals(b + "/volume/set")) command("volume", payload);
        else if (topic.equals(b + "/mute/set")) command("mute", payload);
        else if (topic.equals(b + "/cmd")) command(payload.trim(), null);
        else if (topic.equals(b + "/status") && payload.equals("offline")) pub(topic, "online", true); // spóźnione „offline” starego połączenia
    }

    /** Wspólne dla MQTT i zdarzenia HA tv_launcher_command. */
    public static void command(String cmd, String value) {
        if (ctx == null || cmd == null) return;
        try {
            switch (cmd) {
                case "open_app": openApp(value); break;
                case "home":
                    ctx.startActivity(new Intent(ctx, MainActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
                    break;
                case "all_cameras":
                    ctx.startActivity(new Intent(ctx, MultiCamActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    break;
                case "picked_cameras": // bez zaznaczonych kamer – od razu ekran wyboru
                    ctx.startActivity(new Intent(ctx, App.I.cfg.pickedCameras().isEmpty() ? PickCamsActivity.class : MultiCamActivity.class)
                            .putExtra("picked", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    break;
                case "back": global(1); break;              // GLOBAL_ACTION_BACK
                case "wake": wakeScreen(); break;
                case "sleep": global(8); break;             // GLOBAL_ACTION_LOCK_SCREEN
                case "volume": {
                    AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                    int v = (int) Math.round(Double.parseDouble(value));
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, v, AudioManager.FLAG_SHOW_UI);
                    break;
                }
                case "volume_up": case "volume_down": {
                    AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                            cmd.equals("volume_up") ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI);
                    break;
                }
                case "mute": {
                    AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                    boolean on = value == null || value.equalsIgnoreCase("ON") || value.equals("true") || value.equals("1");
                    if (Build.VERSION.SDK_INT >= 23)
                        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, on ? AudioManager.ADJUST_MUTE : AudioManager.ADJUST_UNMUTE, 0);
                    break;
                }
            }
        } catch (Exception e) {
            Toast.makeText(ctx, "Polecenie z HA nie powiodło się: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
        W.postDelayed(() -> { try { check(); publishAll(); } catch (Exception ignored) { } }, 1500);
    }

    private static void openApp(String nameOrPkg) {
        if (nameOrPkg == null) return;
        if (labelToPkg.isEmpty()) buildAppList();
        String pkg = labelToPkg.get(nameOrPkg);
        if (pkg == null) for (Map.Entry<String, String> e : labelToPkg.entrySet())
            if (e.getKey().equalsIgnoreCase(nameOrPkg) || e.getValue().equals(nameOrPkg)) pkg = e.getValue();
        if (pkg == null) pkg = nameOrPkg;
        if (pkg.equals(ctx.getPackageName())) { command("home", null); return; }
        Intent i = ctx.getPackageManager().getLeanbackLaunchIntentForPackage(pkg);
        if (i == null) i = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
        if (i == null) { Toast.makeText(ctx, "Nie znaleziono aplikacji: " + nameOrPkg, Toast.LENGTH_SHORT).show(); return; }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        ctx.startActivity(i);
    }

    private static void global(int action) {
        HomeWatcher hw = HomeWatcher.instance;
        if (hw == null) {
            Toast.makeText(ctx, "To polecenie wymaga usługi „HA Launcher – przycisk Home” w Ułatwieniach dostępu",
                    Toast.LENGTH_LONG).show();
            return;
        }
        hw.performGlobalAction(action);
    }

    public static List<String> entityHints() {
        List<String> l = new ArrayList<>();
        String n = node();
        l.add("sensor." + n + "_aplikacja");
        l.add("binary_sensor." + n + "_ekran");
        l.add("select." + n + "_uruchom");
        l.add("number." + n + "_glosnosc");
        l.add("switch." + n + "_wycisz");
        l.add("button." + n + "_home / _wstecz / _usypij");
        return l;
    }
}

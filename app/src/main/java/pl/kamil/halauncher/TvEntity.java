package pl.kamil.halauncher;

import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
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
    private static final String HOME = "Ekran główny";
    private static final ExecutorService NET = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "tv-entity");
        t.setDaemon(true);
        return t;
    });
    private static volatile MqttLite mqtt;
    private static volatile boolean running;
    private static Thread mqttThread;

    // ostatnio wysłane stany
    private static String curPkg = "", curLabel = "";
    private static boolean screenOn = true;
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
    }

    public static void stop() {
        running = false;
        W.removeCallbacks(poll);
        closeMqtt();
    }

    private static String openBase = "";

    private static void closeMqtt() {
        final MqttLite m = mqtt;
        final String topic = openBase + "/status";
        mqtt = null;
        if (m != null) NET.execute(() -> m.close(topic));
    }

    /** Po zmianie ustawień MQTT / nazwy urządzenia. */
    public static void restartMqtt() {
        closeMqtt();
        if (mqttThread != null) mqttThread.interrupt();
        lastFull = 0;
        if (!App.I.cfg.mqttConfigured()) { status = "MQTT nie ustawiony – stany przez REST"; return; }
        mqttThread = new Thread(TvEntity::mqttLoop, "mqtt");
        mqttThread.setDaemon(true);
        mqttThread.start();
    }

    private static void mqttLoop() {
        long backoff = 3000;
        Thread me = Thread.currentThread();
        while (running && mqttThread == me) {
            Config c = App.I.cfg;
            MqttLite m = new MqttLite();
            try {
                status = "łączenie z " + c.mqttHost() + "…";
                m.connect(c.mqttHost(), c.mqttPort(), node() + "_" + Integer.toHexString((int) (Math.random() * 0xFFFF)),
                        c.mqttUser(), c.mqttPass(), base() + "/status", "offline");
                mqtt = m;
                openBase = base();
                backoff = 3000;
                status = "połączono z " + c.mqttHost();
                m.publish(base() + "/status", "online", true);
                m.subscribe(base() + "/+/set");
                m.subscribe(base() + "/cmd");
                lastFull = 0;
                usageDiscovered.clear();
                removeOldDevice(m);
                W.post(() -> { buildAppList(); publishDiscovery(); });
                // ping co 30 s w osobnym wątku
                final MqttLite pm = m;
                Thread pinger = new Thread(() -> {
                    try { while (mqtt == pm) { Thread.sleep(30_000); pm.ping(); } } catch (Exception ignored) { }
                }, "mqtt-ping");
                pinger.setDaemon(true);
                pinger.start();
                m.loop((topic, payload) -> H.post(() -> onMqtt(topic, payload)));
            } catch (Exception e) {
                status = "MQTT: " + (e.getMessage() != null ? e.getMessage() : e.toString());
            }
            if (mqtt == m) mqtt = null;
            m.abort();
            try { Thread.sleep(backoff); } catch (InterruptedException ie) { return; }
            backoff = Math.min(backoff * 2, 60_000);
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
                    "button/home", "button/wstecz", "button/usypij", "button/kamery", "sensor/czas"}) ids.add(x);
            JSONObject known = c.usageKnown();
            java.util.Iterator<String> it = known.keys();
            while (it.hasNext()) {
                String pkg = it.next(), slug = usageSlug(pkg, known.optString(pkg, pkg));
                ids.add("sensor/czas_" + slug);
                m.publish("halauncher/" + old + "/usage/" + slug, "", true);
                m.publish("halauncher/" + old + "/usage/" + slug + "/attr", "", true);
            }
            for (String x : ids) m.publish("homeassistant/" + x.replaceFirst("/", node) + "/config", "", true);
            for (String x : new String[]{"app", "app_attr", "app_select", "screen", "volume", "mute", "usage", "status"})
                m.publish("halauncher/" + old + "/" + x, "", true);
        }
        if (!now.equals(old)) c.setMqttSlug(now);
    }

    private static String usageSlug(String pkg, String label) {
        String slug = Config.slug(label);
        return slug.isEmpty() ? Config.slug(pkg) : slug;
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
            if (App.I.cfg.cameras().size() > 0)
                disc("button", "kamery", ent("Wszystkie kamery", "kamery", "mdi:cctv")
                        .put("command_topic", b + "/cmd").put("payload_press", "all_cameras"));
            disc("sensor", "czas", ent("Czas korzystania dziś", "czas", "mdi:television-play")
                    .put("state_topic", b + "/usage").put("unit_of_measurement", "min")
                    .put("device_class", "duration").put("state_class", "total_increasing"));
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
        // aplikacja na wierzchu
        String pkg = foregroundPackage();
        if (pkg != null && !pkg.equals(curPkg)) {
            curPkg = pkg;
            curLabel = labelOf(pkg);
            changed = true;
        }
        // głośność
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        int vol = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        boolean mute = Build.VERSION.SDK_INT >= 23 && am.isStreamMute(AudioManager.STREAM_MUSIC);
        if (vol != volume || mute != muted) { volume = vol; muted = mute; changed = true; }

        long now = System.currentTimeMillis();
        if (changed || now - lastFull > 60_000) publishAll();
    }

    private static String foregroundPackage() {
        if (!UsageTracker.hasPermission(ctx)) return null;
        long now = System.currentTimeMillis();
        long from = lastQuery == 0 ? now - 6 * 3600_000L : lastQuery - 2000;
        lastQuery = now;
        String found = null;
        try {
            UsageStatsManager usm = (UsageStatsManager) ctx.getSystemService(Context.USAGE_STATS_SERVICE);
            UsageEvents ev = usm.queryEvents(from, now);
            UsageEvents.Event e = new UsageEvents.Event();
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e);
                if (e.getEventType() == UsageEvents.Event.MOVE_TO_FOREGROUND) found = e.getPackageName();
            }
        } catch (Exception ignored) { }
        return found;
    }

    private static String labelOf(String pkg) {
        if (pkg.equals(ctx.getPackageName())) return HOME;
        try {
            android.content.pm.PackageManager pm = ctx.getPackageManager();
            return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
        } catch (Exception e) {
            return pkg;
        }
    }

    private static void publishAll() {
        lastFull = System.currentTimeMillis();
        final String label = curLabel.isEmpty() ? "nieznana" : curLabel;
        final boolean scr = screenOn;
        if (mqtt != null) {
            String b = base();
            pub(b + "/app", scr ? label : "wyłączony", true);
            try {
                pub(b + "/app_attr", new JSONObject().put("pakiet", curPkg).put("urzadzenie", App.I.cfg.deviceName()).toString(), true);
            } catch (Exception ignored) { }
            // lista wyboru pokazuje to, co jest na ekranie – inaczej nie dałoby się ponownie wybrać ostatniej aplikacji
            pub(b + "/app_select", labelToPkg.containsKey(curLabel) ? curLabel : "None", true);
            pub(b + "/screen", scr ? "ON" : "OFF", true);
            if (volume >= 0) pub(b + "/volume", String.valueOf(volume), true);
            pub(b + "/mute", muted ? "ON" : "OFF", true);
            long now = System.currentTimeMillis();
            if (now - lastUsage > 55_000 || !usagePkg.equals(curPkg) || usageDiscovered.isEmpty()) { // nie przy każdym kroku głośności
                lastUsage = now;
                usagePkg = curPkg;
                NET.execute(TvEntity::publishUsage);
            }
        } else if (App.I.cfg.configured()) {
            // bez MQTT: same stany przez REST
            try {
                String dev = App.I.cfg.deviceSlug();
                App.I.ha.postState("sensor.ha_launcher_" + dev + "_aplikacja", new JSONObject()
                        .put("state", scr ? label : "wyłączony")
                        .put("attributes", new JSONObject().put("pakiet", curPkg).put("icon", "mdi:application")
                                .put("friendly_name", App.I.cfg.tvTitle() + " – aplikacja")));
                App.I.ha.postState("binary_sensor.ha_launcher_" + dev + "_ekran", new JSONObject()
                        .put("state", scr ? "on" : "off")
                        .put("attributes", new JSONObject().put("device_class", "power")
                                .put("friendly_name", App.I.cfg.tvTitle() + " – ekran")));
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
        Config c = App.I.cfg;
        List<UsageTracker.Entry> today = UsageTracker.today(ctx);
        try {
            m.publish(base() + "/usage", String.valueOf(UsageTracker.totalMs(today) / 60000), true);
            JSONObject known = c.usageKnown();
            Map<String, Long> now = new java.util.HashMap<>();
            for (UsageTracker.Entry e : today) { now.put(e.pkg, e.ms); known.put(e.pkg, e.label); }
            c.setUsageKnown(known);
            java.util.Iterator<String> it = known.keys();
            while (it.hasNext()) {
                String pkg = it.next();
                String label = known.optString(pkg, pkg);
                String slug = usageSlug(pkg, label);
                String topic = base() + "/usage/" + slug;
                if (usageDiscovered.add(pkg)) {
                    JSONObject cfg = ent("Czas – " + label, "czas_" + slug, "mdi:timer-outline")
                            .put("state_topic", topic)
                            .put("json_attributes_topic", topic + "/attr")
                            .put("unit_of_measurement", "h")
                            .put("device_class", "duration")
                            .put("state_class", "total_increasing")
                            .put("suggested_display_precision", 2);
                    m.publish("homeassistant/sensor/" + node() + "/czas_" + slug + "/config", cfg.toString(), true);
                }
                Long ms = now.get(pkg);
                long v = ms == null ? 0 : ms;
                m.publish(topic, String.format(java.util.Locale.US, "%.3f", v / 3600000.0), true);
                m.publish(topic + "/attr", new JSONObject()
                        .put("minuty", v / 60000)
                        .put("czytelnie", UsageTracker.fmt(v))
                        .put("aplikacja", label)
                        .put("pakiet", pkg).toString(), true);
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
                case "back": global(1); break;              // GLOBAL_ACTION_BACK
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

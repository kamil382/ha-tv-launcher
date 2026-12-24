package pl.kamil.halauncher;

import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Process;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Dzienny czas korzystania z aplikacji (od północy), na podstawie statystyk użycia Androida. */
public final class UsageTracker {
    private UsageTracker() { }

    public static class Entry {
        public String pkg, label;
        public long ms;
    }

    public static boolean hasPermission(Context c) {
        try {
            AppOpsManager ops = (AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
            int mode = Build.VERSION.SDK_INT >= 29
                    ? ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.getPackageName())
                    : ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.getPackageName());
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Exception e) {
            return false;
        }
    }

    public static long midnight() {
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return cal.getTimeInMillis();
    }

    /** Lista aplikacji z czasem > 0, od najdłużej używanej. Bez launcherów i ustawień. Wątek tła. */
    public static List<Entry> today(Context c) {
        List<Entry> out = new ArrayList<>();
        if (!hasPermission(c)) return out;
        long now = System.currentTimeMillis(), from = midnight();
        Map<String, Long> total = new HashMap<>();
        Map<String, Long> started = new HashMap<>();
        try {
            UsageStatsManager usm = (UsageStatsManager) c.getSystemService(Context.USAGE_STATS_SERVICE);
            // od 6 h wcześniej – film włączony przed północą też liczy się od północy
            UsageEvents ev = usm.queryEvents(from - 6 * 3600_000L, now);
            UsageEvents.Event e = new UsageEvents.Event();
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e);
                int t = e.getEventType();
                String p = e.getPackageName();
                long at = Math.max(from, e.getTimeStamp()); // to, co przed północą, daje 0
                if (t == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                    // nowa aplikacja na wierzchu kończy poprzednią
                    for (Map.Entry<String, Long> s : started.entrySet())
                        add(total, s.getKey(), at - s.getValue());
                    started.clear();
                    started.put(p, at);
                } else if (t == UsageEvents.Event.MOVE_TO_BACKGROUND) {
                    Long s = started.remove(p);
                    if (s != null) add(total, p, at - s);
                } else if (Build.VERSION.SDK_INT >= 28 && (t == UsageEvents.Event.SCREEN_NON_INTERACTIVE
                        || t == 26 /* DEVICE_SHUTDOWN */)) {
                    for (Map.Entry<String, Long> s : started.entrySet())
                        add(total, s.getKey(), at - s.getValue());
                    started.clear();
                }
            }
            for (Map.Entry<String, Long> s : started.entrySet()) add(total, s.getKey(), now - s.getValue());
        } catch (Exception ignored) { }

        PackageManager pm = c.getPackageManager();
        java.util.Set<String> skip = new java.util.HashSet<>();
        skip.add(c.getPackageName());
        skip.add("android");
        skip.add("com.android.systemui");
        skip.add("com.android.tv.settings");
        try {
            android.content.Intent home = new android.content.Intent(android.content.Intent.ACTION_MAIN)
                    .addCategory(android.content.Intent.CATEGORY_HOME);
            for (android.content.pm.ResolveInfo ri : pm.queryIntentActivities(home, 0)) skip.add(ri.activityInfo.packageName);
        } catch (Exception ignored) { }

        for (Map.Entry<String, Long> t : total.entrySet()) {
            if (t.getValue() < 30_000 || skip.contains(t.getKey())) continue; // < 30 s pomijamy
            Entry en = new Entry();
            en.pkg = t.getKey();
            en.ms = t.getValue();
            try { en.label = String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(en.pkg, 0))); }
            catch (Exception ex) { en.label = en.pkg; }
            out.add(en);
        }
        Collections.sort(out, (a, b) -> Long.compare(b.ms, a.ms));
        return out;
    }

    private static void add(Map<String, Long> m, String k, long v) {
        if (v <= 0) return;
        Long o = m.get(k);
        m.put(k, (o == null ? 0 : o) + v);
    }

    public static String fmt(long ms) {
        long min = ms / 60000;
        if (min < 60) return min + " min";
        return (min / 60) + " h " + (min % 60) + " min";
    }

    public static long totalMs(List<Entry> l) {
        long s = 0;
        for (Entry e : l) s += e.ms;
        return s;
    }

    /**
     * Czujniki w HA:
     *   sensor.ha_launcher_<urządzenie>_czas_korzystania      – razem (min)
     *   sensor.ha_launcher_<urządzenie>_<aplikacja>           – osobno każda aplikacja (min)
     * Aplikacje nieużywane dziś dostają 0 (reset o północy).
     */
    public static void publish(Context c) {
        Config cfg = App.I.cfg;
        if (!cfg.configured() || !hasPermission(c)) return;
        List<Entry> l = today(c);
        String dev = cfg.deviceSlug();
        try {
            // --- razem
            JSONObject apps = new JSONObject();
            for (Entry e : l) apps.put(e.label, e.ms / 60000);
            JSONObject attrs = new JSONObject()
                    .put("unit_of_measurement", "min")
                    .put("device_class", "duration")
                    .put("state_class", "total_increasing")
                    .put("icon", "mdi:television-play")
                    .put("friendly_name", cfg.tvTitle() + " – czas korzystania dziś")
                    .put("aplikacje", apps)
                    .put("najczesciej", l.isEmpty() ? "" : l.get(0).label)
                    .put("urzadzenie", cfg.deviceName());
            App.I.ha.postState("sensor.ha_launcher_" + dev + "_czas_korzystania", new JSONObject()
                    .put("state", String.valueOf(totalMs(l) / 60000)).put("attributes", attrs));

            // --- każda aplikacja osobno (także te z wcześniejszych dni → 0)
            JSONObject known = cfg.usageKnown();
            Map<String, Long> now = new HashMap<>();
            for (Entry e : l) { now.put(e.pkg, e.ms); known.put(e.pkg, e.label); }
            cfg.setUsageKnown(known);
            java.util.Iterator<String> it = known.keys();
            while (it.hasNext()) {
                String pkg = it.next();
                String label = known.optString(pkg, pkg);
                String appSlug = Config.slug(label);
                if (appSlug.isEmpty()) appSlug = Config.slug(pkg);
                Long ms = now.get(pkg);
                JSONObject a = new JSONObject()
                        .put("unit_of_measurement", "min")
                        .put("device_class", "duration")
                        .put("state_class", "total_increasing")
                        .put("icon", "mdi:application-outline")
                        .put("friendly_name", cfg.tvTitle() + " – " + label)
                        .put("aplikacja", label)
                        .put("pakiet", pkg)
                        .put("urzadzenie", cfg.deviceName());
                App.I.ha.postState("sensor.ha_launcher_" + dev + "_" + appSlug, new JSONObject()
                        .put("state", String.valueOf(ms == null ? 0 : ms / 60000)).put("attributes", a));
            }
        } catch (Exception ignored) { }
    }
}

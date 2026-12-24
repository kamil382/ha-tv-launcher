package pl.kamil.halauncher;

import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Dzienny czas korzystania z aplikacji (od północy).
 * Licznik jest własny: co 3 s dopisuje czas aplikacji widocznej na ekranie i co minutę się zapisuje, więc przetrwa
 * wyłączenie z prądu. Statystyki Androida służą tylko do uzupełnienia przerw w pracy usługi (np. po aktualizacji).
 */
public final class UsageTracker {
    private UsageTracker() { }

    public static class Entry {
        public final String pkg, label;
        public long ms;
        Entry(String pkg, String label, long ms) { this.pkg = pkg; this.label = label; this.ms = ms; }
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

    // ================= licznik =================

    private static final UsageDay D = new UsageDay();
    private static boolean loaded, dirty;
    private static long tickAt, savedAt; // czas od startu urządzenia – nie zależy od poprawek zegara
    private static String tickPkg;

    /** Co ok. 3 s: aplikacja oglądana w tej chwili albo null (wygaszacz, uśpienie). */
    static synchronized void tick(Context c, String pkg) {
        load(c);
        long up = SystemClock.uptimeMillis(), slice = up - tickAt;
        tickAt = up;
        if (D.roll(today(), up)) dirty = true;
        boolean same = pkg == null ? tickPkg == null : pkg.equals(tickPkg);
        if (pkg != null) {
            // dłuższa przerwa między odczytami (przycięty system) liczy się tylko, gdy aplikacja się nie zmieniła
            D.add(pkg, Math.min(slice, same ? 60_000 : 3000));
            dirty = true;
        }
        tickPkg = pkg;
        long since = up - savedAt;
        if (since > (dirty ? 60_000 : 300_000) || (!same && since > 10_000)) save(c);
    }

    static synchronized void flush(Context c) { if (loaded) save(c); }

    private static void load(Context c) {
        if (loaded) return;
        loaded = true;
        tickAt = SystemClock.uptimeMillis();
        SharedPreferences p = c.getSharedPreferences("usage", Context.MODE_PRIVATE);
        D.day = p.getString("day", "");
        try {
            JSONObject o = new JSONObject(p.getString("ms", "{}"));
            for (Iterator<String> it = o.keys(); it.hasNext(); ) { String k = it.next(); D.add(k, o.getLong(k)); }
        } catch (JSONException ignored) { }

        long now = System.currentTimeMillis(), run = SystemClock.elapsedRealtime(), boot = now - run, from;
        long saved = p.getLong("run", 0);
        if (p.getInt("boots", 0) != boots(c) || saved > run) saved = 0; // od zapisu urządzenie startowało od nowa
        String today = today();
        // nowy dzień: odtwórz od północy, ale tylko od startu urządzenia – gdy po zaniku prądu przestawia się zegar,
        // Android przesuwa wczorajsze zdarzenia na dzisiaj
        if (D.roll(today, tickAt)) from = Math.max(midnight(), boot);
        else if (today.equals(D.day)) from = boot + saved;  // uzupełnij czas, gdy usługa nie działała
        else return;                                        // zegar jeszcze bez godziny z sieci
        if (from >= now) return;
        // od 6 h wcześniej – film włączony przed początkiem przerwy też się liczy
        for (Map.Entry<String, Long> e : UsageMath.sum(events(c, from - 6 * 3600_000L, now), from, now, boot).entrySet())
            D.add(e.getKey(), e.getValue());
        save(c);
    }

    private static void save(Context c) {
        savedAt = SystemClock.uptimeMillis();
        dirty = false;
        JSONObject o = new JSONObject();
        try { for (Map.Entry<String, Long> e : D.ms.entrySet()) o.put(e.getKey(), (long) e.getValue()); } catch (JSONException ignored) { }
        c.getSharedPreferences("usage", Context.MODE_PRIVATE).edit()
                .putString("day", D.day).putString("ms", o.toString())
                .putInt("boots", boots(c)).putLong("run", SystemClock.elapsedRealtime()).apply();
    }

    private static int boots(Context c) { return Settings.Global.getInt(c.getContentResolver(), "boot_count", 0); }

    private static String today() {
        Calendar k = Calendar.getInstance();
        return String.format(Locale.US, "%04d-%02d-%02d", k.get(Calendar.YEAR), k.get(Calendar.MONTH) + 1, k.get(Calendar.DAY_OF_MONTH));
    }

    private static long midnight() {
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return cal.getTimeInMillis();
    }

    /** Zdarzenia Androida: okna aplikacji, ekran, start i wyłączenie urządzenia. */
    static List<UsageMath.Ev> events(Context c, long from, long to) {
        List<UsageMath.Ev> l = new ArrayList<>();
        try {
            UsageEvents ev = ((UsageStatsManager) c.getSystemService(Context.USAGE_STATS_SERVICE)).queryEvents(from, to);
            UsageEvents.Event e = new UsageEvents.Event();
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e);
                switch (e.getEventType()) {
                    case UsageMath.FOREGROUND: case UsageMath.BACKGROUND: case UsageMath.SCREEN_ON:
                    case UsageMath.SCREEN_OFF: case UsageMath.SHUTDOWN: case UsageMath.STARTUP:
                        l.add(new UsageMath.Ev(e.getEventType(), e.getPackageName(), e.getClassName(), e.getTimeStamp()));
                }
            }
        } catch (Exception ignored) { }
        return l;
    }

    // ================= lista =================

    /** Lista aplikacji z czasem od 30 s, od najdłużej używanej. Bez launcherów, ustawień i okien systemu. Wątek tła. */
    public static List<Entry> today(Context c) {
        if (!hasPermission(c)) return new ArrayList<>();
        Map<String, Long> total;
        synchronized (UsageTracker.class) {
            load(c);
            if (D.roll(today(), SystemClock.uptimeMillis())) dirty = true;
            total = new HashMap<>(D.ms);
        }
        PackageManager pm = c.getPackageManager();
        Set<String> homes = new HashSet<>();
        homes.add(c.getPackageName());
        try {
            for (ResolveInfo ri : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0))
                homes.add(ri.activityInfo.packageName);
        } catch (Exception ignored) { }

        JSONObject known = App.I.cfg.usageKnown();
        Map<String, Entry> byName = new HashMap<>();
        for (Map.Entry<String, Long> t : total.entrySet()) {
            String pkg = t.getKey();
            if (t.getValue() < 30_000 || homes.contains(pkg) || system(pkg)) continue;
            String label;
            try { label = String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0))); }
            catch (Exception ex) { label = known.optString(pkg, pkg); } // odinstalowana: zostaje nazwa, pod którą zna ją HA
            try { known.put(pkg, label); } catch (JSONException ignored) { }
            Entry e = byName.get(slug(pkg, label));
            if (e != null) e.ms += t.getValue(); // dwie aplikacje o tej samej nazwie mają w HA jeden czujnik
            else byName.put(slug(pkg, label), new Entry(pkg, label, t.getValue()));
        }
        App.I.cfg.setUsageKnown(known);
        List<Entry> out = new ArrayList<>(byName.values());
        Collections.sort(out, (a, b) -> Long.compare(b.ms, a.ms));
        return out;
    }

    /** Okna systemu i wygaszacze – to nie jest oglądanie telewizji. */
    private static boolean system(String pkg) {
        return pkg.equals("android") || pkg.equals("com.android.systemui")
                || pkg.equals("com.android.settings") || pkg.endsWith(".tv.settings")
                || pkg.contains("packageinstaller") || pkg.contains("permissioncontroller")
                || pkg.equals("com.google.android.apps.tv.dreamx") || pkg.equals("com.google.android.backdrop");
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

    // ================= czujniki w HA =================

    /** Końcówka nazwy encji w HA. */
    static String slug(String pkg, String label) {
        String s = Config.slug(label);
        return s.isEmpty() ? Config.slug(pkg) : s;
    }

    /** Aplikacje, które mają mieć czujnik: dzisiejsze oraz używane wcześniej, te z zerem (reset o północy). */
    static Map<String, Entry> sensors(Context c, List<Entry> today) {
        Map<String, Entry> m = new LinkedHashMap<>();
        for (Entry e : today) m.put(slug(e.pkg, e.label), e);
        JSONObject known = App.I.cfg.usageKnown();
        for (Iterator<String> it = known.keys(); it.hasNext(); ) {
            String pkg = it.next(), label = known.optString(pkg, pkg), s = slug(pkg, label);
            if (!m.containsKey(s) && !leftover(c, pkg, label)) m.put(s, new Entry(pkg, label, 0));
        }
        return m;
    }

    /** Czujniki okien systemu, wygaszaczy i aplikacji, których już nie ma (zakładały je starsze wersje) – do usunięcia z HA. */
    static Set<String> leftovers(Map<String, Entry> sensors) {
        Set<String> l = knownSlugs();
        l.removeAll(sensors.keySet());
        return l;
    }

    /** Końcówki nazw wszystkich czujników aplikacji, jakie kiedykolwiek wysłano. */
    static Set<String> knownSlugs() {
        Set<String> l = new HashSet<>();
        JSONObject known = App.I.cfg.usageKnown();
        for (Iterator<String> it = known.keys(); it.hasNext(); ) { String pkg = it.next(); l.add(slug(pkg, known.optString(pkg, pkg))); }
        return l;
    }

    private static boolean leftover(Context c, String pkg, String label) {
        if (system(pkg)) return true;
        // sama nazwa pakietu = aplikacji już nie ma albo to okno bez ikony w launcherze (np. inny wygaszacz)
        if (!label.equals(pkg)) return false;
        try { c.getPackageManager().getApplicationInfo(pkg, 0); return false; } catch (Exception e) { return true; }
    }

    private static boolean cleaned;

    /**
     * Czujniki w HA:
     *   sensor.ha_launcher_<urządzenie>_czas_korzystania      – razem (min)
     *   sensor.ha_launcher_<urządzenie>_<aplikacja>           – osobno każda aplikacja (min)
     */
    public static void publish(Context c) {
        Config cfg = App.I.cfg;
        if (!cfg.configured() || !hasPermission(c)) return;
        List<Entry> l = today(c);
        String dev = "sensor.ha_launcher_" + cfg.deviceSlug() + "_";
        try {
            JSONObject apps = new JSONObject();
            for (Entry e : l) apps.put(e.label, e.ms / 60000);
            App.I.ha.postState(dev + "czas_korzystania", new JSONObject()
                    .put("state", String.valueOf(totalMs(l) / 60000))
                    .put("attributes", minutes("mdi:television-play", cfg.tvTitle() + " – czas korzystania dziś")
                            .put("aplikacje", apps)
                            .put("najczesciej", l.isEmpty() ? "" : l.get(0).label)
                            .put("urzadzenie", cfg.deviceName())));

            Map<String, Entry> all = sensors(c, l);
            for (Map.Entry<String, Entry> x : all.entrySet()) {
                Entry e = x.getValue();
                App.I.ha.postState(dev + x.getKey(), new JSONObject()
                        .put("state", String.valueOf(e.ms / 60000))
                        .put("attributes", minutes("mdi:application-outline", cfg.tvTitle() + " – " + e.label)
                                .put("aplikacja", e.label)
                                .put("pakiet", e.pkg)
                                .put("urzadzenie", cfg.deviceName())));
            }
            if (!cleaned && App.I.ha.connected) {
                cleaned = true;
                for (String s : leftovers(all)) App.I.ha.deleteState(dev + s);
            }
        } catch (JSONException ignored) { }
    }

    private static JSONObject minutes(String icon, String name) throws JSONException {
        return new JSONObject()
                .put("unit_of_measurement", "min")
                .put("device_class", "duration")
                .put("state_class", "total_increasing")
                .put("icon", icon)
                .put("friendly_name", name);
    }
}

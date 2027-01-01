package pl.kamil.halauncher;

import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.accessibility.AccessibilityEvent;

import java.util.HashSet;
import java.util.Set;

/**
 * Zastępuje fabryczny launcher (Android TV / Google TV / Xiaomi itp.), gdy system nie pozwala
 * zmienić domyślnego: kiedy na pierwszy plan wchodzi inny launcher – otwiera HA Launcher.
 */
public class HomeWatcher extends AccessibilityService {
    public static volatile HomeWatcher instance;
    private final Set<String> otherHomes = new HashSet<>();
    private long lastLaunch;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        refreshHomes();
    }

    private void refreshHomes() {
        otherHomes.clear();
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        for (ResolveInfo ri : getPackageManager().queryIntentActivities(home, 0)) {
            String p = ri.activityInfo.packageName;
            if (!p.equals(getPackageName())) otherHomes.add(p);
        }
        // znane launchery TV, na wypadek gdyby nie były widoczne w zapytaniu
        otherHomes.add("com.google.android.tvlauncher");
        otherHomes.add("com.google.android.apps.tvlauncher");
        otherHomes.add("com.google.android.apps.tv.launcherx");
        otherHomes.add("com.oranth.tvlauncher");
        otherHomes.add("com.mitv.tvhome");
        otherHomes.add("com.amazon.tv.launcher");
        // nie przechwytuj ustawień systemu (niektóre mają awaryjny ekran startowy)
        otherHomes.remove("com.android.tv.settings");
        otherHomes.remove("com.android.settings");
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e == null || e.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence pkg = e.getPackageName();
        if (pkg == null) return;
        if (!otherHomes.contains(pkg.toString())) {
            if (isActivity(pkg, e.getClassName())) h.removeCallbacks(replace); // telewizor przeszedł na HDMI albo do aplikacji
            return;
        }
        // Zaraz po włączeniu to fabryczny launcher przełącza na ostatnio używane wejście. Zasłonięty traci do tego prawo,
        // więc zastępujemy go dopiero, gdy po chwili nadal jest na ekranie.
        if (TvEntity.justPoweredOn()) {
            h.removeCallbacks(replace);
            h.postDelayed(replace, App.I.cfg.wakeInput().isEmpty() ? 5000 : 300);
        } else replace.run();
    }

    private final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable replace = this::replaceHome;

    /** Okno aplikacji, a nie dymek, pasek czy okienko systemu. */
    private boolean isActivity(CharSequence pkg, CharSequence cls) {
        if (cls == null) return false;
        try { getPackageManager().getActivityInfo(new ComponentName(pkg.toString(), cls.toString()), 0); return true; }
        catch (Exception ex) { return false; }
    }

    private void replaceHome() {
        if (TvEntity.openWakeInput(this)) return;
        long now = SystemClock.elapsedRealtime();
        if (now - lastLaunch < 1500) return;
        lastLaunch = now;
        try {
            startActivity(new Intent(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
        } catch (Exception ignored) { }
    }

    @Override
    public void onInterrupt() { }

    @Override
    public void onDestroy() {
        if (instance == this) instance = null;
        h.removeCallbacks(replace);
        super.onDestroy();
    }

    public static boolean isEnabled(Context c) {
        String list = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (list == null) return false;
        String me = new ComponentName(c, HomeWatcher.class).flattenToString();
        String meShort = new ComponentName(c, HomeWatcher.class).flattenToShortString();
        for (String s : list.split(":")) if (s.equalsIgnoreCase(me) || s.equalsIgnoreCase(meShort)) return true;
        return false;
    }
}

package pl.kamil.halauncher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;

/** Opcja „Nigdy nie usypiaj”: ekran nie gaśnie sam i nie wchodzi wygaszacz, także w innych aplikacjach. Pilot nadal wyłącza.
 * Osobnego wyłączania telewizora po bezczynności (Google TV, Android 12+) aplikacja nie zablokuje – to ustawienie systemu. */
final class StayAwake {
    private StayAwake() { }

    private static final Handler H = new Handler(Looper.getMainLooper());
    private static final Runnable TICK = new Runnable() {
        @Override public void run() { update(); H.postDelayed(this, 60_000); }
    };
    private static final BroadcastReceiver SCREEN = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { update(); }
    };
    private static Context ctx;
    private static PowerManager.WakeLock lock;

    static void start(Context c) {
        if (ctx != null) return;
        ctx = c.getApplicationContext();
        IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_SCREEN_OFF);
        ctx.registerReceiver(SCREEN, f);
        apply();
    }

    static void stop() {
        if (ctx == null) return;
        H.removeCallbacks(TICK);
        try { ctx.unregisterReceiver(SCREEN); } catch (Exception ignored) { }
        release();
        ctx = null;
    }

    /** Po zmianie ustawienia (z dowolnego wątku). */
    static void apply() {
        H.post(() -> {
            H.removeCallbacks(TICK);
            if (ctx == null) return;
            if (App.I.cfg.stayAwake()) TICK.run(); else release();
        });
    }

    @SuppressWarnings("deprecation")
    private static void update() {
        if (ctx == null || !App.I.cfg.stayAwake()) return;
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            PowerManager.WakeLock old = lock;
            lock = null;
            // wyłączony pilotem ma zostać wyłączony
            if (pm.isInteractive()) {
                lock = pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ON_AFTER_RELEASE, "halauncher:ekran");
                lock.setReferenceCounted(false);
                lock.acquire();
            }
            if (old != null) old.release();
        } catch (Exception ignored) { }
    }

    private static void release() {
        try { if (lock != null) lock.release(); } catch (Exception ignored) { }
        lock = null;
    }
}

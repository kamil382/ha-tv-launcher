package pl.kamil.halauncher;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;

/** Trzyma połączenie z HA w tle, serwer konfiguracji i pokazuje powiadomienia nad innymi aplikacjami. */
public class HaService extends Service implements HaClient.Listener {
    private static final String CH = "ha";
    private ConfigServer server;
    private final Handler usageH = new Handler(Looper.getMainLooper());
    private final Runnable usageTick = new Runnable() {
        @Override public void run() {
            new Thread(() -> UsageTracker.publish(HaService.this), "usage").start();
            usageH.postDelayed(this, 5 * 60_000);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            nm.createNotificationChannel(new NotificationChannel(CH, "Home Assistant", NotificationManager.IMPORTANCE_MIN));
            b = new Notification.Builder(this, CH);
        } else {
            b = new Notification.Builder(this);
        }
        Notification n = b.setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("HA Launcher")
                .setContentText("Połączenie z Home Assistant")
                .setOngoing(true)
                .build();
        try { startForeground(1, n); } catch (Exception ignored) { }

        App.I.ha.addListener(this);
        App.I.ha.ensureConnected();
        server = new ConfigServer(App.I);
        server.start();
        usageH.postDelayed(usageTick, 20_000);
        TvEntity.start(this);
        StayAwake.start(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        App.I.ha.removeListener(this);
        usageH.removeCallbacks(usageTick);
        TvEntity.stop();
        StayAwake.stop();
        if (server != null) server.shutdown();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onStates() { }
    @Override public void onStatus(String status, boolean connected) { }

    @Override
    public void onNotify(String title, String message, int seconds) {
        if (!App.uiVisible) showOverlay(this, title, message, seconds);
    }

    private static final java.util.List<View> SHOWN = new java.util.ArrayList<>();

    public static void showOverlay(Context c, String title, String msg, int sec) {
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(c)) {
            Toast.makeText(c, title + (msg.isEmpty() ? "" : ": " + msg), Toast.LENGTH_LONG).show();
            return;
        }
        final WindowManager wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
        final View v = Ui.notifyView(c, title, msg);
        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, type,
                Ui.OVERLAY_FLAGS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.END;
        lp.x = Ui.dp(c, 32);
        // zmierz od razu – dwa powiadomienia naraz też mają stanąć jedno pod drugim
        int max = c.getResources().getDisplayMetrics().widthPixels;
        v.measure(View.MeasureSpec.makeMeasureSpec(max, View.MeasureSpec.AT_MOST), View.MeasureSpec.UNSPECIFIED);
        lp.y = Ui.dp(c, 32);
        for (View o : SHOWN)
            lp.y = Math.max(lp.y, ((WindowManager.LayoutParams) o.getLayoutParams()).y + o.getMeasuredHeight() + Ui.dp(c, 10));
        try {
            wm.addView(v, lp);
        } catch (Exception e) {
            Toast.makeText(c, title + ": " + msg, Toast.LENGTH_LONG).show();
            return;
        }
        SHOWN.add(v);
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            SHOWN.remove(v);
            try { wm.removeView(v); } catch (Exception ignored) { }
        }, sec * 1000L);
    }
}

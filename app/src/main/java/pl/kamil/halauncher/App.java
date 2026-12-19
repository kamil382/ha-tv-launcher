package pl.kamil.halauncher;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.CopyOnWriteArrayList;

public class App extends Application {
    public interface ConfigListener { void onConfigChanged(); }

    public static App I;
    public static volatile boolean uiVisible;

    public Config cfg;
    public HaClient ha;
    private final CopyOnWriteArrayList<ConfigListener> cfgListeners = new CopyOnWriteArrayList<>();
    private final Handler main = new Handler(Looper.getMainLooper());

    @Override
    public void onCreate() {
        super.onCreate();
        I = this;
        cfg = new Config(this);
        ha = new HaClient(this, cfg);
        ha.connect();
    }

    public static void startService(Context c) {
        try {
            Intent i = new Intent(c, HaService.class);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
        } catch (Exception ignored) {
            // Android 12+ może zablokować start z tła – launcher i tak trzyma połączenie, gdy jest widoczny
        }
    }

    public void addCfgListener(ConfigListener l) { if (!cfgListeners.contains(l)) cfgListeners.add(l); }
    public void removeCfgListener(ConfigListener l) { cfgListeners.remove(l); }

    public void configChanged() {
        ha.connect();
        main.post(() -> { for (ConfigListener l : cfgListeners) l.onConfigChanged(); });
    }
}

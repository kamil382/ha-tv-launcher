package pl.kamil.halauncher;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.view.Surface;
import android.view.TextureView;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Okienka kamer „obraz w obrazie” rysowane nad innymi aplikacjami (do 4, w rogach ekranu).
 * Nie przejmują pilota – telewizor dalej steruje aplikacją pod spodem.
 */
public final class PipManager {
    private PipManager() { }

    public interface UrlCallback { void onUrl(String url); }

    private static final Handler H = new Handler(Looper.getMainLooper());
    private static final Map<String, Win> OPEN = new LinkedHashMap<>();

    private static class Win {
        CamSrc cam; View view; TextureView video; ImageView img; int slot;
        boolean snapshots, prepared, triedDirect, closed;
        MediaPlayer mp; Surface surface; String pendingUrl, currentUrl; int session;
        long lastFrame; Runnable watchdog, liveRetry; int retries;
        Runnable closeTimer, snapTick, timeout;
    }

    /** Adres strumienia na żywo (dla encji HA pytamy HA o HLS). url == null → brak. */
    public static void resolveLive(CamSrc cam, UrlCallback cb) {
        Config c = App.I.cfg;
        if (cam.type == CamSrc.HA) {
            App.I.ha.requestStream(cam.src, (res, err) -> {
                String p = res != null ? res.optString("url", "") : "";
                cb.onUrl(p.isEmpty() ? null : (p.startsWith("http") ? p : c.url() + p));
            });
        } else {
            cb.onUrl(cam.liveUrl(c));
        }
    }

    /** Szuka kamery z konfiguracji po nazwie albo źródle; inaczej traktuje tekst jako źródło. */
    public static CamSrc find(String nameOrSrc) {
        for (CamSrc c : App.I.cfg.cameras()) {
            if (c.src.equals(nameOrSrc)) return c;
            if (c.displayName().equalsIgnoreCase(nameOrSrc) || c.defaultName().equalsIgnoreCase(nameOrSrc)) return c;
        }
        return new CamSrc(null, nameOrSrc);
    }

    public static boolean isOpen(CamSrc cam) { return OPEN.containsKey(cam.src); }
    public static int count() { return OPEN.size(); }

    public static void toggle(Context ctx, CamSrc cam) {
        if (isOpen(cam)) close(cam.src); else open(ctx, cam, 0);
    }

    public static void open(Context ctx, CamSrc cam, int seconds) {
        Context c = ctx.getApplicationContext();
        Win existing = OPEN.get(cam.src);
        if (existing != null) { schedule(existing, seconds); return; }

        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(c)) {
            c.startActivity(new Intent(c, CameraActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra("src", cam.src).putExtra("label", cam.label));
            return;
        }
        if (OPEN.size() >= 4) close(OPEN.keySet().iterator().next());

        final Win w = new Win();
        w.cam = cam;
        w.slot = freeSlot();

        FrameLayout box = new FrameLayout(c);
        GradientDrawable bg = Ui.rounded(c, Color.BLACK, 12);
        bg.setStroke(Ui.dp(c, 2), 0xFF41BDF5);
        box.setBackground(bg);
        int pad = Ui.dp(c, 3);
        box.setPadding(pad, pad, pad, pad);

        w.video = new TextureView(c);
        box.addView(w.video, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        w.video.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int a, int b) {
                if (w.pendingUrl != null) { String u = w.pendingUrl; w.pendingUrl = null; play(w, u); }
            }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int a, int b) { }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) { release(w); return true; }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture st) { w.lastFrame = System.currentTimeMillis(); }
        });
        w.img = new ImageView(c);
        w.img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        w.img.setVisibility(View.GONE);
        box.addView(w.img, new FrameLayout.LayoutParams(-1, -1));
        TextView label = Ui.text(c, cam.displayName(), 13, Color.WHITE, true);
        label.setShadowLayer(5, 0, 0, Color.BLACK);
        label.setPadding(Ui.dp(c, 8), Ui.dp(c, 4), 0, 0);
        box.addView(label, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START));
        w.view = box;

        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                Ui.dp(c, 384), Ui.dp(c, 216), type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        // sloty: 0 prawy dół, 1 prawa góra, 2 lewy dół, 3 lewa góra
        if (App.I.cfg.keepOnCamera()) lp.flags |= WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON; // bez wygaszacza
        lp.gravity = (w.slot % 2 == 0 ? Gravity.BOTTOM : Gravity.TOP) | (w.slot < 2 ? Gravity.END : Gravity.START);
        lp.x = Ui.dp(c, 24);
        lp.y = Ui.dp(c, 24);
        try {
            ((WindowManager) c.getSystemService(Context.WINDOW_SERVICE)).addView(box, lp);
        } catch (Exception e) {
            return;
        }
        OPEN.put(cam.src, w);
        Bg.activePlayers++;

        resolveLive(cam, url -> {
            if (OPEN.get(cam.src) != w) return;
            if (url == null) fail(w); else play(w, url);
        });
        schedule(w, seconds);
    }

    /** Odtwarza strumień w okienku (wyciszony); 15 s bez obrazu = następna metoda. */
    private static void play(final Win w, String url) {
        if (w.closed) return;
        release(w);
        w.prepared = false;
        w.currentUrl = url;
        if (!w.video.isAvailable()) { w.pendingUrl = url; return; }
        try {
            w.surface = new Surface(w.video.getSurfaceTexture());
            w.mp = new MediaPlayer();
            w.mp.setSurface(w.surface);
            w.mp.setDataSource(w.view.getContext(), Uri.parse(url));
            w.mp.setVolume(0f, 0f);
            final int my = w.session;
            w.mp.setOnVideoSizeChangedListener((p, vw, vh) -> { if (my == w.session) Ui.fitVideo(w.video, vw, vh); });
            w.mp.setOnPreparedListener(p -> {
                if (my != w.session || w.closed) return;
                Ui.fitVideo(w.video, p.getVideoWidth(), p.getVideoHeight());
                w.prepared = true;
                w.retries = 0;
                w.lastFrame = System.currentTimeMillis();
                p.start();
                startWatchdog(w);
            });
            w.mp.setOnErrorListener((p, a, b) -> { if (my == w.session) fail(w); return true; });
            w.mp.prepareAsync();
        } catch (Exception e) {
            fail(w);
            return;
        }
        if (w.timeout != null) H.removeCallbacks(w.timeout);
        w.timeout = () -> { if (!w.prepared) fail(w); };
        H.postDelayed(w.timeout, 15000);
    }

    /** Co 3 s: brak nowej klatki od 8 s → ponowne połączenie (RTSP/HLS potrafią stanąć bez błędu). */
    private static void startWatchdog(final Win w) {
        if (w.watchdog != null) H.removeCallbacks(w.watchdog);
        w.watchdog = new Runnable() {
            @Override public void run() {
                if (w.closed || w.snapshots) return;
                if (w.prepared && System.currentTimeMillis() - w.lastFrame > 8000) {
                    w.prepared = false;
                    release(w);
                    final String u = w.currentUrl;
                    H.postDelayed(() -> {
                        if (w.closed) return;
                        if (w.cam.type == CamSrc.HA || u == null) {
                            resolveLive(w.cam, url -> { if (!w.closed) { if (url == null) fail(w); else play(w, url); } });
                        } else {
                            play(w, u);
                        }
                    }, 2000);
                }
                H.postDelayed(this, 3000);
            }
        };
        H.postDelayed(w.watchdog, 3000);
    }

    /** go2rtc nie odpowiada → bezpośredni RTSP → zdjęcia. */
    private static void fail(final Win w) {
        if (w.closed || w.snapshots) return;
        if (w.timeout != null) H.removeCallbacks(w.timeout);
        release(w);
        if (w.currentUrl != null && w.retries < 3) {
            w.retries++;
            final String u = w.currentUrl;
            H.postDelayed(() -> {
                if (w.closed || w.snapshots) return;
                if (w.cam.type == CamSrc.HA)
                    resolveLive(w.cam, url -> { if (!w.closed) { if (url == null) fail(w); else play(w, url); } });
                else play(w, u);
            }, 2500);
            return;
        }
        w.retries = 0;
        if (w.cam.type == CamSrc.RTSP && !w.triedDirect && !App.I.cfg.go2rtc().isEmpty()) {
            w.triedDirect = true;
            play(w, w.cam.src);
            return;
        }
        snapshots(w);
    }

    private static void release(Win w) {
        w.session++;
        Bg.release(w.mp, w.surface);
        w.mp = null;
        w.surface = null;
    }

    private static void snapshots(final Win w) {
        if (w.snapshots) return;
        w.snapshots = true;
        release(w);
        w.video.setVisibility(View.GONE);
        w.img.setVisibility(View.VISIBLE);
        // co jakiś czas spróbuj znów obrazu na żywo
        w.liveRetry = () -> {
            if (w.closed) return;
            if (w.snapTick != null) H.removeCallbacks(w.snapTick);
            w.snapshots = false;
            w.triedDirect = false;
            w.retries = 0;
            w.video.setVisibility(View.VISIBLE);
            w.img.setVisibility(View.GONE);
            resolveLive(w.cam, url -> { if (!w.closed) { if (url == null) fail(w); else play(w, url); } });
        };
        final String u = w.cam.thumbUrl(App.I.cfg);
        H.postDelayed(w.liveRetry, u == null ? 10000 : 20000);
        if (u == null) return;
        w.snapTick = new Runnable() {
            @Override public void run() {
                if (OPEN.get(w.cam.src) != w) return;
                App.I.ha.fetchImage(u, w.cam.thumbNeedsAuth(), Ui.dp(w.view.getContext(), 384), w.img::setImageBitmap);
                H.postDelayed(this, 2000);
            }
        };
        H.post(w.snapTick);
    }

    private static void schedule(final Win w, int seconds) {
        if (w.closeTimer != null) H.removeCallbacks(w.closeTimer);
        w.closeTimer = null;
        if (seconds > 0) {
            w.closeTimer = () -> close(w.cam.src);
            H.postDelayed(w.closeTimer, seconds * 1000L);
        }
    }

    private static int freeSlot() {
        for (int s = 0; s < 4; s++) {
            boolean used = false;
            for (Win w : OPEN.values()) if (w.slot == s) used = true;
            if (!used) return s;
        }
        return 0;
    }

    public static void close(String src) {
        Win w = OPEN.remove(src);
        if (w == null) return;
        if (w.closeTimer != null) H.removeCallbacks(w.closeTimer);
        if (w.snapTick != null) H.removeCallbacks(w.snapTick);
        if (w.timeout != null) H.removeCallbacks(w.timeout);
        if (w.watchdog != null) H.removeCallbacks(w.watchdog);
        if (w.liveRetry != null) H.removeCallbacks(w.liveRetry);
        w.closed = true;
        Bg.activePlayers = Math.max(0, Bg.activePlayers - 1);
        release(w);
        try {
            ((WindowManager) w.view.getContext().getSystemService(Context.WINDOW_SERVICE)).removeView(w.view);
        } catch (Exception ignored) { }
    }

    public static void closeAll() {
        for (String k : OPEN.keySet().toArray(new String[0])) close(k);
    }
}

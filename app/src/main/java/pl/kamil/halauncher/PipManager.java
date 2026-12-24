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
        CamSrc cam; View view; TextureView video; ImageView img; TextView info; int slot;
        boolean snapshots, prepared, closed, buffering; LivePath path; final int[] busy = {0};
        MediaPlayer mp; Surface surface; String pendingUrl; int session, resolving;
        long lastFrame; Runnable watchdog, liveRetry, again;
        Runnable closeTimer, snapTick, timeout;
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
        w.path = new LivePath(cam, false);
        w.again = () -> {
            if (w.closed || w.snapshots) return;
            if (w.busy[0] > 0) H.postDelayed(w.again, 300); else resolve(w);
        };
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
            @Override public void onSurfaceTextureUpdated(SurfaceTexture st) {
                w.lastFrame = System.currentTimeMillis();
                if (!w.prepared || w.snapshots) return;
                if (!w.path.worked()) w.path.ok();
                if (w.img.getVisibility() == View.VISIBLE || w.info.getVisibility() == View.VISIBLE) showLive(w);
            }
        });
        w.img = new ImageView(c);
        w.img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        w.img.setVisibility(View.GONE);
        box.addView(w.img, new FrameLayout.LayoutParams(-1, -1));
        w.info = Ui.text(c, "Łączenie…", 13, 0xFFB0BEC5, false);
        w.info.setShadowLayer(4, 0, 0, Color.BLACK);
        box.addView(w.info, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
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
                Ui.OVERLAY_FLAGS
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

        stills(w, "Łączenie…");
        resolve(w);
        schedule(w, seconds);
    }

    private static void resolve(final Win w) {
        final int my = ++w.resolving;
        w.path.resolve(url -> { if (w.closed || my != w.resolving) return; if (url == null) fail(w); else play(w, url); });
    }

    /** Zanim ruszy obraz na żywo: zdjęcia co 2 s; komunikat tylko dopóki nie ma żadnego zdjęcia. */
    private static void stills(final Win w, String s) {
        w.img.setVisibility(View.VISIBLE);
        if (w.img.getDrawable() == null) {
            w.info.setText(s);
            w.info.setVisibility(View.VISIBLE);
        }
        final String u = w.cam.thumbUrl(App.I.cfg);
        if (w.snapTick != null) H.removeCallbacks(w.snapTick);
        if (u == null) return;
        w.snapTick = new Runnable() {
            @Override public void run() {
                if (w.closed || w.img.getVisibility() != View.VISIBLE) return;
                App.I.ha.fetchImage(u, w.cam.thumbNeedsAuth(), Ui.dp(w.view.getContext(), 384), b -> {
                    if (w.closed || w.img.getVisibility() != View.VISIBLE) return;
                    w.img.setImageBitmap(b);
                    w.info.setVisibility(View.GONE);
                });
                H.postDelayed(this, 2000);
            }
        };
        H.post(w.snapTick);
    }

    /** Pierwsza klatka obrazu na żywo: schowaj zdjęcie i komunikat. */
    private static void showLive(Win w) {
        if (w.snapTick != null) H.removeCallbacks(w.snapTick);
        w.img.setVisibility(View.GONE);
        w.img.setImageDrawable(null);
        w.info.setVisibility(View.GONE);
    }

    /** Odtwarza strumień w okienku (wyciszony); długo bez obrazu = następna droga. */
    private static void play(final Win w, String url) {
        if (w.closed) return;
        release(w);
        w.prepared = false;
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
                final long wait = w.path.startDelay();
                w.lastFrame = System.currentTimeMillis() + wait;
                H.postDelayed(() -> { if (my == w.session && !w.closed) p.start(); }, wait);
                startWatchdog(w);
            });
            w.mp.setOnInfoListener((p, what, extra) -> {
                if (my == w.session && what == MediaPlayer.MEDIA_INFO_BUFFERING_START) w.buffering = true;
                if (my == w.session && what == MediaPlayer.MEDIA_INFO_BUFFERING_END) w.buffering = false;
                return false;
            });
            w.mp.setOnErrorListener((p, a, b) -> { if (my == w.session) fail(w); return true; });
            w.mp.prepareAsync();
        } catch (Exception e) {
            fail(w);
            return;
        }
        if (w.timeout != null) H.removeCallbacks(w.timeout);
        w.timeout = () -> { if (!w.prepared) fail(w); };
        H.postDelayed(w.timeout, LivePath.START_MS);
    }

    /** Co 3 s: brak nowej klatki od 8 s → ponowne połączenie (RTSP/HLS potrafią stanąć bez błędu). */
    private static void startWatchdog(final Win w) {
        if (w.watchdog != null) H.removeCallbacks(w.watchdog);
        w.watchdog = new Runnable() {
            @Override public void run() {
                if (w.closed || w.snapshots) return;
                if (w.prepared && System.currentTimeMillis() - w.lastFrame > (w.buffering ? LivePath.BUFFERING_MS : LivePath.STALL_MS)) {
                    if (!w.path.worked()) { fail(w); return; }
                    w.prepared = false;
                    release(w);
                    stills(w, "Łączę ponownie…");
                    H.removeCallbacks(w.again);
                    H.postDelayed(w.again, 2000);
                    return;
                }
                H.postDelayed(this, 3000);
            }
        };
        H.postDelayed(w.watchdog, 3000);
    }

    /** Następna droga do obrazu, a gdy wszystkie zawiodą – zdjęcia i co jakiś czas próba od nowa. */
    private static void fail(final Win w) {
        if (w.closed || w.snapshots) return;
        if (w.timeout != null) H.removeCallbacks(w.timeout);
        release(w);
        w.prepared = false;
        if (w.path.failed()) {
            stills(w, "Łączenie…");
            H.removeCallbacks(w.again);
            H.postDelayed(w.again, 2000);
            return;
        }
        w.snapshots = true;
        w.video.setVisibility(View.GONE);
        stills(w, "Kamera nie odpowiada");
        w.liveRetry = () -> {
            if (w.closed) return;
            w.snapshots = false;
            w.path.reset();
            w.video.setVisibility(View.VISIBLE); // zdjęcia zostają na wierzchu do pierwszej klatki
            w.again.run();
        };
        H.postDelayed(w.liveRetry, w.cam.thumbUrl(App.I.cfg) == null ? 10000 : 20000);
    }

    private static void release(Win w) {
        w.session++;
        Bg.release(w.mp, w.surface, w.busy);
        w.buffering = false;
        w.mp = null;
        w.surface = null;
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
        H.removeCallbacks(w.again);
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

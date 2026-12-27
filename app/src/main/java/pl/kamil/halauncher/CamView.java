package pl.kamil.halauncher;

import android.content.Context;
import android.graphics.Color;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

/**
 * Jedno okienko kamery na żywo (do siatki): od razu zdjęcia, a gdy ruszy – obraz na żywo (LivePath),
 * ponowne próby, strażnik zatrzymanego obrazu, zwalnianie w tle. Dźwięk na życzenie.
 */
public class CamView extends FrameLayout implements TextureView.SurfaceTextureListener {
    public final CamSrc cam;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final TextureView video;
    private final ImageView img;
    private final TextView info, label;
    private final boolean sound;
    private boolean loud = true;
    private final GradientDrawable frame;
    private MediaPlayer mp;
    private Surface surface;
    private String pendingUrl;
    private boolean active, prepared, snapshot;
    private LivePath path;
    private int session, resolving;
    private long lastFrame;

    public CamView(Context c, CamSrc cam, boolean sound) {
        super(c);
        this.cam = cam;
        this.sound = sound;
        path = new LivePath(cam, sound);
        frame = Ui.rounded(c, Color.BLACK, 10);
        setBackground(frame);
        int p = Ui.dp(c, 3);
        setPadding(p, p, p, p);
        setFocusable(true);
        setClickable(true);
        setOnFocusChangeListener((v, has) -> frame.setStroke(has ? Ui.dp(c, 4) : 0, Color.WHITE));

        video = new TextureView(c);
        video.setSurfaceTextureListener(this);
        addView(video, new LayoutParams(-1, -1));
        img = new ImageView(c);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        img.setVisibility(View.GONE);
        addView(img, new LayoutParams(-1, -1));
        label = Ui.text(c, cam.displayName(), 15, Color.WHITE, true);
        label.setShadowLayer(6, 0, 0, Color.BLACK);
        label.setPadding(Ui.dp(c, 10), Ui.dp(c, 6), 0, 0);
        addView(label, new LayoutParams(-2, -2, Gravity.TOP | Gravity.START));
        info = Ui.text(c, "Łączenie…", 13, 0xFFB0BEC5, false);
        info.setShadowLayer(4, 0, 0, Color.BLACK);
        addView(info, new LayoutParams(-2, -2, Gravity.CENTER));
    }

    /** Włącza / wycisza dźwięk tego okienka (gdy w ogóle ma grać). */
    public void setLoud(boolean on) {
        loud = on;
        applyVolume();
        label.setText(cam.displayName() + (on ? "" : "  \uD83D\uDD07"));
    }

    private void applyVolume() {
        float v = sound && loud ? 1f : 0f;
        if (mp != null) try { mp.setVolume(v, v); } catch (Exception ignored) { }
    }

    public void start() {
        if (active) return;
        active = true;
        Bg.activePlayers++;
        snapshot = false; prepared = false;
        path.reset();
        video.setVisibility(View.VISIBLE); // po powrocie ze zdjęć – bez tego obraz na żywo już by nie ruszył
        img.setImageDrawable(null);
        stills("Łączenie…");
        startAgain();
    }

    /** Zanim ruszy obraz na żywo: zdjęcia co 2 s; komunikat tylko dopóki nie ma żadnego zdjęcia. */
    private void stills(String s) {
        img.setVisibility(View.VISIBLE);
        if (img.getDrawable() == null) {
            info.setText(s);
            info.setVisibility(View.VISIBLE);
        }
        h.removeCallbacks(snapTick);
        if (cam.thumbUrl(App.I.cfg) != null) h.post(snapTick);
    }

    public void stop() {
        if (!active) return;
        active = false;
        Bg.activePlayers = Math.max(0, Bg.activePlayers - 1);
        h.removeCallbacksAndMessages(null);
        release();
    }

    private void resolve() {
        final int my = ++resolving;
        path.resolve(url -> { if (!active || my != resolving) return; if (url == null) fail(); else play(url); });
    }

    private final int[] busy = {0};
    private boolean buffering;
    private final Runnable again = this::startAgain;

    private void startAgain() {
        if (!active || snapshot) return;
        if (busy[0] > 0) h.postDelayed(again, 300); else resolve();
    }

    private void release() {
        session++;
        Bg.release(mp, surface, busy);
        buffering = false;
        mp = null;
        surface = null;
    }

    private void play(String url) {
        if (!active) return;
        release();
        prepared = false;
        if (!video.isAvailable()) { pendingUrl = url; return; }
        final int my = session;
        try {
            surface = new Surface(video.getSurfaceTexture());
            mp = new MediaPlayer();
            mp.setSurface(surface);
            mp.setDataSource(getContext(), Uri.parse(url));
            applyVolume();
            mp.setOnVideoSizeChangedListener((p, vw, vh) -> { if (my == session) Ui.fitVideo(video, vw, vh); });
            mp.setOnPreparedListener(p -> {
                if (my != session || !active) return;
                Ui.fitVideo(video, p.getVideoWidth(), p.getVideoHeight());
                prepared = true;
                final long wait = path.startDelay();
                lastFrame = System.currentTimeMillis() + wait;
                applyVolume();
                h.postDelayed(() -> { if (my == session && active) p.start(); }, wait);
                path.wantSound(p, () -> {
                    if (my != session || !active) return;
                    prepared = false;
                    release();
                    stills("Włączam dźwięk…");
                    h.removeCallbacks(again);
                    h.postDelayed(again, 500);
                });
                h.removeCallbacks(watchdog);
                h.postDelayed(watchdog, 3000);
            });
            mp.setOnInfoListener((p, what, extra) -> {
                if (my == session && what == MediaPlayer.MEDIA_INFO_BUFFERING_START) buffering = true;
                if (my == session && what == MediaPlayer.MEDIA_INFO_BUFFERING_END) buffering = false;
                return false;
            });
            mp.setOnErrorListener((p, a, b) -> { if (my == session) fail(); return true; });
            mp.prepareAsync();
        } catch (Exception e) {
            fail();
            return;
        }
        h.removeCallbacks(timeout);
        h.postDelayed(timeout, LivePath.START_MS);
    }

    private final Runnable timeout = () -> { if (!prepared) fail(); };

    private final Runnable watchdog = new Runnable() {
        @Override public void run() {
            if (!active || snapshot) return;
            if (prepared && System.currentTimeMillis() - lastFrame > (buffering ? LivePath.BUFFERING_MS : LivePath.STALL_MS)) {
                if (!path.worked()) { fail(); return; }
                prepared = false;
                release();
                stills("Łączę ponownie…");
                h.removeCallbacks(again);
                h.postDelayed(again, 2000);
                return;
            }
            h.postDelayed(this, 3000);
        }
    };

    private void fail() {
        if (!active || snapshot) return;
        h.removeCallbacks(timeout);
        release();
        prepared = false;
        if (path.failed()) {
            stills("Łączenie…");
            h.removeCallbacks(again);
            h.postDelayed(again, 2000);
            return;
        }
        snapshot = true;
        video.setVisibility(View.GONE);
        stills("Kamera nie odpowiada");
        h.postDelayed(liveRetry, cam.thumbUrl(App.I.cfg) == null ? 10000 : 20000);
    }

    /** Co jakiś czas wróć do obrazu na żywo; zdjęcia zostają na wierzchu do pierwszej klatki. */
    private final Runnable liveRetry = this::retryLive;

    private void retryLive() {
        if (!active) return;
        snapshot = false;
        path.reset();
        video.setVisibility(View.VISIBLE);
        startAgain();
    }

    private final Runnable snapTick = new Runnable() {
        @Override public void run() {
            if (!active || img.getVisibility() != View.VISIBLE) return;
            String u = cam.thumbUrl(App.I.cfg);
            if (u != null) App.I.ha.fetchImage(u, cam.thumbNeedsAuth(), Math.max(320, getWidth()), b -> {
                if (!active || img.getVisibility() != View.VISIBLE) return;
                img.setImageBitmap(b);
                info.setVisibility(View.GONE);
            });
            h.postDelayed(this, 2000);
        }
    };

    @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int hgt) {
        if (pendingUrl != null) { String u = pendingUrl; pendingUrl = null; play(u); }
    }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int hgt) { }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) { release(); return true; }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture st) {
        lastFrame = System.currentTimeMillis();
        if (!prepared || snapshot) return;
        if (!path.worked()) path.ok();
        if (info.getVisibility() == View.VISIBLE || img.getVisibility() == View.VISIBLE) {
            h.removeCallbacks(snapTick);
            img.setVisibility(View.GONE);
            img.setImageDrawable(null);
            info.setVisibility(View.GONE);
        }
    }
}

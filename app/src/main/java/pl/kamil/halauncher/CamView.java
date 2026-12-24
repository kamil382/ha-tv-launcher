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
 * Jedno okienko kamery na żywo (do siatki): obraz na żywo → bezpośredni RTSP → zdjęcia,
 * ponowne próby, strażnik zatrzymanego obrazu, zwalnianie w tle. Bez dźwięku.
 */
public class CamView extends FrameLayout implements TextureView.SurfaceTextureListener {
    public final CamSrc cam;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final TextureView video;
    private final ImageView img;
    private final TextView info;
    private final GradientDrawable frame;
    private MediaPlayer mp;
    private Surface surface;
    private String currentUrl, pendingUrl;
    private boolean active, prepared, snapshot, triedDirect;
    private int retries, session;
    private long lastFrame;

    public CamView(Context c, CamSrc cam) {
        super(c);
        this.cam = cam;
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
        TextView label = Ui.text(c, cam.displayName(), 15, Color.WHITE, true);
        label.setShadowLayer(6, 0, 0, Color.BLACK);
        label.setPadding(Ui.dp(c, 10), Ui.dp(c, 6), 0, 0);
        addView(label, new LayoutParams(-2, -2, Gravity.TOP | Gravity.START));
        info = Ui.text(c, "Łączenie…", 13, 0xFFB0BEC5, false);
        info.setShadowLayer(4, 0, 0, Color.BLACK);
        addView(info, new LayoutParams(-2, -2, Gravity.CENTER));
    }

    public void start() {
        if (active) return;
        active = true;
        Bg.activePlayers++;
        snapshot = false; triedDirect = false; retries = 0; prepared = false;
        video.setVisibility(View.VISIBLE); // po powrocie ze zdjęć – bez tego obraz na żywo już by nie ruszył
        img.setVisibility(View.GONE);
        img.setImageDrawable(null);
        say("Łączenie…");
        resolve();
    }

    /** Komunikat na środku – ale nie na zdjęciach, które właśnie zastępują obraz. */
    private void say(String s) {
        if (img.getVisibility() == View.VISIBLE && img.getDrawable() != null) return;
        info.setVisibility(View.VISIBLE);
        info.setText(s);
    }

    public void stop() {
        if (!active) return;
        active = false;
        Bg.activePlayers = Math.max(0, Bg.activePlayers - 1);
        h.removeCallbacksAndMessages(null);
        release();
    }

    private void resolve() {
        PipManager.resolveLive(cam, url -> { if (!active) return; if (url == null) fail(); else play(url); });
    }

    private void release() {
        session++;
        Bg.release(mp, surface);
        mp = null;
        surface = null;
    }

    private void play(String url) {
        if (!active) return;
        release();
        prepared = false;
        currentUrl = url;
        if (!video.isAvailable()) { pendingUrl = url; return; }
        final int my = session;
        try {
            surface = new Surface(video.getSurfaceTexture());
            mp = new MediaPlayer();
            mp.setSurface(surface);
            mp.setDataSource(getContext(), Uri.parse(url));
            mp.setVolume(0f, 0f);
            mp.setOnVideoSizeChangedListener((p, vw, vh) -> { if (my == session) Ui.fitVideo(video, vw, vh); });
            mp.setOnPreparedListener(p -> {
                if (my != session || !active) return;
                Ui.fitVideo(video, p.getVideoWidth(), p.getVideoHeight());
                prepared = true;
                retries = 0;
                lastFrame = System.currentTimeMillis();
                p.start();
                h.removeCallbacks(watchdog);
                h.postDelayed(watchdog, 3000);
            });
            mp.setOnErrorListener((p, a, b) -> { if (my == session) fail(); return true; });
            mp.prepareAsync();
        } catch (Exception e) {
            fail();
            return;
        }
        h.removeCallbacks(timeout);
        h.postDelayed(timeout, 15000);
    }

    private final Runnable timeout = () -> { if (!prepared) fail(); };

    private final Runnable watchdog = new Runnable() {
        @Override public void run() {
            if (!active || snapshot) return;
            if (prepared && System.currentTimeMillis() - lastFrame > 8000) {
                prepared = false;
                say("Łączę ponownie…");
                release();
                final String u = currentUrl;
                h.postDelayed(() -> { if (!active) return; if (cam.type == CamSrc.HA || u == null) resolve(); else play(u); }, 2000);
            }
            h.postDelayed(this, 3000);
        }
    };

    private void fail() {
        if (!active || snapshot) return;
        h.removeCallbacks(timeout);
        release();
        if (currentUrl != null && retries < 3) {
            retries++;
            say("Ponawiam (" + retries + "/3)…");
            final String u = currentUrl;
            h.postDelayed(() -> { if (!active || snapshot) return; if (cam.type == CamSrc.HA) resolve(); else play(u); }, 2500);
            return;
        }
        retries = 0;
        if (cam.type == CamSrc.RTSP && !triedDirect && !App.I.cfg.go2rtc().isEmpty()) {
            triedDirect = true;
            play(cam.src);
            return;
        }
        snapshot = true;
        video.setVisibility(View.GONE);
        img.setVisibility(View.VISIBLE);
        final String u = cam.thumbUrl(App.I.cfg);
        if (u != null) {
            h.removeCallbacks(snapTick);
            h.post(snapTick);
        } else {
            say("Kamera nie odpowiada");
        }
        h.postDelayed(() -> {             // co jakiś czas wróć do obrazu na żywo
            if (!active) return;
            snapshot = false; triedDirect = false;
            video.setVisibility(View.VISIBLE); // zdjęcia zostają na wierzchu do pierwszej klatki
            say("Łączenie…");
            resolve();
        }, u == null ? 10000 : 20000);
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
        if (prepared && !snapshot && (info.getVisibility() == View.VISIBLE || img.getVisibility() == View.VISIBLE)) {
            h.removeCallbacks(snapTick);
            img.setVisibility(View.GONE);
            img.setImageDrawable(null);
            info.setVisibility(View.GONE);
        }
    }
}

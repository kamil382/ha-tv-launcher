package pl.kamil.halauncher;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

/**
 * Pełny ekran kamery: HLS z HA / go2rtc → bezpośredni RTSP → zdjęcia co 1 s.
 * Odtwarzacz w TextureView, zwalniany w tle (bez zawieszeń przy wyjściu).
 */
public class CameraActivity extends Activity implements TextureView.SurfaceTextureListener {
    private final Handler h = new Handler(Looper.getMainLooper());
    private TextureView video;
    private ImageView img;
    private TextView info, sound;
    private CamSrc cam;
    private MediaPlayer mp;
    private Surface surface;
    private String pendingUrl;
    private boolean prepared, snapshotMode, active;
    private LivePath path;
    private int session; // unieważnia spóźnione wywołania zwrotne starego odtwarzacza
    private long lastFrame;
    private int resolving;

    /** Z trybu zdjęć / błędu: co jakiś czas spróbuj znów obrazu na żywo. */
    private final Runnable liveRetry = () -> {
        if (!active) return;
        snapshotMode = false;
        path.reset();
        video.setVisibility(View.VISIBLE); // zdjęcia zostają na wierzchu, dopóki nie przyjdzie pierwsza klatka
        startAgain();
    };

    private final int[] busy = {0};
    private boolean buffering;
    private final Runnable again = this::startAgain;

    private void startAgain() {
        if (!active || snapshotMode) return;
        if (busy[0] > 0) h.postDelayed(again, 300); else start();
    }

    /** Co 3 s: jeśli od 8 s nie przyszła nowa klatka – połącz ponownie. */
    private final Runnable watchdog = new Runnable() {
        @Override public void run() {
            if (!active || snapshotMode) return;
            if (prepared && System.currentTimeMillis() - lastFrame > (buffering ? LivePath.BUFFERING_MS : LivePath.STALL_MS)) {
                if (!path.worked()) { fallback(); return; } // przygotowany, ale nie dał ani jednej klatki
                prepared = false;
                releasePlayer();                       // kamera musi zwolnić stare połączenie
                stills("Obraz się zatrzymał – łączę ponownie…");
                h.removeCallbacks(again);
                h.postDelayed(again, 2000);
                return;
            }
            h.postDelayed(this, 3000);
        }
    };
    private static boolean muted = false;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!active || img.getVisibility() != View.VISIBLE) return;
            String u = cam.thumbUrl(App.I.cfg);
            if (u != null) App.I.ha.fetchImage(u, cam.thumbNeedsAuth(),
                    getResources().getDisplayMetrics().widthPixels, b -> {
                        if (active && img.getVisibility() == View.VISIBLE) { img.setImageBitmap(b); placeInfo(); }
                    });
            h.postDelayed(this, 1000);
        }
    };

    private final Runnable timeout = () -> { if (!prepared) fallback(); };

    /** Zanim ruszy obraz na żywo: zdjęcia co 1 s i komunikat (na zdjęciach – mały, w rogu). */
    private void stills(String s) {
        img.setVisibility(View.VISIBLE);
        sound.setVisibility(View.GONE);
        info.setText(s);
        info.setVisibility(View.VISIBLE);
        placeInfo();
        h.removeCallbacks(tick);
        if (cam.thumbUrl(App.I.cfg) != null) h.post(tick);
    }

    private void placeInfo() {
        boolean corner = img.getVisibility() == View.VISIBLE && img.getDrawable() != null;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) info.getLayoutParams();
        int g = corner ? Gravity.BOTTOM | Gravity.START : Gravity.CENTER;
        if (lp.gravity == g) return;
        lp.gravity = g;
        info.setLayoutParams(lp);
    }

    /** Pierwsza klatka obrazu na żywo: schowaj zdjęcie i komunikat. */
    private void showLive() {
        h.removeCallbacks(tick);
        img.setVisibility(View.GONE);
        img.setImageDrawable(null);
        info.setVisibility(View.GONE);
        applySound();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String src = getIntent().getStringExtra("src");
        if (src == null) { finish(); return; }
        cam = new CamSrc(getIntent().getStringExtra("label"), src);
        path = new LivePath(cam, true);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        video = new TextureView(this);
        video.setSurfaceTextureListener(this);
        root.addView(video, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        img.setVisibility(View.GONE);
        root.addView(img, new FrameLayout.LayoutParams(-1, -1));

        TextView label = Ui.text(this, cam.displayName(), 18, Color.WHITE, true);
        label.setShadowLayer(6, 0, 0, Color.BLACK);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        lp.setMargins(Ui.dp(this, 24), Ui.dp(this, 16), 0, 0);
        root.addView(label, lp);

        info = Ui.text(this, "", 16, 0xFFCFD8E0, false);
        info.setShadowLayer(6, 0, 0, Color.BLACK);
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER);
        ilp.setMargins(Ui.dp(this, 24), 0, Ui.dp(this, 24), Ui.dp(this, 16));
        root.addView(info, ilp);

        sound = Ui.text(this, "", 16, Color.WHITE, false);
        sound.setShadowLayer(6, 0, 0, Color.BLACK);
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
        slp.setMargins(0, 0, Ui.dp(this, 24), Ui.dp(this, 16));
        root.addView(sound, slp);
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (App.I.cfg.keepOnCamera()) getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        active = true;
        Bg.activePlayers++;
        prepared = false;
        snapshotMode = false;
        path.reset();
        video.setVisibility(View.VISIBLE);
        img.setImageDrawable(null);
        stills("Łączenie z obrazem na żywo…");
        startAgain();
    }

    @Override
    protected void onPause() {
        super.onPause();
        active = false;
        Bg.activePlayers = Math.max(0, Bg.activePlayers - 1);
        h.removeCallbacksAndMessages(null);
        releasePlayer();
    }

    private void releasePlayer() {
        session++;
        Bg.release(mp, surface, busy);
        buffering = false;
        mp = null;
        surface = null;
    }

    private void start() {
        final int my = ++resolving;
        path.resolve(url -> {
            if (!active || my != resolving) return;
            if (url == null) fallback(); else play(url);
        });
    }

    private void play(String url) {
        if (!active) return;
        releasePlayer();
        prepared = false;
        if (!video.isAvailable()) { pendingUrl = url; return; }
        final int my = session;
        try {
            surface = new Surface(video.getSurfaceTexture());
            mp = new MediaPlayer();
            mp.setSurface(surface);
            mp.setDataSource(this, Uri.parse(url));
            mp.setOnVideoSizeChangedListener((p, vw, vh) -> { if (my == session) Ui.fitVideo(video, vw, vh); });
            mp.setOnPreparedListener(p -> {
                if (my != session || !active) return;
                Ui.fitVideo(video, p.getVideoWidth(), p.getVideoHeight());
                prepared = true;
                final long wait = path.startDelay();
                lastFrame = System.currentTimeMillis() + wait;
                applySound();
                h.postDelayed(() -> { if (my == session && active) p.start(); }, wait);
                path.wantSound(p, () -> {
                    if (my != session || !active) return;
                    prepared = false;
                    releasePlayer();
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
            mp.setOnErrorListener((p, what, extra) -> {
                if (my == session) fallback();
                return true;
            });
            mp.prepareAsync();
        } catch (Exception e) {
            fallback();
            return;
        }
        h.removeCallbacks(timeout);
        h.postDelayed(timeout, LivePath.START_MS);
    }

    private void fallback() {
        if (snapshotMode || !active) return;
        h.removeCallbacks(timeout);
        releasePlayer();
        prepared = false;
        if (path.failed()) {
            stills("Łączenie z obrazem na żywo…");
            h.removeCallbacks(again);
            h.postDelayed(again, 2000);
            return;
        }
        snapshotMode = true;
        video.setVisibility(View.GONE);
        boolean pics = cam.thumbUrl(App.I.cfg) != null;
        stills(pics ? "Brak obrazu na żywo – zdjęcia co 1 s" : "Kamera nie odpowiada – ponawiam za 10 s");
        h.postDelayed(liveRetry, pics ? 20000 : 10000);
    }

    private void applySound() {
        if (mp != null) {
            try { float v = muted ? 0f : 1f; mp.setVolume(v, v); } catch (Exception ignored) { }
        }
        sound.setText((muted ? "\uD83D\uDD07 OK – włącz dźwięk" : "\uD83D\uDD0A OK – wycisz") + "   \u2193 okno w rogu");
        sound.setVisibility(prepared && img.getVisibility() != View.VISIBLE ? View.VISIBLE : View.GONE);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
            muted = !muted;
            applySound();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            finish();
            PipManager.open(this, cam, 0);
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    // ---- TextureView ----
    @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int hgt) {
        if (pendingUrl != null) { String u = pendingUrl; pendingUrl = null; play(u); }
    }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int hgt) { }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) { releasePlayer(); return true; }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture st) {
        lastFrame = System.currentTimeMillis();
        if (!prepared || snapshotMode) return;
        if (!path.worked()) path.ok();
        if (info.getVisibility() == View.VISIBLE || img.getVisibility() == View.VISIBLE) showLive();
    }
}

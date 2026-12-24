package pl.kamil.halauncher;

import android.graphics.Bitmap;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.ImageView;

import java.util.ArrayList;
import java.util.List;

/**
 * Miniatury z RTSP bez go2rtc: po kolei dla każdej kamery na chwilę otwiera strumień
 * (wyciszony, sprzętowo), zapisuje jedną klatkę z TextureView i zamyka połączenie.
 */
public class RtspGrabber implements TextureView.SurfaceTextureListener {
    public static class Target {
        final String url; final TextureView tv; final ImageView iv; final View placeholder;
        public Target(String url, TextureView tv, ImageView iv, View placeholder) {
            this.url = url; this.tv = tv; this.iv = iv; this.placeholder = placeholder;
        }
    }

    private static final long CYCLE_MS = 30_000, TIMEOUT_MS = 12_000;

    private final Handler h = new Handler(Looper.getMainLooper());
    private final List<Target> targets = new ArrayList<>();
    private int index;
    private boolean running;
    private MediaPlayer mp;
    private Surface surface;
    private Target cur;
    private int frames, session;

    private final Runnable next = this::grabNext;
    private final Runnable timeout = this::finishCurrent;

    public void setTargets(List<Target> t) {
        stop();
        targets.clear();
        targets.addAll(t);
        for (Target x : targets) x.tv.setSurfaceTextureListener(this);
    }

    public void start() {
        if (running || targets.isEmpty()) return;
        running = true;
        index = 0;
        h.postDelayed(next, 500);
    }

    public void stop() {
        running = false;
        h.removeCallbacks(next);
        h.removeCallbacks(timeout);
        release();
    }

    private void grabNext() {
        if (!running || targets.isEmpty()) return;
        if (Bg.activePlayers > 0) { h.postDelayed(next, 5000); return; } // nie obciążaj odtwarzacza TV
        if (index >= targets.size()) { index = 0; h.postDelayed(next, CYCLE_MS); return; }
        cur = targets.get(index++);
        if (!cur.tv.isAvailable()) { h.postDelayed(next, 1000); return; }
        frames = 0;
        try {
            surface = new Surface(cur.tv.getSurfaceTexture());
            mp = new MediaPlayer();
            mp.setDataSource(cur.url);
            mp.setSurface(surface);
            mp.setVolume(0f, 0f);
            final int my = session;
            mp.setOnPreparedListener(p -> { if (my == session) p.start(); });
            mp.setOnErrorListener((p, w, e) -> { if (my == session) finishCurrent(); return true; });
            mp.prepareAsync();
            h.postDelayed(timeout, TIMEOUT_MS);
        } catch (Exception e) {
            finishCurrent();
        }
    }

    private void finishCurrent() {
        h.removeCallbacks(timeout);
        release();
        if (running) h.postDelayed(next, 300);
    }

    private void release() {
        session++;
        Bg.release(mp, surface);
        mp = null;
        surface = null;
    }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture st) {
        if (cur == null || mp == null || cur.tv.getSurfaceTexture() != st) return;
        if (++frames < 3) return; // pierwsze klatki bywają czarne/szare
        Bitmap b = null;
        try {
            // w proporcjach kamery – miniatura 4:3 nie jest rozciągnięta do 16:9
            int vw = mp.getVideoWidth(), vh = mp.getVideoHeight(), bw = Math.max(1, cur.tv.getWidth() / 2);
            b = cur.tv.getBitmap(bw, vw > 0 && vh > 0 ? Math.max(1, bw * vh / vw) : Math.max(1, cur.tv.getHeight() / 2));
        }
        catch (Throwable ignored) { }
        if (b != null) {
            cur.iv.setImageBitmap(b);
            if (cur.placeholder != null) cur.placeholder.setVisibility(View.GONE);
        }
        finishCurrent();
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int hgt) { }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int hgt) { }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
        if (cur != null && cur.tv.getSurfaceTexture() == st) finishCurrent(); // zwolnij i przejdź do następnej kamery
        return true;
    }
}

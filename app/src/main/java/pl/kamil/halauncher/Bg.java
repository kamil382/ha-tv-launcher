package pl.kamil.halauncher;

import android.media.MediaPlayer;
import android.view.Surface;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Wątki tła. Zwalnianie odtwarzaczy NIGDY w głównym wątku – na TV potrafi trwać sekundy (ANR). */
public final class Bg {
    private Bg() { }

    private static final android.os.Handler MAIN = new android.os.Handler(android.os.Looper.getMainLooper());

    public static final ExecutorService MEDIA = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "media-release");
        t.setDaemon(true);
        return t;
    });

    public static void release(MediaPlayer mp, Surface s) { release(mp, s, null); }

    /**
     * busy[0] > 0, dopóki stary odtwarzacz trzyma jeszcze ekran – nowy na tym samym obrazie
     * dostałby od systemu błąd, więc ponowne łączenie na to czeka (najwyżej 10 s).
     */
    public static void release(final MediaPlayer mp, final Surface s, final int[] busy) {
        if (mp == null && s == null) return;
        final Runnable free = busy == null ? null : new Runnable() {
            private boolean done;
            @Override public void run() { if (!done) { done = true; busy[0]--; } }
        };
        if (busy != null) { busy[0]++; MAIN.postDelayed(free, 10_000); }
        MEDIA.execute(() -> {
            if (mp != null) {
                try { mp.setOnErrorListener(null); mp.setOnPreparedListener(null); mp.setOnVideoSizeChangedListener(null); mp.setOnInfoListener(null); } catch (Exception ignored) { }
                try { mp.reset(); } catch (Exception ignored) { }
                try { mp.release(); } catch (Exception ignored) { }
            }
            if (s != null) { try { s.release(); } catch (Exception ignored) { } }
            if (free != null) MAIN.post(free);
        });
    }

    /** Licznik aktywnych odtwarzaczy (pełny ekran / PiP) – gdy > 0, miniatury z RTSP czekają. */
    public static volatile int activePlayers;
}

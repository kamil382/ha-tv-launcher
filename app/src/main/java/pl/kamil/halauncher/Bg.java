package pl.kamil.halauncher;

import android.media.MediaPlayer;
import android.view.Surface;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Wątki tła. Zwalnianie odtwarzaczy NIGDY w głównym wątku – na TV potrafi trwać sekundy (ANR). */
public final class Bg {
    private Bg() { }

    public static final ExecutorService MEDIA = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "media-release");
        t.setDaemon(true);
        return t;
    });

    public static void release(final MediaPlayer mp, final Surface s) {
        if (mp == null && s == null) return;
        MEDIA.execute(() -> {
            if (mp != null) {
                try { mp.setOnErrorListener(null); mp.setOnPreparedListener(null); mp.setOnVideoSizeChangedListener(null); } catch (Exception ignored) { }
                try { mp.reset(); } catch (Exception ignored) { }
                try { mp.release(); } catch (Exception ignored) { }
            }
            if (s != null) { try { s.release(); } catch (Exception ignored) { } }
        });
    }

    /** Licznik aktywnych odtwarzaczy (pełny ekran / PiP) – gdy > 0, miniatury z RTSP czekają. */
    public static volatile int activePlayers;
}

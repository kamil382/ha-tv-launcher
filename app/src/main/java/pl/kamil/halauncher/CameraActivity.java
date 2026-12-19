package pl.kamil.halauncher;

import android.app.Activity;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.VideoView;

/**
 * Pełny ekran kamery: obraz na żywo (HLS z HA / go2rtc albo bezpośredni RTSP) dekodowany sprzętowo
 * przez wbudowany odtwarzacz Androida. Gdy strumień nie ruszy – zrzuty JPEG co sekundę.
 */
public class CameraActivity extends Activity {
    private final Handler h = new Handler(Looper.getMainLooper());
    private VideoView video;
    private ImageView img;
    private TextView info;
    private CamSrc cam;
    private boolean prepared, snapshotMode, triedDirect;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            String u = cam.thumbUrl(App.I.cfg);
            if (u != null) App.I.ha.fetchImage(u, cam.thumbNeedsAuth(),
                    getResources().getDisplayMetrics().widthPixels, b -> { img.setImageBitmap(b); info.setVisibility(View.GONE); });
            h.postDelayed(this, 1000);
        }
    };

    private final Runnable timeout = () -> { if (!prepared) fallback(); };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String src = getIntent().getStringExtra("src");
        if (src == null) { finish(); return; }
        cam = new CamSrc(getIntent().getStringExtra("label"), src);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        video = new VideoView(this);
        root.addView(video, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        img.setVisibility(View.GONE);
        root.addView(img, new FrameLayout.LayoutParams(-1, -1));

        String name = cam.label != null ? cam.label : App.I.ha.name(cam.src);
        TextView label = Ui.text(this, name, 18, Color.WHITE, true);
        label.setShadowLayer(6, 0, 0, Color.BLACK);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        lp.setMargins(Ui.dp(this, 24), Ui.dp(this, 16), 0, 0);
        root.addView(label, lp);

        info = Ui.text(this, "Łączenie z obrazem na żywo…", 16, 0xFFB0BEC5, false);
        root.addView(info, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        setContentView(root);

        video.setOnPreparedListener(mp -> {
            prepared = true;
            mp.setVolume(0f, 0f);
            info.setVisibility(View.GONE);
        });
        video.setOnErrorListener((mp, what, extra) -> { fallback(); return true; });
    }

    @Override
    protected void onResume() {
        super.onResume();
        prepared = false;
        snapshotMode = false;
        triedDirect = false;
        start();
    }

    @Override
    protected void onPause() {
        super.onPause();
        h.removeCallbacksAndMessages(null);
        video.stopPlayback();
    }

    private void start() {
        if (cam.type == CamSrc.HA) {
            App.I.ha.requestStream(cam.src, (res, err) -> {
                String path = res != null ? res.optString("url", "") : "";
                if (path.isEmpty()) fallback();
                else play(path.startsWith("http") ? path : App.I.cfg.url() + path);
            });
        } else {
            String u = cam.liveUrl(App.I.cfg);
            if (u == null) fallback(); else play(u);
        }
    }

    private void play(String url) {
        if (isFinishing()) return;
        prepared = false;
        video.setVisibility(View.VISIBLE);
        video.setVideoURI(Uri.parse(url));
        video.start();
        h.removeCallbacks(timeout);
        h.postDelayed(timeout, 15000);
    }

    private void fallback() {
        if (snapshotMode || isFinishing()) return;
        h.removeCallbacks(timeout);
        video.stopPlayback();
        // RTSP przez go2rtc nie ruszył – spróbuj bezpośrednio
        if (cam.type == CamSrc.RTSP && !triedDirect && !App.I.cfg.go2rtc().isEmpty()) {
            triedDirect = true;
            play(cam.src);
            return;
        }
        snapshotMode = true;
        video.setVisibility(View.GONE);
        img.setVisibility(View.VISIBLE);
        if (cam.thumbUrl(App.I.cfg) != null) {
            info.setText("Brak obrazu na żywo – pokazuję zdjęcia co 1 s");
            h.post(tick);
        } else {
            info.setText("Nie udało się otworzyć strumienia");
        }
    }
}

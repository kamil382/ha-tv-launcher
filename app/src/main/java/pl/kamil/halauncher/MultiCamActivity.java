package pl.kamil.halauncher;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import android.widget.FrameLayout;

import java.util.ArrayList;
import java.util.List;

/** Wszystkie kamery naraz – siatka dopasowana do liczby kamer, okienka 16:9. OK = pełny ekran kamery. */
public class MultiCamActivity extends Activity {
    private final List<CamView> views = new ArrayList<>();
    private final Handler h = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        List<CamSrc> cams = App.I.cfg.cameras();
        if (cams.isEmpty()) { finish(); return; }
        if (cams.size() > 16) cams = cams.subList(0, 16);
        int n = cams.size();
        int cols = n <= 1 ? 1 : n <= 4 ? 2 : n <= 9 ? 3 : 4;
        int rows = (n + cols - 1) / cols;

        DisplayMetrics dm = getResources().getDisplayMetrics();
        int W = dm.widthPixels, H = dm.heightPixels, gap = Ui.dp(this, 8);
        int cellW = Math.min((W - gap * (cols + 1)) / cols, (int) (((H - gap * (rows + 1)) / (double) rows) * 16 / 9));
        int cellH = cellW * 9 / 16;
        int gridW = cols * cellW + (cols - 1) * gap, gridH = rows * cellH + (rows - 1) * gap;
        int x0 = (W - gridW) / 2, y0 = (H - gridH) / 2;

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.setClipChildren(false);
        for (int i = 0; i < n; i++) {
            final CamSrc cam = cams.get(i);
            int r = i / cols, col = i % cols;
            // ostatni, niepełny rząd – wyśrodkuj
            int inRow = (r == rows - 1) ? n - r * cols : cols;
            int rowX0 = x0 + (gridW - (inRow * cellW + (inRow - 1) * gap)) / 2;
            CamView v = new CamView(this, cam);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(cellW, cellH);
            lp.leftMargin = rowX0 + col * (cellW + gap);
            lp.topMargin = y0 + r * (cellH + gap);
            root.addView(v, lp);
            v.setOnClickListener(x -> startActivity(new Intent(this, CameraActivity.class)
                    .putExtra("src", cam.src).putExtra("label", cam.label)));
            views.add(v);
        }
        setContentView(root);
        views.get(0).requestFocus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (App.I.cfg.keepOnCamera()) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // start po kolei, żeby nie zadławić odtwarzacza TV
        for (int i = 0; i < views.size(); i++) {
            final CamView v = views.get(i);
            h.postDelayed(v::start, 700L * i);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        h.removeCallbacksAndMessages(null);
        for (CamView v : views) v.stop();
    }
}

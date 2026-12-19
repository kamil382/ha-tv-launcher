package pl.kamil.halauncher;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

/** Pełny ekran kamery – odświeżanie zrzutu co sekundę, wyjście przyciskiem Wstecz. */
public class CameraActivity extends Activity {
    private final Handler h = new Handler(Looper.getMainLooper());
    private ImageView img;
    private String id;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            App.I.ha.fetchCamera(id, getResources().getDisplayMetrics().widthPixels, b -> img.setImageBitmap(b));
            h.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        id = getIntent().getStringExtra("id");
        if (id == null) { finish(); return; }
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        root.addView(img, new FrameLayout.LayoutParams(-1, -1));
        TextView label = Ui.text(this, App.I.ha.name(id), 18, Color.WHITE, true);
        label.setShadowLayer(6, 0, 0, Color.BLACK);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        lp.setMargins(Ui.dp(this, 24), Ui.dp(this, 16), 0, 0);
        root.addView(label, lp);
        setContentView(root);
    }

    @Override protected void onResume() { super.onResume(); h.post(tick); }
    @Override protected void onPause() { super.onPause(); h.removeCallbacks(tick); }
}

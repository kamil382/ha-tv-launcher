package pl.kamil.halauncher;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.Set;

/** Wybór kamer do wspólnego oglądania z dźwiękiem. Wybór jest pamiętany, więc następnym razem wystarczy „Otwórz”. */
public class PickCamsActivity extends Activity {
    private static final int BLUE = 0xFF41BDF5, COLS = 4;

    private Set<String> picked;
    private TextView open;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        final List<CamSrc> cams = App.I.cfg.cameras();
        if (cams.isEmpty()) { finish(); return; }
        picked = new java.util.LinkedHashSet<>();
        for (CamSrc c : App.I.cfg.pickedCameras()) picked.add(c.src);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0F141B);
        root.setPadding(dp(40), dp(24), dp(40), 0);
        Ui.noClip(root);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        Ui.noClip(top);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(Ui.text(this, "Wybierz kamery", 26, Color.WHITE, true));
        texts.addView(Ui.text(this, "OK – zaznacz lub odznacz. Otworzą się razem, z dźwiękiem.", 14, 0xFF8B98A5, false));
        top.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        final TextView clear = button("Wyczyść", 0xFF1E2A36);
        open = button("", 0xFF1F6F96);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
        clp.setMargins(0, 0, dp(16), 0);
        top.addView(clear, clp);
        top.addView(open);
        root.addView(top);

        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setPadding(dp(12), dp(24), dp(12), dp(32));
        Ui.noClip(grid);
        int gap = dp(14);
        int w = (getResources().getDisplayMetrics().widthPixels - dp(80) - dp(24) - gap * (COLS - 1)) / COLS;
        final View[] cards = new View[cams.size()];
        LinearLayout row = null;
        for (int i = 0; i < cams.size(); i++) {
            if (i % COLS == 0) {
                row = new LinearLayout(this);
                Ui.noClip(row);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
                rlp.setMargins(0, 0, 0, gap);
                grid.addView(row, rlp);
            }
            cards[i] = card(cams.get(i));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, w * 9 / 16);
            if (i % COLS < COLS - 1) lp.setMargins(0, 0, gap, 0);
            row.addView(cards[i], lp);
        }
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.setFocusable(false);
        sv.addView(grid);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);

        clear.setOnClickListener(v -> {
            picked.clear();
            for (View c : cards) ((Runnable) c.getTag()).run();
            changed();
            cards[0].requestFocus();
        });
        open.setOnClickListener(v -> {
            if (picked.isEmpty()) { Toast.makeText(this, "Najpierw zaznacz kamery", Toast.LENGTH_SHORT).show(); return; }
            startActivity(new Intent(this, MultiCamActivity.class).putExtra("picked", true));
        });
        showCount();
        (picked.isEmpty() ? cards[0] : open).requestFocus();
    }

    /** Miniatura z nazwą i znaczkiem wyboru; w tagu – odświeżenie wyglądu. */
    private View card(final CamSrc cam) {
        FrameLayout f = new FrameLayout(this);
        final GradientDrawable bg = Ui.rounded(this, 0xFF1A222C, 12);
        f.setPadding(dp(4), dp(4), dp(4), dp(4));
        f.setBackground(bg);
        f.setFocusable(true);
        f.setClickable(true);

        final ImageView iv = new ImageView(this);
        iv.setImageResource(R.drawable.mdi_cctv);
        iv.setColorFilter(0xFF4A5866);
        iv.setPadding(dp(30), dp(30), dp(30), dp(30));
        iv.setBackground(Ui.rounded(this, 0xFF1A222C, 9));
        iv.setClipToOutline(true);
        f.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        String u = cam.thumbUrl(App.I.cfg);
        if (u != null) App.I.ha.fetchImage(u, cam.thumbNeedsAuth(), dp(260), b -> {
            iv.clearColorFilter();
            iv.setPadding(0, 0, 0, 0);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setImageBitmap(b);
        });
        TextView name = Ui.text(this, cam.displayName(), 14, Color.WHITE, true);
        name.setShadowLayer(5, 0, 0, Color.BLACK);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        name.setPadding(dp(8), 0, dp(8), dp(5));
        f.addView(name, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START));
        final TextView check = Ui.text(this, "", 16, Color.WHITE, true);
        check.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.TOP | Gravity.END);
        clp.setMargins(0, dp(6), dp(6), 0);
        f.addView(check, clp);

        final Runnable look = () -> {
            boolean on = picked.contains(cam.src);
            check.setText(on ? "\u2713" : "");
            GradientDrawable cb = Ui.rounded(this, on ? BLUE : 0x99000000, 14);
            cb.setStroke(dp(2), on ? BLUE : 0xCCFFFFFF);
            check.setBackground(cb);
            boolean has = f.isFocused();
            bg.setStroke(has || on ? dp(4) : 0, has ? Color.WHITE : BLUE);
        };
        f.setTag(look);
        look.run();
        f.setOnFocusChangeListener((v, has) -> {
            look.run();
            v.animate().scaleX(has ? 1.06f : 1f).scaleY(has ? 1.06f : 1f).setDuration(120).start();
            v.setElevation(has ? dp(8) : 0);
        });
        f.setOnClickListener(v -> {
            if (!picked.remove(cam.src)) {
                if (picked.size() >= MultiCamActivity.MAX) {
                    Toast.makeText(this, "Najwyżej " + MultiCamActivity.MAX + " kamer naraz", Toast.LENGTH_SHORT).show();
                    return;
                }
                picked.add(cam.src);
            }
            look.run();
            changed();
        });
        return f;
    }

    private void changed() {
        App.I.cfg.setPickedCameras(picked);
        showCount();
    }

    private void showCount() {
        open.setText(picked.isEmpty() ? "Otwórz" : "\u25B6  Otwórz (" + picked.size() + ")");
        open.setAlpha(picked.isEmpty() ? 0.5f : 1f);
    }

    private TextView button(String s, int color) {
        TextView t = Ui.text(this, s, 17, Color.WHITE, true);
        t.setPadding(dp(22), dp(12), dp(22), dp(12));
        Ui.focusable(t, Ui.rounded(this, color, 12));
        return t;
    }

    private int dp(float v) { return Ui.dp(this, v); }
}

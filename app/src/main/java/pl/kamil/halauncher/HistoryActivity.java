package pl.kamil.halauncher;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/** Historia encji z Home Assistant: wykres (liczby) albo oś czasu (wł./wył., tekst). */
public class HistoryActivity extends Activity {
    private static final int BG = 0xFF0F151B, GREY = 0xFF8B98A5;

    private String id;
    private int hours = 24;
    private TextView title, sub, stats;
    private Chart chart;
    private LinearLayout changes, rangeBox;

    static class Pt { long t; String s; double v = Double.NaN; }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        id = getIntent().getStringExtra("id");
        if (id == null) { finish(); return; }

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setBackgroundColor(BG);
        col.setPadding(dp(56), dp(28), dp(56), dp(24));

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout ht = new LinearLayout(this);
        ht.setOrientation(LinearLayout.VERTICAL);
        title = Ui.text(this, App.I.ha.name(id), 28, Color.WHITE, true);
        sub = Ui.text(this, id, 14, GREY, false);
        ht.addView(title);
        ht.addView(sub);
        head.addView(ht, new LinearLayout.LayoutParams(0, -2, 1f));
        rangeBox = new LinearLayout(this);
        rangeBox.setClipChildren(false);
        addRange("6 h", 6);
        addRange("24 h", 24);
        addRange("7 dni", 24 * 7);
        head.addView(rangeBox);
        col.addView(head);

        stats = Ui.text(this, "Wczytywanie historii…", 15, 0xFFCFD8E0, false);
        stats.setPadding(0, dp(14), 0, dp(10));
        col.addView(stats);

        chart = new Chart(this);
        col.addView(chart, new LinearLayout.LayoutParams(-1, 0, 1f));

        changes = new LinearLayout(this);
        changes.setOrientation(LinearLayout.HORIZONTAL);
        changes.setPadding(0, dp(12), 0, 0);
        col.addView(changes);

        setContentView(col);
        load();
    }

    private void addRange(String label, final int h) {
        TextView b = Ui.text(this, label, 15, Color.WHITE, true);
        b.setPadding(dp(18), dp(8), dp(18), dp(8));
        Ui.focusable(b, Ui.rounded(this, h == hours ? 0xFF2F6E9A : 0xFF23384A, 10));
        b.setOnClickListener(v -> { hours = h; refreshRangeColors(); load(); });
        b.setTag(h);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMargins(dp(10), 0, 0, 0);
        rangeBox.addView(b, lp);
        if (h == hours) b.post(b::requestFocus);
    }

    private void refreshRangeColors() {
        for (int i = 0; i < rangeBox.getChildCount(); i++) {
            View v = rangeBox.getChildAt(i);
            ((android.graphics.drawable.GradientDrawable) v.getBackground())
                    .setColor(((Integer) v.getTag()) == hours ? 0xFF2F6E9A : 0xFF23384A);
        }
    }

    private void load() {
        stats.setText("Wczytywanie historii…");
        final int h = hours;
        new Thread(() -> {
            final List<Pt> pts = fetch(h);
            runOnUiThread(() -> { if (h == hours) show(pts); });
        }, "history").start();
    }

    private List<Pt> fetch(int h) {
        List<Pt> out = new ArrayList<>();
        long end = System.currentTimeMillis(), start = end - h * 3600_000L;
        JSONArray arr = App.I.ha.fetchHistory(id, iso(start), iso(end));
        if (arr == null || arr.length() == 0) return out;
        JSONArray list = arr.optJSONArray(0);
        if (list == null) return out;
        for (int i = 0; i < list.length(); i++) {
            JSONObject o = list.optJSONObject(i);
            if (o == null) continue;
            Pt p = new Pt();
            p.s = o.optString("state");
            p.t = Math.max(start, parse(o.optString("last_changed", o.optString("last_updated"))));
            try { p.v = Double.parseDouble(p.s); } catch (Exception ignored) { }
            out.add(p);
        }
        return out;
    }

    private void show(List<Pt> pts) {
        JSONObject a = App.I.ha.attrs(id);
        String unit = a.optString("unit_of_measurement", "");
        int numeric = 0;
        for (Pt p : pts) if (!Double.isNaN(p.v)) numeric++;
        boolean isNum = !pts.isEmpty() && numeric >= pts.size() * 0.7;
        long end = System.currentTimeMillis(), start = end - hours * 3600_000L;
        chart.set(pts, isNum, start, end, unit, Ui.sensorColor(id, App.I.ha.state(id), a), hours);
        changes.removeAllViews();
        if (pts.isEmpty()) { stats.setText("Brak historii w tym okresie (albo encja nie jest zapisywana w HA)."); return; }

        String cur = Ui.stateText(id, App.I.ha.state(id), a);
        if (isNum) {
            double min = Double.MAX_VALUE, max = -Double.MAX_VALUE, sum = 0, wsum = 0;
            for (int i = 0; i < pts.size(); i++) {
                Pt p = pts.get(i);
                if (Double.isNaN(p.v)) continue;
                long next = i + 1 < pts.size() ? pts.get(i + 1).t : end;
                double w = Math.max(1, next - p.t);
                min = Math.min(min, p.v); max = Math.max(max, p.v);
                sum += p.v * w; wsum += w;
            }
            stats.setText("Teraz: " + cur + "     min " + fmt(min) + " " + unit + "     średnio " + fmt(sum / wsum) + " " + unit
                    + "     max " + fmt(max) + " " + unit);
        } else {
            // czas w stanie „włączone” + ostatnie zmiany
            long onMs = 0;
            for (int i = 0; i < pts.size(); i++) {
                long next = i + 1 < pts.size() ? pts.get(i + 1).t : end;
                if (Ui.isOn(pts.get(i).s)) onMs += next - pts.get(i).t;
            }
            stats.setText("Teraz: " + cur + "     włączone łącznie: " + UsageTracker.fmt(onMs) + "     zmian: " + pts.size());
            SimpleDateFormat f = new SimpleDateFormat(hours > 24 ? "dd.MM HH:mm" : "HH:mm", Locale.getDefault());
            int shown = 0;
            for (int i = pts.size() - 1; i >= 0 && shown < 6; i--, shown++) {
                Pt p = pts.get(i);
                TextView t = Ui.text(this, f.format(new Date(p.t)) + "  " + Ui.stateText(id, p.s, a), 14, Color.WHITE, false);
                t.setPadding(dp(12), dp(6), dp(12), dp(6));
                t.setBackground(Ui.rounded(this, Ui.isOn(p.s) ? 0xFF5A4716 : 0xFF23303C, 8));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                lp.setMargins(0, 0, dp(8), 0);
                changes.addView(t, lp);
            }
        }
    }

    private static String fmt(double v) {
        return Math.abs(v) >= 100 ? String.valueOf(Math.round(v)) : String.format(Locale.US, "%.1f", v);
    }

    private static String iso(long ms) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'+00:00'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(ms));
    }

    /** „2026-12-20T14:12:03.123+00:00” → ms. */
    static long parse(String s) {
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US);
            f.setTimeZone(TimeZone.getTimeZone("UTC"));
            long t = f.parse(s.substring(0, 19)).getTime();
            int k = Math.max(s.lastIndexOf('+'), s.lastIndexOf('-'));
            if (k > 18 && s.length() >= k + 6) {
                int sign = s.charAt(k) == '-' ? -1 : 1;
                int hh = Integer.parseInt(s.substring(k + 1, k + 3)), mm = Integer.parseInt(s.substring(k + 4, k + 6));
                t -= sign * (hh * 3600_000L + mm * 60_000L);
            }
            return t;
        } catch (Exception e) {
            return System.currentTimeMillis();
        }
    }

    private int dp(float v) { return Ui.dp(this, v); }

    // ================= wykres =================

    static class Chart extends View {
        private List<Pt> pts = new ArrayList<>();
        private boolean num;
        private long start, end;
        private String unit = "";
        private int color = 0xFF41BDF5, hours = 24;
        private final Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG),
                fill = new Paint(Paint.ANTI_ALIAS_FLAG), txt = new Paint(Paint.ANTI_ALIAS_FLAG), seg = new Paint();

        Chart(Context c) {
            super(c);
            grid.setColor(0x22FFFFFF);
            grid.setStrokeWidth(Ui.dp(c, 1));
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(Ui.dp(c, 3));
            line.setStrokeJoin(Paint.Join.ROUND);
            txt.setColor(0xFF8B98A5);
            txt.setTextSize(Ui.dp(c, 13));
        }

        void set(List<Pt> p, boolean isNum, long s, long e, String u, int col, int h) {
            pts = p; num = isNum; start = s; end = e; unit = u; color = col; hours = h;
            invalidate();
        }

        private float x(long t, float L, float R) { return L + (R - L) * (t - start) / (float) Math.max(1, end - start); }

        @Override protected void onDraw(Canvas c) {
            float W = getWidth(), H = getHeight();
            float L = Ui.dp(getContext(), 64), R = W - Ui.dp(getContext(), 8), T = Ui.dp(getContext(), 8), B = H - Ui.dp(getContext(), 28);
            // oś czasu – etykiety
            SimpleDateFormat f = new SimpleDateFormat(hours > 24 ? "EEE dd.MM" : "HH:mm", new Locale("pl", "PL"));
            int ticks = hours > 24 ? 7 : 6;
            for (int i = 0; i <= ticks; i++) {
                long t = start + (end - start) * i / ticks;
                float xx = x(t, L, R);
                c.drawLine(xx, T, xx, B, grid);
                String lab = f.format(new Date(t));
                float tw = txt.measureText(lab);
                c.drawText(lab, Math.max(L, Math.min(R - tw, xx - tw / 2)), H - Ui.dp(getContext(), 6), txt);
            }
            if (pts.isEmpty()) return;

            if (num) {
                double min = Double.MAX_VALUE, max = -Double.MAX_VALUE;
                for (Pt p : pts) if (!Double.isNaN(p.v)) { min = Math.min(min, p.v); max = Math.max(max, p.v); }
                if (max - min < 1e-9) { max += 1; min -= 1; }
                double pad = (max - min) * 0.08; min -= pad; max += pad;
                for (int i = 0; i <= 4; i++) {
                    float yy = T + (B - T) * i / 4f;
                    c.drawLine(L, yy, R, yy, grid);
                    double val = max - (max - min) * i / 4.0;
                    c.drawText(HistoryActivity.fmt(val) + (i == 0 ? " " + unit : ""), 0, yy + Ui.dp(getContext(), 5), txt);
                }
                Path path = new Path(), area = new Path();
                boolean first = true;
                float lastX = L, lastY = B;
                for (int i = 0; i < pts.size(); i++) {
                    Pt p = pts.get(i);
                    if (Double.isNaN(p.v)) continue;
                    float xx = x(p.t, L, R), yy = (float) (B - (B - T) * (p.v - min) / (max - min));
                    if (first) { path.moveTo(xx, yy); area.moveTo(xx, B); area.lineTo(xx, yy); first = false; }
                    else { path.lineTo(xx, yy); area.lineTo(xx, yy); }
                    lastX = xx; lastY = yy;
                }
                path.lineTo(R, lastY); area.lineTo(R, lastY); area.lineTo(R, B); area.close();
                fill.setShader(new LinearGradient(0, T, 0, B, (color & 0x00FFFFFF) | 0x66000000, color & 0x00FFFFFF, Shader.TileMode.CLAMP));
                c.drawPath(area, fill);
                line.setColor(color);
                c.drawPath(path, line);
            } else {
                // oś czasu stanów
                float top = T + (B - T) * 0.3f, bot = T + (B - T) * 0.7f;
                for (int i = 0; i < pts.size(); i++) {
                    Pt p = pts.get(i);
                    long nt = i + 1 < pts.size() ? pts.get(i + 1).t : end;
                    boolean on = Ui.isOn(p.s);
                    seg.setColor("unavailable".equals(p.s) ? 0xFF3A2A2E : on ? 0xFFFFC14D : 0xFF3A444E);
                    c.drawRect(x(p.t, L, R), top, Math.max(x(p.t, L, R) + 2, x(nt, L, R)), bot, seg);
                }
                txt.setColor(0xFFFFC14D);
                c.drawText("wł.", 0, top + Ui.dp(getContext(), 14), txt);
                txt.setColor(0xFF8B98A5);
                c.drawText("wył.", 0, bot - Ui.dp(getContext(), 4), txt);
            }
        }
    }
}

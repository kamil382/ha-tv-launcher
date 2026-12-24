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

    static class Pt {
        final long t; final String s; final double v;
        Pt(long t, String s, double v) { this.t = t; this.s = s; this.v = v; }
    }

    /**
     * Wynik zbierany w locie, w stałej pamięci: czujnik zmieniający się co sekundę daje przez 7 dni setki tysięcy
     * punktów, a na wykresie i tak mieści się kilkaset. W każdym odcinku czasu zostaje najniższy i najwyższy.
     */
    static class Hist {
        static final int BUCKETS = 500, MAX_CHANGES = 3000;
        final long start, end;
        final Pt[] lo = new Pt[BUCKETS], hi = new Pt[BUCKETS];
        final java.util.ArrayDeque<Pt> changes = new java.util.ArrayDeque<>();
        int total, numeric, nChanges;
        double min = Double.MAX_VALUE, max = -Double.MAX_VALUE, sum, wsum;
        long onMs;
        private Pt prev;

        Hist(long start, long end) { this.start = start; this.end = end; }

        void add(long t, String s) {
            double v;
            try { v = Double.parseDouble(s); if (Double.isInfinite(v)) v = Double.NaN; } catch (Exception e) { v = Double.NaN; }
            Pt p = new Pt(Math.max(start, t), s, v);
            closePrev(p.t);
            total++;
            if (!Double.isNaN(v)) {
                numeric++;
                min = Math.min(min, v); max = Math.max(max, v);
                put(p);
            }
            if (changes.isEmpty() || !changes.getLast().s.equals(s)) {
                nChanges++;
                changes.addLast(p);
                if (changes.size() > MAX_CHANGES) changes.removeFirst();
            }
            prev = p;
        }

        /** Godzina statystyk z HA: najniższa, średnia i najwyższa wartość. */
        void addStat(long t, double mean, double mn, double mx) {
            t = Math.max(start, t);
            total++; numeric++;
            min = Math.min(min, mn); max = Math.max(max, mx);
            sum += mean; wsum += 1;
            put(new Pt(t, "", mn)); put(new Pt(t + 1_800_000, "", mx));
        }

        private void put(Pt p) {
            int i = (int) Math.min(BUCKETS - 1, Math.max(0, (p.t - start) * BUCKETS / Math.max(1, end - start)));
            if (lo[i] == null || p.v < lo[i].v) lo[i] = p;
            if (hi[i] == null || p.v >= hi[i].v) hi[i] = p;
        }

        private void closePrev(long until) {
            if (prev == null) return;
            long d = Math.max(0, until - prev.t);
            if (!Double.isNaN(prev.v)) { double w = Math.max(1, d); sum += prev.v * w; wsum += w; }
            if (Ui.isOn(prev.s)) onMs += d;
        }

        void finish() { closePrev(end); prev = null; }

        boolean isNumber() { return total > 0 && numeric >= total * 0.7; }

        List<Pt> points() {
            if (!isNumber()) return new ArrayList<>(changes);
            List<Pt> out = new ArrayList<>();
            for (int i = 0; i < BUCKETS; i++) {
                Pt a = lo[i], b = hi[i];
                if (a == null) continue;
                if (a == b) { out.add(a); continue; }
                out.add(a.t <= b.t ? a : b);
                out.add(a.t <= b.t ? b : a);
            }
            return out;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        id = getIntent().getStringExtra("id");
        if (id == null) { finish(); return; }

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setBackgroundColor(BG);
        col.setPadding(dp(56), dp(28), dp(56), dp(24));
        Ui.noClip(col);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        Ui.noClip(head);
        LinearLayout ht = new LinearLayout(this);
        ht.setOrientation(LinearLayout.VERTICAL);
        title = Ui.text(this, App.I.ha.name(id), 28, Color.WHITE, true);
        sub = Ui.text(this, id, 14, GREY, false);
        ht.addView(title);
        ht.addView(sub);
        head.addView(ht, new LinearLayout.LayoutParams(0, -2, 1f));
        rangeBox = new LinearLayout(this);
        Ui.noClip(rangeBox);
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
            Hist x;
            try { x = fetch(h); } catch (Throwable e) { x = null; } // także brak pamięci na słabym TV
            final Hist hist = x;
            runOnUiThread(() -> { if (h == hours && !isFinishing()) show(hist); });
        }, "history").start();
    }

    private Hist fetch(int h) throws Exception {
        long end = System.currentTimeMillis(), start = end - h * 3600_000L;
        Hist x = new Hist(start, end);
        // tydzień: gotowe statystyki godzinowe z HA, jeśli ten czujnik je ma
        if (h > 24 && statistics(x, start)) return x;
        okhttp3.Response resp = App.I.ha.openHistory(id, iso(start), iso(end));
        if (resp == null) return null;
        try (android.util.JsonReader r = new android.util.JsonReader(resp.body().charStream())) {
            r.beginArray();
            if (r.hasNext()) {
                r.beginArray();
                while (r.hasNext()) {
                    String state = null, changed = null, updated = null;
                    r.beginObject();
                    while (r.hasNext()) {
                        String n = r.nextName();
                        if (r.peek() != android.util.JsonToken.STRING) r.skipValue();
                        else if (n.equals("state")) state = r.nextString();
                        else if (n.equals("last_changed")) changed = r.nextString();
                        else if (n.equals("last_updated")) updated = r.nextString();
                        else r.skipValue();
                    }
                    r.endObject();
                    if (state != null) x.add(parse(changed != null ? changed : updated), state);
                }
            }
        }
        x.finish();
        return x;
    }

    private boolean statistics(Hist x, long start) throws InterruptedException {
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        final JSONObject[] res = new JSONObject[1];
        App.I.ha.requestStatistics(id, iso(start), (r, err) -> { res[0] = r; done.countDown(); });
        done.await(25, java.util.concurrent.TimeUnit.SECONDS);
        JSONArray a = res[0] == null ? null : res[0].optJSONArray(id);
        if (a == null) return false;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null || o.isNull("mean")) continue; // liczniki (suma) nie mają średniej – wtedy zwykła historia
            long t = o.opt("start") instanceof Number ? o.optLong("start") : parse(o.optString("start"));
            double m = o.optDouble("mean");
            x.addStat(t, m, o.optDouble("min", m), o.optDouble("max", m));
        }
        return x.total > 1;
    }

    private void show(Hist x) {
        JSONObject a = App.I.ha.attrs(id);
        String unit = a.optString("unit_of_measurement", "");
        changes.removeAllViews();
        long end = System.currentTimeMillis();
        if (x == null) {
            chart.set(new ArrayList<>(), false, end - hours * 3600_000L, end, unit, GREY, hours);
            stats.setText("Nie udało się pobrać historii z Home Assistant.");
            return;
        }
        List<Pt> pts = x.points();
        boolean isNum = x.isNumber();
        chart.set(pts, isNum, x.start, x.end, unit, Ui.sensorColor(id, App.I.ha.state(id), a), hours);
        if (pts.isEmpty()) { stats.setText("Brak historii w tym okresie (albo encja nie jest zapisywana w HA)."); return; }

        String cur = Ui.stateText(id, App.I.ha.state(id), a);
        if (isNum) {
            stats.setText("Teraz: " + cur + "     min " + fmt(x.min) + " " + unit + "     średnio " + fmt(x.sum / x.wsum) + " " + unit
                    + "     max " + fmt(x.max) + " " + unit);
        } else {
            // czas w stanie „włączone” + ostatnie zmiany
            stats.setText("Teraz: " + cur + "     włączone łącznie: " + UsageTracker.fmt(x.onMs) + "     zmian: " + Math.max(0, x.nChanges - 1));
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

    /** „2026-12-20T14:12:03.123+00:00” → ms. Ręcznie, bo SimpleDateFormat przy tysiącach punktów trwa sekundy. */
    static long parse(String s) {
        try {
            int y = num(s, 0, 4), mo = num(s, 5, 7), d = num(s, 8, 10);
            long yy = mo <= 2 ? y - 1 : y, era = yy / 400, yoe = yy - era * 400;
            long doy = (153L * (mo + (mo > 2 ? -3 : 9)) + 2) / 5 + d - 1;
            long days = era * 146097 + yoe * 365 + yoe / 4 - yoe / 100 + doy - 719468;
            long t = ((days * 24 + num(s, 11, 13)) * 60 + num(s, 14, 16)) * 60_000 + num(s, 17, 19) * 1000L;
            int k = Math.max(s.lastIndexOf('+'), s.lastIndexOf('-'));
            if (k > 18 && s.length() >= k + 6)
                t -= (s.charAt(k) == '-' ? -1 : 1) * (num(s, k + 1, k + 3) * 60L + num(s, k + 4, k + 6)) * 60_000;
            return t;
        } catch (Exception e) {
            return System.currentTimeMillis();
        }
    }

    private static int num(String s, int a, int b) {
        int n = 0;
        for (int i = a; i < b; i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') throw new NumberFormatException(s);
            n = n * 10 + c - '0';
        }
        return n;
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

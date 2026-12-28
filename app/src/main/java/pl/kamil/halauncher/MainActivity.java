package pl.kamil.halauncher;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.view.TextureView;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class MainActivity extends Activity implements HaClient.Listener, App.ConfigListener {

    private static final int BG = 0xFF0F151B, CARD = 0xFF1E2934, GREY = 0xFF8B98A5;

    private final Handler h = new Handler(Looper.getMainLooper());
    private HaClient ha;

    private TextView clock, date, status, hint, weather, foot;
    private NetBadge net;
    private ScrollView scroll;
    private long weatherAt;
    private int weatherVersionShown = -1;
    private LinearLayout sensorsRow, tilesRow, camsRow, notifyBox;
    private View tilesSection, camsSection, appsSection;
    private LinearLayout mainCol;
    private View hintAnchor;
    private int layoutShown = -1;
    private int listsShown = Config.listsVersion;
    private GridLayout appsGrid;

    private final Map<String, Tile> tiles = new HashMap<>();
    private final Map<String, Chip> sensors = new HashMap<>();
    private static class Chip { ImageView icon; TextView name, value; GradientDrawable bg; String shown; }
    private final Map<CamSrc, ImageView> cams = new HashMap<>();
    private final Map<CamSrc, TextView> camLabels = new HashMap<>();
    private final RtspGrabber grabber = new RtspGrabber();
    private int appsVersionShown = -1;

    private static class Tile { GradientDrawable bg; TextView name, state; ImageView icon; String shown; }

    private final Runnable clockTick = new Runnable() {
        @Override public void run() {
            Date d = new Date();
            clock.setText(new SimpleDateFormat("HH:mm", Locale.getDefault()).format(d));
            date.setText(new SimpleDateFormat("EEEE, d MMMM", new Locale("pl", "PL")).format(d));
            if (System.currentTimeMillis() - weatherAt > 15 * 60_000 || weatherVersionShown != Config.weatherVersion)
                refreshWeather();
            net.refresh();
            // równo z pełną minutą, a między nimi co 10 s
            h.postDelayed(this, Math.min(10_000, 60_000 - System.currentTimeMillis() % 60_000 + 20));
        }
    };

    private int camTicks;
    private final Runnable camTick = new Runnable() {
        @Override public void run() {
            final String g = App.I.cfg.go2rtc();
            boolean ensure = !g.isEmpty() && camTicks++ % 12 == 0; // co minutę: go2rtc mógł się uruchomić ponownie
            for (Map.Entry<CamSrc, ImageView> e : cams.entrySet()) {
                if (ensure && e.getKey().type == CamSrc.RTSP) ha.go2rtcEnsure(g, e.getKey().src, () -> { });
                final ImageView iv = e.getValue();
                CamSrc c = e.getKey();
                ha.fetchImage(c.thumbUrl(App.I.cfg), c.thumbNeedsAuth(), Ui.dp(MainActivity.this, 320), iv::setImageBitmap);
            }
            if (!cams.isEmpty()) h.postDelayed(this, 5000);
        }
    };

    private final Runnable hideNotify = () -> notifyBox.setVisibility(View.GONE);

    private final BroadcastReceiver pkgReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            AppList.clearIcons(i.getData() != null ? i.getData().getSchemeSpecificPart() : null);
            loadApps();
        }
    };

    // ======================================================================

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ha = App.I.ha;
        App.startService(this);
        setContentView(buildUi());
        rebuildHa();
        loadApps();
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addAction(Intent.ACTION_PACKAGE_CHANGED);
        f.addDataScheme("package");
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(pkgReceiver, f, Context.RECEIVER_EXPORTED);
        else registerReceiver(pkgReceiver, f);
        // ciche sprawdzenie aktualizacji – oznaczenie na kafelku Ustawień
        Updater.check((r, err) -> { if (r != null && r.code > Updater.currentCode(this)) loadApps(); });
    }

    @Override
    protected void onDestroy() {
        try { unregisterReceiver(pkgReceiver); } catch (Exception ignored) { }
        super.onDestroy();
    }

    /** Home, gdy launcher już jest na ekranie → wróć na górę. */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (!hasWindowFocus() || !intent.hasCategory(Intent.CATEGORY_HOME)) return;
        focusTop();
    }

    /** Zaznacza pierwszy kafelek (gdy Dom jest u góry) albo pierwszy element i przewija na górę. */
    private void focusTop() {
        ArrayList<View> f = mainCol.getFocusables(View.FOCUS_DOWN);
        boolean domTop = tilesRow.getChildCount() > 0 && "dom".equals(App.I.cfg.sections().get(0));
        View first = domTop ? tilesRow.getChildAt(0) : f.isEmpty() ? null : f.get(0);
        if (first == null) return;
        first.requestFocus();
        scroll.post(() -> scroll.smoothScrollTo(0, 0));
    }

    @Override
    protected void onResume() {
        super.onResume();
        App.uiVisible = true;
        ha.addListener(this);
        App.I.addCfgListener(this);
        ha.ensureConnected();
        onStatus(ha.status, ha.connected);
        onStates();
        h.removeCallbacks(clockTick);
        h.removeCallbacks(camTick);
        h.post(clockTick);
        h.post(camTick);
        grabber.start();
        if (appsVersionShown != Config.appsVersion) loadApps();
        if (layoutShown != Config.layoutVersion) applySectionOrder();
        if (listsShown != Config.listsVersion) { listsShown = Config.listsVersion; rebuildHa(); }
        showPicked();
        applyKeepScreen();
        h.post(() -> { if (getCurrentFocus() == null) focusTop(); });
    }

    @Override
    protected void onPause() {
        super.onPause();
        App.uiVisible = false;
        ha.removeListener(this);
        App.I.removeCfgListener(this);
        h.removeCallbacks(clockTick);
        h.removeCallbacks(camTick);
        grabber.stop();
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        // launcher – Wstecz tylko zamyka okienka kamer
        PipManager.closeAll();
    }

    // ======================================================================
    // Budowa interfejsu (bez XML, bez bibliotek)

    private View buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(BG);

        ScrollView sv = new ScrollView(this);
        scroll = sv;
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        sv.setFocusable(false); // samo przewijanie nie może przejąć zaznaczenia
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(48), dp(28), dp(48), dp(28));
        Ui.noClip(col);
        sv.addView(col);
        root.addView(sv, new FrameLayout.LayoutParams(-1, -1));

        // nagłówek
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        clock = Ui.text(this, "", 44, Color.WHITE, true);
        date = Ui.text(this, "", 18, GREY, false);
        date.setPadding(dp(18), 0, 0, 0);
        status = Ui.text(this, "", 14, GREY, false);
        status.setPadding(dp(16), 0, 0, 0);
        status.setMaxWidth(dp(260)); // długi komunikat o błędzie zawija się, zamiast wchodzić na pogodę
        status.setGravity(Gravity.END);
        header.addView(clock);
        header.addView(date);
        weather = Ui.text(this, "", 20, Color.WHITE, false);
        weather.setPadding(dp(32), 0, 0, 0);
        weather.setSingleLine(true);
        weather.setEllipsize(TextUtils.TruncateAt.END);
        // pogoda bierze resztę miejsca (i w razie czego się skraca), stan HA i sieci widać zawsze
        header.addView(weather, new LinearLayout.LayoutParams(0, -2, 1f));
        header.addView(status);
        net = new NetBadge(this);
        net.setPadding(dp(18), 0, 0, 0);
        header.addView(net);
        if (phone()) {
            // na telefonie aplikacji są dziesiątki, a kafelek Ustawień jest na samym końcu – tu jest zawsze pod ręką
            LinearLayout bar = new LinearLayout(this);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            Ui.noClip(bar);
            bar.addView(header, new LinearLayout.LayoutParams(0, -2, 1f));
            TextView gear = Ui.text(this, "\u2699  Ustawienia", 16, Color.WHITE, true);
            gear.setSingleLine(true);
            gear.setPadding(dp(16), dp(12), dp(16), dp(12));
            Ui.focusable(gear, Ui.rounded(this, 0xFF2A3A4A, 10));
            gear.setOnClickListener(x -> openSettings());
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(-2, -2);
            glp.setMargins(dp(16), 0, 0, 0);
            bar.addView(gear, glp);
            col.addView(bar);
        } else col.addView(header);

        sensorsRow = new LinearLayout(this);
        sensorsRow.setPadding(0, dp(10), 0, dp(4));
        HorizontalScrollView sh = new HorizontalScrollView(this);
        sh.setHorizontalScrollBarEnabled(false);
        sh.setFocusable(false); // samo przewijanie nie może przejąć zaznaczenia
        Ui.noClip(sh);
        sh.setPadding(dp(4), dp(4), dp(4), dp(4));
        Ui.noClip(sensorsRow);
        sh.addView(sensorsRow);
        col.addView(sh);

        hint = Ui.text(this, "", 16, 0xFFFFC857, false);
        hint.setPadding(0, dp(12), 0, 0);
        col.addView(hint);

        tilesRow = new LinearLayout(this);
        tilesSection = section(col, "Dom", tilesRow);
        camsRow = new LinearLayout(this);
        camsSection = section(col, "Kamery", camsRow);

        LinearLayout appsBox = new LinearLayout(this);
        appsBox.setOrientation(LinearLayout.VERTICAL);
        Ui.noClip(appsBox);
        appsBox.addView(title("Aplikacje"));
        appsSection = appsBox;
        appsGrid = new GridLayout(this);
        Ui.noClip(appsGrid);
        appsGrid.setColumnCount(appColumns());
        appsBox.addView(appsGrid);
        col.addView(appsBox);
        mainCol = col;
        hintAnchor = hint;
        applySectionOrder();

        foot = Ui.text(this, "", 13, 0xFF56626E, false);
        foot.setPadding(0, dp(24), 0, 0);
        col.addView(foot);

        // dymek powiadomień wewnątrz launchera
        notifyBox = new LinearLayout(this);
        notifyBox.setVisibility(View.GONE);
        FrameLayout.LayoutParams nlp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        nlp.setMargins(0, dp(32), dp(32), 0);
        root.addView(notifyBox, nlp);
        return root;
    }

    /** Telefon lub tablet: ma dotyk i nie jest urządzeniem Android TV. */
    private boolean phone() {
        android.content.pm.PackageManager pm = getPackageManager();
        return pm.hasSystemFeature("android.hardware.touchscreen") && !pm.hasSystemFeature("android.software.leanback");
    }

    /** Tyle kafelków aplikacji, ile naprawdę mieści się w szerokości ekranu. */
    private int appColumns() {
        int widthDp = (int) (getResources().getDisplayMetrics().widthPixels / getResources().getDisplayMetrics().density);
        return Math.max(1, (widthDp - 96 + 18) / 194);
    }

    /** Telefon uruchamia aplikację w pionie i dopiero potem obraca ekran – przelicz kolumny. */
    @Override
    public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        if (appColumns() == appsGrid.getColumnCount()) return;
        appsGrid.removeAllViews();
        appsGrid.setColumnCount(appColumns());
        loadApps();
    }

    /** Ustawia sekcje Dom / Kamery / Aplikacje w kolejności z Ustawień (zaraz pod paskiem stanu). */
    private void applySectionOrder() {
        layoutShown = Config.layoutVersion;
        java.util.Map<String, View> map = new java.util.HashMap<>();
        map.put("dom", tilesSection);
        map.put("kamery", camsSection);
        map.put("aplikacje", appsSection);
        for (View v : map.values()) mainCol.removeView(v);
        int base = mainCol.indexOfChild(hintAnchor) + 1;
        int i = 0;
        for (String k : App.I.cfg.sections()) mainCol.addView(map.get(k), base + i++);
    }

    /** Opcja: nie wygaszaj ekranu głównego, gdy są na nim kamery. */
    private void applyKeepScreen() {
        if (App.I.cfg.keepOnHome() && !cams.isEmpty())
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else
            getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private void refreshWeather() {
        weatherAt = System.currentTimeMillis();
        weatherVersionShown = Config.weatherVersion;
        Weather.fetch((w, err) -> {
            if (w == null) {
                weatherAt = System.currentTimeMillis() - 13 * 60_000; // spróbuj ponownie za ~2 min
                if (Weather.last == null) weather.setText("");
                return;
            }
            weather.setText(Weather.icon(w.code) + "  " + Weather.fmtTemp(w.temp) + "   "
                    + Weather.fmtTemp(w.tMax) + " / " + Weather.fmtTemp(w.tMin) + "   " + w.place);
        });
    }

    private TextView title(String s) {
        TextView t = Ui.text(this, s, 20, 0xFFCFD8E0, true);
        t.setPadding(0, dp(22), 0, dp(10));
        return t;
    }

    private View section(LinearLayout parent, String name, LinearLayout row) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        Ui.noClip(box);
        box.addView(title(name));
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setFocusable(false); // samo przewijanie nie może przejąć zaznaczenia
        Ui.noClip(hs);
        hs.setPadding(dp(6), dp(6), dp(6), dp(6));
        Ui.noClip(row);
        hs.addView(row);
        box.addView(hs);
        parent.addView(box);
        return box;
    }

    private int dp(float v) { return Ui.dp(this, v); }

    private LinearLayout.LayoutParams rowLp(int w, int hgt) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(w), dp(hgt));
        lp.setMargins(0, 0, dp(16), 0);
        return lp;
    }

    // ======================================================================
    // Home Assistant

    private void rebuildHa() {
        Config c = App.I.cfg;
        // zapamiętaj zaznaczenie: przebudowa usuwa elementy, a pilot nie może „zgubić” ramki
        LinearLayout[] boxes = {tilesRow, sensorsRow, camsRow};
        LinearLayout had = null;
        int hadAt = 0, before = 0;
        for (LinearLayout b : boxes) {
            before += b.getChildCount();
            if (b.hasFocus()) { had = b; hadAt = Math.max(0, b.indexOfChild(b.getFocusedChild())); }
        }
        mainCol.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        tiles.clear(); sensors.clear(); cams.clear(); camLabels.clear();
        List<RtspGrabber.Target> grabs = new ArrayList<>();
        tilesRow.removeAllViews(); sensorsRow.removeAllViews(); camsRow.removeAllViews();

        for (final String id : c.list(Config.TILES)) {
            // okrągły przycisk: kółko z ikoną + nazwa i stan pod spodem
            final LinearLayout v = new LinearLayout(this);
            v.setOrientation(LinearLayout.VERTICAL);
            v.setGravity(Gravity.CENTER_HORIZONTAL);
            Ui.noClip(v);
            v.setFocusable(true);
            v.setClickable(true);
            final Tile t = new Tile();

            FrameLayout circle = new FrameLayout(this);
            t.bg = new GradientDrawable();
            t.bg.setShape(GradientDrawable.OVAL);
            t.bg.setColor(0xFF3A444E);
            circle.setBackground(t.bg);
            t.icon = new ImageView(this);
            t.icon.setImageResource(R.drawable.mdi_home);
            circle.addView(t.icon, new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER));
            v.addView(circle, new LinearLayout.LayoutParams(dp(88), dp(88)));

            t.name = Ui.text(this, id, 14, Color.WHITE, true);
            t.name.setGravity(Gravity.CENTER);
            t.name.setMaxLines(2);
            t.name.setEllipsize(TextUtils.TruncateAt.END);
            t.name.setPadding(0, dp(8), 0, 0);
            v.addView(t.name, new LinearLayout.LayoutParams(-1, -2));

            t.state = Ui.text(this, "…", 12, 0xFF8B98A5, false);
            t.state.setGravity(Gravity.CENTER);
            t.state.setSingleLine(true);
            t.state.setEllipsize(TextUtils.TruncateAt.END);
            v.addView(t.state, new LinearLayout.LayoutParams(-1, -2));

            final View circ = circle;
            v.setOnFocusChangeListener((view, has) -> {
                t.bg.setStroke(has ? dp(4) : 0, Color.WHITE);
                circ.animate().scaleX(has ? 1.12f : 1f).scaleY(has ? 1.12f : 1f).setDuration(120).start();
                t.name.setTextColor(has ? Color.WHITE : 0xFFD8E0E8);
            });

            v.setOnClickListener(x -> ha.toggle(id));
            v.setOnLongClickListener(x -> {
                startActivity(new Intent(this, HistoryActivity.class).putExtra("id", id));
                return true;
            });
            tilesRow.addView(v, rowLp(124, 150));
            tiles.put(id, t);
        }

        for (String id : c.list(Config.SENSORS)) {
            // karta czujnika: ikona + mała nazwa + duża wartość
            Chip ch = new Chip();
            LinearLayout card = new LinearLayout(this);
            card.setGravity(Gravity.CENTER_VERTICAL);
            ch.bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFF1C2732, 0xFF151D25});
            ch.bg.setCornerRadius(dp(16));
            ch.bg.setStroke(dp(1), 0x22FFFFFF);
            card.setBackground(ch.bg);
            card.setPadding(dp(14), dp(10), dp(18), dp(10));
            ch.icon = new ImageView(this);
            ch.icon.setImageResource(R.drawable.mdi_home);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(30), dp(30));
            ilp.setMargins(0, 0, dp(12), 0);
            card.addView(ch.icon, ilp);
            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            ch.name = Ui.text(this, "", 12, 0xFF8B98A5, false);
            ch.name.setSingleLine(true);
            ch.value = Ui.text(this, "…", 20, Color.WHITE, true);
            ch.value.setSingleLine(true);
            // szerokość „wrap” jawnie: domyślna w pionowym układzie to „match” i dłuższa wartość byłaby ucinana
            texts.addView(ch.name, new LinearLayout.LayoutParams(-2, -2));
            texts.addView(ch.value, new LinearLayout.LayoutParams(-2, -2));
            card.addView(texts);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMargins(0, 0, dp(12), 0);
            Ui.focusable(card, ch.bg, dp(1), 0x22FFFFFF);
            final String sid = id;
            card.setOnClickListener(x -> startActivity(new Intent(this, HistoryActivity.class).putExtra("id", sid)));
            sensorsRow.addView(card, lp);
            sensors.put(id, ch);
        }

        if (c.cameras().size() >= 2) {
            TextView all = camButton("Wszystkie kamery", R.drawable.mdi_cctv, MultiCamActivity.class);
            all.setText(c.cameras().size() + " na jednym ekranie");
            pickInfo = camButton("Wybrane kamery", R.drawable.mdi_play_circle, PickCamsActivity.class);
            showPicked();
        }
        for (final CamSrc cam : c.cameras()) {
            FrameLayout f = new FrameLayout(this);
            GradientDrawable bg = Ui.rounded(this, Color.BLACK, 12);
            Ui.focusable(f, bg);
            f.setPadding(dp(3), dp(3), dp(3), dp(3));
            TextView live = null;
            TextureView tex = null;
            if (cam.thumbUrl(c) == null) {
                if (cam.type == CamSrc.RTSP) {
                    tex = new TextureView(this);
                    f.addView(tex, new FrameLayout.LayoutParams(-1, -1));
                }
                live = Ui.text(this, "\u25B6  na żywo", 18, 0xFF9FD8F7, true);
                f.addView(live, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
            }
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setClipToOutline(true);
            iv.setBackground(Ui.rounded(this, 0x22FFFFFF, 10));
            f.addView(iv, new FrameLayout.LayoutParams(-1, -1));
            TextView lbl = Ui.text(this, cam.displayName(), 13, Color.WHITE, true);
            lbl.setShadowLayer(5, 0, 0, Color.BLACK);
            lbl.setPadding(dp(10), 0, 0, dp(6));
            f.addView(lbl, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START));
            f.setOnClickListener(x -> {
                PipManager.close(cam.src);
                startActivity(new Intent(this, CameraActivity.class).putExtra("src", cam.src).putExtra("label", cam.label));
            });
            f.setOnLongClickListener(x -> {
                boolean wasOpen = PipManager.isOpen(cam);
                PipManager.toggle(this, cam);
                android.widget.Toast.makeText(this, wasOpen ? "Zamknięto okno kamery"
                        : "Kamera w rogu ekranu · przytrzymaj OK ponownie, aby zamknąć · Wstecz zamyka wszystkie",
                        android.widget.Toast.LENGTH_LONG).show();
                return true;
            });
            camsRow.addView(f, rowLp(320, 180));
            cams.put(cam, iv);
            camLabels.put(cam, lbl);
            if (tex != null) grabs.add(new RtspGrabber.Target(cam.src, tex, iv, live));
        }

        tilesSection.setVisibility(tiles.isEmpty() ? View.GONE : View.VISIBLE);
        camsSection.setVisibility(cams.isEmpty() ? View.GONE : View.VISIBLE);
        mainCol.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        if (had != null && had.getChildCount() > 0) had.getChildAt(Math.min(hadAt, had.getChildCount() - 1)).requestFocus();
        else if (had != null || (before == 0 && tilesRow.getChildCount() + sensorsRow.getChildCount() + camsRow.getChildCount() > 0)) focusTop();
        grabber.setTargets(grabs);
        applyKeepScreen();
        if (App.uiVisible) grabber.start();
        updateHint();
        onStates();
        h.removeCallbacks(camTick);
        h.post(camTick);
    }

    private TextView pickInfo;

    private void showPicked() {
        if (pickInfo == null) return;
        int n = App.I.cfg.pickedCameras().size();
        pickInfo.setText(n == 0 ? "wybierz, z dźwiękiem" : "zaznaczone: " + n + ", z dźwiękiem");
    }

    /** Duży przycisk na początku rzędu kamer; zwraca jego dolny podpis. */
    private TextView camButton(String title, int icon, final Class<?> screen) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        Ui.focusable(box, Ui.rounded(this, 0xFF23384A, 12));
        ImageView gi = new ImageView(this);
        gi.setImageResource(icon);
        gi.setColorFilter(0xFF41BDF5);
        box.addView(gi, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView t = Ui.text(this, title, 16, Color.WHITE, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(8), 0, 0);
        box.addView(t);
        TextView sub = Ui.text(this, "", 12, 0xFF8B98A5, false);
        sub.setGravity(Gravity.CENTER);
        box.addView(sub);
        box.setOnClickListener(x -> startActivity(new Intent(this, screen)));
        camsRow.addView(box, rowLp(200, 180));
        return sub;
    }

    private void updateHint() {
        Config c = App.I.cfg;
        String url = "http://" + Ui.localIp() + ":" + ConfigServer.PORT;
        foot.setText("Konfiguracja: " + url); // tuż po starcie TV sieci jeszcze nie ma – adres uzupełnia się później
        if (!c.configured())
            hint.setText("Połącz z Home Assistant: otwórz " + url + " na telefonie lub komputerze i wklej token.");
        else if (c.allEntities().isEmpty() && c.cameras().isEmpty())
            hint.setText("Połączono. Wybierz kafelki, czujniki i kamery na stronie " + url);
        else
            hint.setText("");
        hint.setVisibility(hint.getText().length() == 0 ? View.GONE : View.VISIBLE);
    }

    @Override
    public void onConfigChanged() { listsShown = Config.listsVersion; rebuildHa(); loadApps(); }

    @Override
    public void onStates() {
        for (Map.Entry<String, Tile> e : tiles.entrySet()) {
            String id = e.getKey();
            Tile t = e.getValue();
            String s = ha.state(id);
            JSONObject a = ha.attrs(id);
            String name = ha.name(id), txt = s == null && ha.statesLoaded ? "Brak w HA" : Ui.stateText(id, s, a);
            Icons.Icon ic = TileIcon.resolve(id, s, a);
            String now = name + '\n' + txt + '\n' + s + '\n' + ic.name;
            if (now.equals(t.shown)) continue; // bez zmian – nie przerysowuj
            t.shown = now;
            t.name.setText(name);
            t.state.setText(txt);
            t.icon.setImageResource(ic.res);
            int fill, tint, stateColor;
            if ("unavailable".equals(s) || s == null) { fill = 0xFF262C32; tint = 0xFF5C6670; stateColor = 0xFF6A7480; }
            else if (Ui.isOn(s)) { fill = 0xFFFFC14D; tint = 0xFF2B2100; stateColor = 0xFFFFC14D; }
            else { fill = 0xFF3A444E; tint = 0xFFAAB4BE; stateColor = 0xFF8B98A5; }
            t.bg.setColor(fill);
            t.icon.setColorFilter(tint);
            t.state.setTextColor(stateColor);
        }
        for (Map.Entry<String, Chip> e : sensors.entrySet()) {
            String id = e.getKey();
            Chip ch = e.getValue();
            String st = ha.state(id);
            JSONObject a = ha.attrs(id);
            String name = ha.name(id), txt = st == null && ha.statesLoaded ? "Brak w HA" : Ui.stateText(id, st, a);
            Icons.Icon ic = TileIcon.resolve(id, st, a);
            int color = Ui.sensorColor(id, st, a);
            String now = name + '\n' + txt + '\n' + ic.name + '\n' + color;
            if (now.equals(ch.shown)) continue;
            ch.shown = now;
            ch.name.setText(name);
            ch.value.setText(Ui.valueSpan(txt));
            ch.icon.setImageResource(ic.res);
            ch.icon.setColorFilter(color);
        }
        for (Map.Entry<CamSrc, TextView> e : camLabels.entrySet()) {
            String n = e.getKey().displayName();
            if (!n.contentEquals(e.getValue().getText())) e.getValue().setText(n);
        }
    }

    @Override
    public void onStatus(String s, boolean ok) {
        net.refresh(); // zerwane połączenie to często właśnie sieć – pokaż od razu
        status.setText("● HA: " + s);
        status.setTextColor(ok ? 0xFF5BD18B : 0xFFE0A050);
        updateHint();
        if (ok && Weather.last == null) refreshWeather(); // po starcie TV pogoda od razu, gdy tylko jest sieć
    }

    @Override
    public void onNotify(String title, String message, int seconds) {
        notifyBox.removeAllViews();
        notifyBox.addView(Ui.notifyView(this, title, message));
        notifyBox.setVisibility(View.VISIBLE);
        h.removeCallbacks(hideNotify);
        h.postDelayed(hideNotify, seconds * 1000L);
    }

    // ======================================================================
    // Aplikacje

    private void loadApps() {
        appsVersionShown = Config.appsVersion;
        new Thread(() -> {
            final List<AppList.Item> all = AppList.load(this, true);
            final java.util.Set<String> hidden = App.I.cfg.hiddenApps();
            final List<AppList.Item> list = new ArrayList<>();
            for (AppList.Item it : all) if (!hidden.contains(it.pkg)) list.add(it);
            h.post(() -> showApps(list));
        }, "apps").start();
    }

    private void showApps(List<AppList.Item> list) {
        boolean hadFocus = appsGrid.hasFocus();
        int focusAt = hadFocus ? Math.max(0, appsGrid.indexOfChild(appsGrid.getFocusedChild())) : 0;
        appsGrid.removeAllViews();
        Set<String> seen = new HashSet<>();
        for (final AppList.Item it : list) {
            if (!seen.add(it.pkg)) continue;
            FrameLayout f = new FrameLayout(this);
            GradientDrawable bg = Ui.rounded(this, CARD, 10);
            Ui.focusable(f, bg);
            f.setPadding(dp(3), dp(3), dp(3), dp(3));
            if (it.banner != null) {
                ImageView iv = new ImageView(this);
                iv.setImageDrawable(it.banner);
                iv.setScaleType(ImageView.ScaleType.FIT_XY);
                iv.setClipToOutline(true);
                iv.setBackground(Ui.rounded(this, CARD, 8));
                f.addView(iv, new FrameLayout.LayoutParams(-1, -1));
            } else {
                LinearLayout ll = new LinearLayout(this);
                ll.setOrientation(LinearLayout.VERTICAL);
                ll.setGravity(Gravity.CENTER);
                ImageView iv = new ImageView(this);
                if (it.icon != null) iv.setImageDrawable(it.icon);
                ll.addView(iv, new LinearLayout.LayoutParams(dp(48), dp(48)));
                TextView t = Ui.text(this, it.label, 13, Color.WHITE, false);
                t.setSingleLine(true);
                t.setEllipsize(TextUtils.TruncateAt.END);
                t.setPadding(dp(8), dp(4), dp(8), 0);
                ll.addView(t);
                f.addView(ll, new FrameLayout.LayoutParams(-1, -1));
            }
            f.setContentDescription(it.label);
            f.setOnClickListener(x -> launch(it));
            f.setOnLongClickListener(x -> {
                java.util.Set<String> hidden = App.I.cfg.hiddenApps();
                hidden.add(it.pkg);
                App.I.cfg.setHiddenApps(hidden);
                android.widget.Toast.makeText(this, "Ukryto „" + it.label + "” · przywrócisz w Ustawieniach aplikacji (kafelek \u2699 lub Menu)", android.widget.Toast.LENGTH_LONG).show();
                loadApps();
                return true;
            });
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.width = dp(176);
            lp.height = dp(99);
            lp.setMargins(0, 0, dp(18), dp(18));
            appsGrid.addView(f, lp);
        }
        appsGrid.addView(settingsTile(), gridLp());
        if (hadFocus) appsGrid.getChildAt(Math.min(focusAt, appsGrid.getChildCount() - 1)).requestFocus();
        else if (getCurrentFocus() == null) {
            View first = tilesRow.getChildCount() > 0 ? tilesRow.getChildAt(0)
                    : appsGrid.getChildCount() > 0 ? appsGrid.getChildAt(0) : null;
            if (first != null) first.requestFocus();
        }
    }

    private GridLayout.LayoutParams gridLp() {
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
        lp.width = dp(176);
        lp.height = dp(99);
        lp.setMargins(0, 0, dp(18), dp(18));
        return lp;
    }

    private View settingsTile() {
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setGravity(Gravity.CENTER);
        Ui.focusable(ll, Ui.rounded(this, 0xFF2A3A4A, 10));
        LinearLayout.LayoutParams c = new LinearLayout.LayoutParams(-2, -2);
        c.gravity = Gravity.CENTER_HORIZONTAL;
        TextView gear = Ui.text(this, "\u2699", 34, Color.WHITE, false);
        gear.setGravity(Gravity.CENTER);
        ll.addView(gear, c);
        TextView lbl = Ui.text(this, "Ustawienia aplikacji", 14, Color.WHITE, true);
        lbl.setGravity(Gravity.CENTER);
        ll.addView(lbl, new LinearLayout.LayoutParams(c));
        if (Updater.latestCode > Updater.currentCode(this))
        {
            TextView nw = Ui.text(this, "nowa wersja!", 12, 0xFF5BD18B, true);
            nw.setGravity(Gravity.CENTER);
            ll.addView(nw, new LinearLayout.LayoutParams(c));
        }
        ll.setOnClickListener(x -> openSettings());
        return ll;
    }

    private void openSettings() {
        startActivity(new Intent(this, SettingsActivity.class));
    }

    @Override
    public boolean onKeyDown(int keyCode, android.view.KeyEvent event) {
        if (keyCode == android.view.KeyEvent.KEYCODE_MENU || keyCode == android.view.KeyEvent.KEYCODE_SETTINGS) {
            openSettings();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private void launch(AppList.Item it) {
        Intent i = new Intent(Intent.ACTION_MAIN);
        i.addCategory(it.leanback ? Intent.CATEGORY_LEANBACK_LAUNCHER : Intent.CATEGORY_LAUNCHER);
        i.setComponent(new ComponentName(it.pkg, it.cls));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try { startActivity(i); } catch (Exception ignored) { }
    }
}

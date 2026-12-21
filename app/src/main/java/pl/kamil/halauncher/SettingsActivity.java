package pl.kamil.halauncher;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.content.Intent;
import android.net.Uri;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/** Ustawienia na samym telewizorze (pilotem): widoczność aplikacji + informacje. */
public class SettingsActivity extends Activity {
    private static final int BG = 0xFF0F151B, CARD = 0xFF1E2934, GREY = 0xFF8B98A5, ON = 0xFF5BD18B;

    private LinearLayout appsBox;
    private TextView counter, updStatus, updBtn, weatherStatus;
    private Updater.Release latest;
    private boolean busy;
    private final List<Row> rows = new ArrayList<>();

    private static class Row { AppList.Item item; TextView check; TextView name; View container; }
    private TextView permOverlay, permInstall, homeStatus, watcherStatus;
    private TextView webviewStatus;
    private LinearLayout sectionsBox, namesBox, usageBox, iconsBox, orderTiles, orderSensors, orderCams, installBox;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(BG);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(64), dp(32), dp(64), dp(32));
        col.setClipChildren(false);
        sv.addView(col);

        col.addView(Ui.text(this, "Ustawienia aplikacji", 32, Color.WHITE, true));

        // --- informacje
        Config c = App.I.cfg;
        String ip = Ui.localIp();
        col.addView(section("Połączenie"));
        col.addView(info("Home Assistant", c.url() + "   ·   " + App.I.ha.status));
        col.addView(info("Telewizor w HA (MQTT)", TvEntity.status));
        col.addView(info("go2rtc", c.go2rtc().isEmpty() ? "nie używany" : c.go2rtc()));
        col.addView(info("Strona konfiguracji", "http://" + ip + ":" + ConfigServer.PORT + "   (token, kafelki, kamery)"));
        col.addView(info("Certyfikaty HTTPS", Tls.status));
        col.addView(info("Wersja", versionName() + "   ·   by iHomeTech"));

        // --- pogoda
        col.addView(section("Pogoda"));
        weatherStatus = Ui.text(this, "", 15, Color.WHITE, false);
        weatherStatus.setPadding(0, 0, 0, dp(10));
        col.addView(weatherStatus);
        LinearLayout wb = new LinearLayout(this);
        wb.setClipChildren(false);
        wb.addView(button("Zmień lokalizację", v -> askCity()), btnLp());
        wb.addView(button("Lokalizacja z Home Assistant", v -> {
            App.I.cfg.setWeatherPlace(null, 0, 0);
            refreshWeatherStatus();
        }), btnLp());
        col.addView(wb);
        refreshWeatherStatus();

        // --- czas korzystania
        col.addView(section("Czas korzystania dziś"));
        usageBox = new LinearLayout(this);
        usageBox.setOrientation(LinearLayout.VERTICAL);
        usageBox.setClipChildren(false);
        col.addView(usageBox);

        // --- układ ekranu głównego
        col.addView(section("Układ ekranu głównego"));
        col.addView(Ui.text(this, "Kolejność sekcji od góry · \u25B2 \u25BC – przesuń", 14, GREY, false));
        sectionsBox = new LinearLayout(this);
        sectionsBox.setOrientation(LinearLayout.VERTICAL);
        sectionsBox.setClipChildren(false);
        sectionsBox.setPadding(0, dp(10), 0, 0);
        col.addView(sectionsBox);
        buildSections();

        // --- kolejność kafelków / paska stanu / kamer
        col.addView(section("Kolejność"));
        col.addView(Ui.text(this, "\u25B2 \u25BC – przesuń pozycję", 14, GREY, false));
        orderTiles = orderBox(col, "Kafelki Dom");
        orderSensors = orderBox(col, "Pasek stanu (czujniki)");
        orderCams = orderBox(col, "Kamery");
        buildOrder(orderTiles, Config.TILES);
        buildOrder(orderSensors, Config.SENSORS);
        buildOrder(orderCams, Config.CAMERAS);

        // --- wygaszacz
        col.addView(section("Wygaszacz ekranu"));
        col.addView(toggleRow("Nie wygaszaj, gdy kamera jest otwarta", "pełny ekran kamery lub okienko w rogu (PiP)",
                () -> App.I.cfg.keepOnCamera(), v -> App.I.cfg.setKeepOnCamera(v)));
        col.addView(toggleRow("Nie wygaszaj na ekranie głównym z kamerami", "gdy w launcherze widać miniatury kamer",
                () -> App.I.cfg.keepOnHome(), v -> App.I.cfg.setKeepOnHome(v)));

        // --- ikony kafelków
        col.addView(section("Ikony kafelków i czujników"));
        col.addView(Ui.text(this, "OK – wybierz ikonę (światło, gniazdko, roleta, brama…)", 14, GREY, false));
        iconsBox = new LinearLayout(this);
        iconsBox.setOrientation(LinearLayout.VERTICAL);
        iconsBox.setClipChildren(false);
        iconsBox.setPadding(0, dp(10), 0, 0);
        col.addView(iconsBox);
        buildIcons();

        // --- nazwy
        col.addView(section("Nazwy wyświetlane"));
        col.addView(Ui.text(this, "OK – zmień nazwę kafelka, czujnika lub kamery", 14, GREY, false));
        namesBox = new LinearLayout(this);
        namesBox.setOrientation(LinearLayout.VERTICAL);
        namesBox.setClipChildren(false);
        namesBox.setPadding(0, dp(10), 0, 0);
        col.addView(namesBox);
        buildNames();

        // --- ekran startowy
        col.addView(section("Ekran startowy"));
        homeStatus = Ui.text(this, "", 15, Color.WHITE, false);
        LinearLayout hb = new LinearLayout(this);
        hb.setClipChildren(false);
        hb.addView(button("Ustaw jako launcher", v -> setAsHome()), btnLp());
        hb.addView(button("Ustawienia aplikacji domyślnych", v -> openHomeSettings()), btnLp());
        col.addView(permRow("Domyślny launcher", "otwierany przyciskiem Home na pilocie", homeStatus, hb));
        watcherStatus = Ui.text(this, "", 15, Color.WHITE, false);
        col.addView(permRow("Zastępuj fabryczny launcher",
                "gdy Android TV nie pozwala zmienić domyślnego (Google TV, Xiaomi) – włącz „HA Launcher – przycisk Home” w Ułatwieniach dostępu",
                watcherStatus, button("Otwórz Ułatwienia dostępu", v -> {
                    try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
                    catch (Exception e) { openHomeSettings(); }
                })));

        // --- uprawnienia
        col.addView(section("Uprawnienia"));
        permOverlay = Ui.text(this, "", 15, Color.WHITE, false);
        col.addView(permRow("Wyświetlanie nad innymi aplikacjami", "okienka kamer i powiadomienia z HA", permOverlay,
                button("Nadaj uprawnienie", v -> openPermission(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))));
        permInstall = Ui.text(this, "", 15, Color.WHITE, false);
        col.addView(permRow("Instalowanie aplikacji", "potrzebne do aktualizacji z GitHuba", permInstall,
                button("Nadaj uprawnienie", v -> openPermission("android.settings.MANAGE_UNKNOWN_APP_SOURCES"))));

        // --- instalator aplikacji
        col.addView(section("Instalator aplikacji"));
        col.addView(Ui.text(this, "Aplikacje instalowane razem z launcherem · lista do edycji na stronie konfiguracji", 14, GREY, false));
        installBox = new LinearLayout(this);
        installBox.setOrientation(LinearLayout.VERTICAL);
        installBox.setClipChildren(false);
        installBox.setPadding(0, dp(10), 0, 0);
        col.addView(installBox);
        buildInstaller();

        // --- aktualizacja
        col.addView(section("Aktualizacja"));
        updStatus = Ui.text(this, "", 15, Color.WHITE, false);
        updStatus.setPadding(0, 0, 0, dp(10));
        col.addView(updStatus);
        LinearLayout ub = new LinearLayout(this);
        ub.setClipChildren(false);
        updBtn = button("Sprawdź aktualizacje", v -> onUpdateClick());
        ub.addView(updBtn, btnLp());
        col.addView(ub);

        // --- aplikacje
        col.addView(section("Aplikacje na ekranie głównym"));
        counter = Ui.text(this, "", 14, GREY, false);
        counter.setPadding(0, 0, 0, dp(10));
        col.addView(counter);

        LinearLayout actions = new LinearLayout(this);
        actions.setClipChildren(false);
        actions.addView(button("Pokaż wszystkie", v -> setAll(true)), btnLp());
        actions.addView(button("Ukryj wszystkie", v -> setAll(false)), btnLp());
        actions.addView(button("Kolejność alfabetyczna", v -> {
            App.I.cfg.setAppOrder(new ArrayList<>());
            loadApps();
        }), btnLp());
        col.addView(actions);

        appsBox = new LinearLayout(this);
        appsBox.setOrientation(LinearLayout.VERTICAL);
        appsBox.setClipChildren(false);
        appsBox.setPadding(0, dp(12), 0, 0);
        col.addView(appsBox);

        setContentView(sv);
        loadApps();
        checkUpdate();
    }

    // ---------- aktualizacja ----------

    private void checkUpdate() {
        busy = true;
        latest = null;
        updStatus.setText("Zainstalowana wersja " + versionName() + " · sprawdzam GitHub…");
        Updater.check((r, err) -> {
            busy = false;
            int cur = Updater.currentCode(this);
            if (r == null) {
                updStatus.setText("Nie udało się sprawdzić aktualizacji: " + err);
                updBtn.setText("Sprawdź ponownie");
            } else if (r.code > cur) {
                latest = r;
                updStatus.setText("Dostępna nowa wersja " + r.tag + "  (masz " + versionName() + ")");
                updStatus.setTextColor(ON);
                updBtn.setText("Zaktualizuj do " + r.tag);
            } else {
                updStatus.setText("Masz najnowszą wersję (" + versionName() + ")");
                updStatus.setTextColor(Color.WHITE);
                updBtn.setText("Sprawdź ponownie");
            }
        });
    }

    private void onUpdateClick() {
        if (busy) return;
        if (latest == null) { checkUpdate(); return; }
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            updStatus.setText("Zezwól HA Launcher na instalowanie aplikacji (nieznane źródła), potem wróć i kliknij ponownie.");
            try {
                startActivity(new android.content.Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        android.net.Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                updStatus.setText("Brak zgody na instalowanie aplikacji. Włącz „nieznane źródła” dla HA Launcher w ustawieniach Androida.");
            }
            return;
        }
        busy = true;
        updBtn.setText("Pobieranie…");
        Updater.install(this, latest, new Updater.ProgressCallback() {
            @Override public void onProgress(int percent) { updStatus.setText("Pobieranie " + latest.tag + ": " + percent + "%"); }
            @Override public void onDone(String error) {
                busy = false;
                if (error != null) {
                    updStatus.setText("Błąd aktualizacji: " + error);
                    updBtn.setText("Spróbuj ponownie");
                } else {
                    updStatus.setText("Pobrano – potwierdź instalację w oknie Androida. Launcher uruchomi się ponownie.");
                    updBtn.setText("Zaktualizuj do " + latest.tag);
                }
            }
        });
    }

    private void loadApps() {
        new Thread(() -> {
            final List<AppList.Item> list = AppList.load(this, true);
            runOnUiThread(() -> showApps(list));
        }, "settings-apps").start();
    }

    private void showApps(List<AppList.Item> list) {
        appsBox.removeAllViews();
        rows.clear();
        for (final AppList.Item it : list) {
            final Row r = new Row();
            r.item = it;
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(16), dp(10), dp(16), dp(10));
            Ui.focusable(row, Ui.rounded(this, CARD, 10));
            row.setOnFocusChangeListener((v, has) -> {   // bez powiększenia – lista jest długa
                ((GradientDrawable) v.getBackground()).setStroke(has ? dp(3) : 0, Color.WHITE);
            });

            r.check = Ui.text(this, "", 22, ON, true);
            r.check.setMinWidth(dp(40));
            row.addView(r.check);

            ImageView ic = new ImageView(this);
            ic.setScaleType(ImageView.ScaleType.FIT_CENTER);
            if (it.icon != null) ic.setImageDrawable(it.icon);
            else if (it.banner != null) ic.setImageDrawable(it.banner);
            LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(dp(64), dp(36));
            icLp.setMargins(0, 0, dp(16), 0);
            row.addView(ic, icLp);

            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            r.name = Ui.text(this, it.label, 17, Color.WHITE, false);
            r.name.setSingleLine(true);
            r.name.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(r.name);
            TextView pkg = Ui.text(this, it.pkg, 12, GREY, false);
            pkg.setSingleLine(true);
            texts.addView(pkg);
            row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));

            row.setOnClickListener(v -> toggle(r));

            LinearLayout line = new LinearLayout(this);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setClipChildren(false);
            line.addView(row, new LinearLayout.LayoutParams(0, -2, 1f));
            final TextView up = arrow("\u25B2");
            final TextView down = arrow("\u25BC");
            up.setOnClickListener(v -> move(r, -1, up));
            down.setOnClickListener(v -> move(r, 1, down));
            line.addView(up, arrowLp());
            line.addView(down, arrowLp());
            r.container = line;

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.setMargins(0, 0, 0, dp(8));
            appsBox.addView(line, lp);
            rows.add(r);
        }
        refresh();
        if (!rows.isEmpty()) appsBox.getChildAt(0).requestFocus();
    }

    private interface BoolGet { boolean get(); }
    private interface BoolSet { void set(boolean v); }

    private View toggleRow(String title, String desc, final BoolGet get, final BoolSet set) {
        final TextView status = Ui.text(this, "", 15, Color.WHITE, false);
        final TextView[] btn = new TextView[1];
        final Runnable refresh = () -> {
            boolean on = get.get();
            status.setText(on ? "\u2714 włączone" : "\u2716 wyłączone");
            status.setTextColor(on ? ON : GREY);
            btn[0].setText(on ? "Wyłącz" : "Włącz");
        };
        btn[0] = button("", v -> { set.set(!get.get()); });
        btn[0].setOnClickListener(v -> { set.set(!get.get()); refresh.run(); });
        View row = permRow(title, desc, status, btn[0]);
        refresh.run();
        return row;
    }

    private LinearLayout orderBox(LinearLayout col, String title) {
        TextView t = Ui.text(this, title, 16, 0xFFCFD8E0, true);
        t.setPadding(0, dp(14), 0, dp(6));
        col.addView(t);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setClipChildren(false);
        col.addView(box);
        return box;
    }

    /** Pozycje listy (kafelki / czujniki: entity_id; kamery: cała linia konfiguracji) i ich nazwy. */
    private List<String[]> orderItems(String key) {
        List<String[]> out = new ArrayList<>();
        if (Config.CAMERAS.equals(key)) {
            for (CamSrc c : App.I.cfg.cameras())
                out.add(new String[]{c.line != null ? c.line : c.src, c.displayName()});
        } else {
            for (String id : App.I.cfg.list(key)) out.add(new String[]{id, App.I.ha.name(id)});
        }
        return out;
    }

    private void buildOrder(final LinearLayout box, final String key) {
        box.removeAllViews();
        List<String[]> items = orderItems(key);
        if (items.isEmpty()) {
            box.addView(Ui.text(this, "brak – dodaj na stronie konfiguracji", 14, GREY, false));
            return;
        }
        for (int i = 0; i < items.size(); i++) {
            final int idx = i;
            LinearLayout line = new LinearLayout(this);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setClipChildren(false);
            TextView name = Ui.text(this, (i + 1) + ".  " + items.get(i)[1], 16, Color.WHITE, false);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setPadding(dp(16), dp(10), dp(16), dp(10));
            name.setBackground(Ui.rounded(this, CARD, 10));
            line.addView(name, new LinearLayout.LayoutParams(dp(460), -2));
            final TextView up = arrow("\u25B2");
            final TextView down = arrow("\u25BC");
            up.setTag(key + ":up:" + i);
            down.setTag(key + ":down:" + i);
            up.setOnClickListener(v -> moveItem(box, key, idx, -1));
            down.setOnClickListener(v -> moveItem(box, key, idx, 1));
            line.addView(up, arrowLp());
            line.addView(down, arrowLp());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMargins(0, 0, 0, dp(6));
            box.addView(line, lp);
        }
    }

    private void moveItem(LinearLayout box, String key, int i, int dir) {
        List<String[]> items = orderItems(key);
        int j = i + dir;
        if (j < 0 || j >= items.size()) return;
        Collections.swap(items, i, j);
        List<String> lines = new ArrayList<>();
        for (String[] it : items) lines.add(it[0]);
        App.I.cfg.setLines(key, lines);
        buildOrder(box, key);
        View again = box.findViewWithTag(key + (dir < 0 ? ":up:" : ":down:") + j);
        if (again != null) again.requestFocus();
        if (Config.TILES.equals(key)) buildIcons();
        buildNames();
    }

    /** Wersja Android System WebView (i który pakiet jest aktywnym silnikiem). */
    private void checkWebView() {
        String gv = AppInstaller.installedVersion(this, "com.google.android.webview");
        String active = null, activeVer = null;
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                android.content.pm.PackageInfo pi = android.webkit.WebView.getCurrentWebViewPackage();
                if (pi != null) { active = pi.packageName; activeVer = pi.versionName; }
            } catch (Throwable ignored) { }
        }
        if (active == null && gv == null) {
            // Android < 8: silnikiem bywa Chrome albo systemowy WebView producenta
            for (String alt : new String[]{"com.android.chrome", "com.android.webview", "com.google.android.webview"}) {
                String v = AppInstaller.installedVersion(this, alt);
                if (v != null) { active = alt; activeVer = v; break; }
            }
        }
        String ver = activeVer != null ? activeVer : gv;
        if (ver == null) {
            webviewStatus.setText("\u2716 brak");
            webviewStatus.setTextColor(0xFFE0A050);
            return;
        }
        int major = 0;
        try { major = Integer.parseInt(ver.split("\\.")[0]); } catch (Exception ignored) { }
        String txt = "wersja " + ver;
        if (active != null && !active.equals("com.google.android.webview")) txt += " (" + active + ")";
        webviewStatus.setText((major >= 120 ? "\u2714 " : "\u26A0 ") + txt + (major > 0 && major < 120 ? " – stara, zaktualizuj" : ""));
        webviewStatus.setTextColor(major >= 120 ? ON : 0xFFE0A050);
    }

    private void buildInstaller() {
        installBox.removeAllViews();
        List<AppInstaller.Entry> list = AppInstaller.list(App.I.cfg);
        for (final AppInstaller.Entry e : list) {
            String ver = AppInstaller.installedVersion(this, e.pkg);
            final TextView status = Ui.text(this, ver != null ? "\u2714 zainstalowana " + ver : "\u2716 nie zainstalowana", 15,
                    ver != null ? ON : GREY, false);
            final TextView[] btn = new TextView[1];
            btn[0] = button(ver != null ? (e.play() ? "Otwórz w sklepie" : "Zainstaluj ponownie") : "Zainstaluj", v -> {
                if (e.play()) { AppInstaller.openPlay(this, e.pkg); return; }
                if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
                    status.setText("Najpierw nadaj uprawnienie „Instalowanie aplikacji” (sekcja Uprawnienia).");
                    return;
                }
                btn[0].setText("Pobieranie…");
                Updater.installApk(this, e.url(App.I.cfg), 0, null, new Updater.ProgressCallback() {
                    @Override public void onProgress(int pct) { status.setText("Pobieranie " + pct + "%"); }
                    @Override public void onDone(String err) {
                        if (err != null) { status.setText("Błąd: " + err); btn[0].setText("Spróbuj ponownie"); }
                        else { status.setText("Pobrano – potwierdź instalację w oknie Androida"); btn[0].setText("Zainstaluj ponownie"); }
                    }
                });
            });
            String src = e.play() ? "Google Play: " + e.pkg : e.url(App.I.cfg);
            installBox.addView(permRow(e.name, src, status, btn[0]));
        }
        // Android System WebView – wersja + aktualizacja w Sklepie Play
        webviewStatus = Ui.text(this, "", 15, Color.WHITE, false);
        installBox.addView(permRow("Android System WebView", "Google Play: com.google.android.webview", webviewStatus,
                button("Aktualizuj w sklepie", v -> AppInstaller.openPlay(this, "com.google.android.webview"))));
        checkWebView();
    }

    private void buildIcons() {
        iconsBox.removeAllViews();
        List<String> ids = new ArrayList<>(App.I.cfg.list(Config.TILES));
        for (String sid : App.I.cfg.list(Config.SENSORS)) if (!ids.contains(sid)) ids.add(sid);
        if (ids.isEmpty()) {
            iconsBox.addView(Ui.text(this, "Brak kafelków i czujników – dodaj je na stronie konfiguracji.", 15, GREY, false));
            return;
        }
        for (final String id : ids) {
            String st = App.I.ha.state(id);
            org.json.JSONObject a = App.I.ha.attrs(id);
            Icons.Icon ic = TileIcon.resolve(id, st, a);
            String chosen = App.I.cfg.tileIcon(id);
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(16), dp(10), dp(16), dp(10));
            Ui.focusable(row, Ui.rounded(this, CARD, 10));
            row.setOnFocusChangeListener((v, has) ->
                    ((GradientDrawable) v.getBackground()).setStroke(has ? dp(3) : 0, Color.WHITE));
            ImageView iv = new ImageView(this);
            iv.setImageResource(ic.res);
            iv.setColorFilter(0xFFFFC14D);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(32), dp(32));
            ilp.setMargins(0, 0, dp(16), 0);
            row.addView(iv, ilp);
            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.addView(Ui.text(this, App.I.ha.name(id), 17, Color.WHITE, false));
            texts.addView(Ui.text(this, (chosen == null ? "automatyczna: " : "wybrana: ") + ic.label + "   ·   " + id, 12, GREY, false));
            row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));
            row.setTag("icon:" + id);
            row.setOnClickListener(v -> pickIcon(id));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.setMargins(0, 0, 0, dp(8));
            iconsBox.addView(row, lp);
        }
    }

    private void pickIcon(final String id) {
        final List<Icons.Icon> items = new ArrayList<>();
        items.add(null); // automatyczna
        Collections.addAll(items, Icons.ALL);
        android.widget.ListAdapter ad = new android.widget.BaseAdapter() {
            @Override public int getCount() { return items.size(); }
            @Override public Object getItem(int i) { return items.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View cv, android.view.ViewGroup parent) {
                LinearLayout l = new LinearLayout(SettingsActivity.this);
                l.setGravity(Gravity.CENTER_VERTICAL);
                l.setPadding(dp(20), dp(10), dp(20), dp(10));
                ImageView iv = new ImageView(SettingsActivity.this);
                Icons.Icon ic = items.get(i);
                if (ic != null) { iv.setImageResource(ic.res); iv.setColorFilter(Color.WHITE); }
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(28), dp(28));
                p.setMargins(0, 0, dp(16), 0);
                l.addView(iv, p);
                l.addView(Ui.text(SettingsActivity.this, ic == null ? "Automatyczna (z HA / wg typu)" : ic.label, 16, Color.WHITE, false));
                return l;
            }
        };
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Ikona: " + App.I.ha.name(id))
                .setAdapter(ad, (d, which) -> {
                    Icons.Icon ic = items.get(which);
                    App.I.cfg.setTileIcon(id, ic == null ? null : ic.name);
                    buildIcons();
                    View again = iconsBox.findViewWithTag("icon:" + id);
                    if (again != null) again.requestFocus();
                })
                .setNegativeButton("Anuluj", null)
                .show();
    }

    private String defaultNameFor(String key) {
        for (CamSrc cs : App.I.cfg.cameras()) if (cs.src.equals(key)) return cs.defaultName();
        return App.I.ha.haName(key);
    }

    private void buildNames() {
        namesBox.removeAllViews();
        List<String> keys = App.I.cfg.nameableKeys();
        if (keys.isEmpty()) {
            namesBox.addView(Ui.text(this, "Brak – najpierw dodaj kafelki, czujniki lub kamery na stronie konfiguracji.", 15, GREY, false));
            return;
        }
        for (final String key : keys) {
            String custom = App.I.cfg.customName(key);
            final String def = defaultNameFor(key);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(16), dp(10), dp(16), dp(10));
            Ui.focusable(row, Ui.rounded(this, CARD, 10));
            row.setOnFocusChangeListener((v, has) ->
                    ((GradientDrawable) v.getBackground()).setStroke(has ? dp(3) : 0, Color.WHITE));
            TextView n = Ui.text(this, custom != null ? custom : def, 17, Color.WHITE, false);
            n.setSingleLine(true);
            n.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(n);
            String k = key.length() > 70 ? key.substring(0, 67) + "…" : key;
            TextView sub = Ui.text(this, k + (custom != null ? "   ·   oryginalnie: " + def : ""), 12, GREY, false);
            sub.setSingleLine(true);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(sub);
            row.setTag("name:" + key);
            row.setOnClickListener(v -> editName(key, def));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.setMargins(0, 0, 0, dp(8));
            namesBox.addView(row, lp);
        }
    }

    private void editName(final String key, String def) {
        final android.widget.EditText et = new android.widget.EditText(this);
        String cur = App.I.cfg.customName(key);
        et.setText(cur != null ? cur : def);
        et.setSelectAllOnFocus(true);
        et.setSingleLine(true);
        android.widget.FrameLayout wrap = new android.widget.FrameLayout(this);
        wrap.setPadding(dp(24), dp(8), dp(24), 0);
        wrap.addView(et);
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Nazwa: " + def)
                .setView(wrap)
                .setPositiveButton("Zapisz", (d, w) -> {
                    String v = et.getText().toString().trim();
                    App.I.cfg.setCustomName(key, v.equals(def) ? "" : v);
                    afterNameChange(key);
                })
                .setNeutralButton("Przywróć oryginalną", (d, w) -> {
                    App.I.cfg.setCustomName(key, "");
                    afterNameChange(key);
                })
                .setNegativeButton("Anuluj", null)
                .show();
        et.requestFocus();
    }

    private void afterNameChange(String key) {
        buildNames();
        View again = namesBox.findViewWithTag("name:" + key);
        if (again != null) again.requestFocus();
    }

    private void buildSections() {
        sectionsBox.removeAllViews();
        List<String> order = App.I.cfg.sections();
        for (int i = 0; i < order.size(); i++) {
            final String key = order.get(i);
            LinearLayout line = new LinearLayout(this);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setClipChildren(false);
            TextView name = Ui.text(this, (i + 1) + ".  " + Config.sectionName(key), 17, Color.WHITE, false);
            name.setPadding(dp(16), dp(12), dp(16), dp(12));
            name.setBackground(Ui.rounded(this, CARD, 10));
            line.addView(name, new LinearLayout.LayoutParams(dp(420), -2));
            final TextView up = arrow("\u25B2");
            final TextView down = arrow("\u25BC");
            up.setTag("up:" + key);
            down.setTag("down:" + key);
            up.setOnClickListener(v -> moveSection(key, -1, true));
            down.setOnClickListener(v -> moveSection(key, 1, false));
            line.addView(up, arrowLp());
            line.addView(down, arrowLp());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMargins(0, 0, 0, dp(8));
            sectionsBox.addView(line, lp);
        }
    }

    private void moveSection(String key, int dir, boolean upBtn) {
        List<String> order = App.I.cfg.sections();
        int i = order.indexOf(key), j = i + dir;
        if (i < 0 || j < 0 || j >= order.size()) return;
        Collections.swap(order, i, j);
        App.I.cfg.setSections(order);
        buildSections();
        View again = sectionsBox.findViewWithTag((upBtn ? "up:" : "down:") + key);
        if (again != null) again.requestFocus();
    }

    private void move(Row r, int dir, View keepFocus) {
        int i = rows.indexOf(r), j = i + dir;
        if (i < 0 || j < 0 || j >= rows.size()) return;
        Collections.swap(rows, i, j);
        appsBox.removeView(r.container);
        appsBox.addView(r.container, j);
        keepFocus.requestFocus();
        List<String> order = new ArrayList<>();
        for (Row x : rows) order.add(x.item.pkg);
        App.I.cfg.setAppOrder(order);
    }

    private TextView arrow(String s) {
        TextView t = Ui.text(this, s, 18, Color.WHITE, true);
        t.setGravity(Gravity.CENTER);
        Ui.focusable(t, Ui.rounded(this, 0xFF2A4A63, 10));
        return t;
    }

    private LinearLayout.LayoutParams arrowLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(52), dp(52));
        lp.setMargins(dp(10), 0, 0, 0);
        return lp;
    }

    // ---------- uprawnienia ----------

    @Override
    protected void onResume() {
        super.onResume();
        refreshPerms();
    }

    private boolean isDefaultHome() {
        try {
            android.content.pm.ResolveInfo ri = getPackageManager().resolveActivity(
                    new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                    android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
            return ri != null && ri.activityInfo != null && getPackageName().equals(ri.activityInfo.packageName);
        } catch (Exception e) {
            return false;
        }
    }

    private void setAsHome() {
        if (isDefaultHome()) {
            android.widget.Toast.makeText(this, "HA Launcher już jest domyślny", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                android.app.role.RoleManager rm = getSystemService(android.app.role.RoleManager.class);
                if (rm != null && rm.isRoleAvailable(android.app.role.RoleManager.ROLE_HOME)) {
                    startActivityForResult(rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_HOME), 42);
                    return;
                }
            } catch (Exception ignored) { }
        }
        // Android 9 i starsze: chwilowo włącz FakeHome → Android zapomina domyślny launcher i pokazuje wybór
        android.content.pm.PackageManager pm = getPackageManager();
        android.content.ComponentName fake = new android.content.ComponentName(this, FakeHome.class);
        try {
            pm.setComponentEnabledSetting(fake, android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    android.content.pm.PackageManager.DONT_KILL_APP);
            startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            android.widget.Toast.makeText(this, "Wybierz „HA Launcher” i „Zawsze”", android.widget.Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            openHomeSettings();
        } finally {
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                try {
                    pm.setComponentEnabledSetting(fake, android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                            android.content.pm.PackageManager.DONT_KILL_APP);
                } catch (Exception ignored) { }
            }, 1500);
        }
    }

    private void openHomeSettings() {
        Intent[] tries = {
                new Intent(Settings.ACTION_HOME_SETTINGS),
                new Intent("android.settings.MANAGE_DEFAULT_APPS_SETTINGS"),
                new Intent(Settings.ACTION_SETTINGS)
        };
        for (Intent i : tries) {
            try { startActivity(i); return; } catch (Exception ignored) { }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        refreshPerms();
    }

    private void refreshWeatherStatus() {
        Config c = App.I.cfg;
        String loc = c.weatherCustom() ? c.weatherName() : "z Home Assistant (lokalizacja domu)";
        weatherStatus.setText("Lokalizacja: " + loc + "   ·   sprawdzam…");
        Weather.fetch((w, err) -> {
            if (w == null) weatherStatus.setText("Lokalizacja: " + loc + "   ·   błąd: " + err);
            else weatherStatus.setText("Lokalizacja: " + loc + "   ·   teraz " + Weather.icon(w.code) + " "
                    + Weather.fmtTemp(w.temp) + ", " + Weather.desc(w.code) + ", wiatr " + Math.round(w.wind) + " km/h");
        });
    }

    private void askCity() {
        final android.widget.EditText et = new android.widget.EditText(this);
        et.setHint("np. Kraków");
        et.setSingleLine(true);
        android.widget.FrameLayout wrap = new android.widget.FrameLayout(this);
        wrap.setPadding(dp(24), dp(8), dp(24), 0);
        wrap.addView(et);
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Miasto dla pogody")
                .setView(wrap)
                .setPositiveButton("Szukaj", (d, w) -> {
                    String q = et.getText().toString().trim();
                    if (q.isEmpty()) return;
                    weatherStatus.setText("Szukam „" + q + "”…");
                    Weather.search(q, (places, err) -> {
                        if (places.isEmpty()) { weatherStatus.setText("Nie znaleziono: " + err); return; }
                        String[] labels = new String[places.size()];
                        for (int i = 0; i < labels.length; i++) labels[i] = places.get(i).label;
                        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                                .setTitle("Wybierz miejscowość")
                                .setItems(labels, (d2, which) -> {
                                    Weather.Place p = places.get(which);
                                    App.I.cfg.setWeatherPlace(p.name, p.lat, p.lon);
                                    refreshWeatherStatus();
                                })
                                .setNegativeButton("Anuluj", null)
                                .show();
                    });
                })
                .setNegativeButton("Anuluj", null)
                .show();
        et.requestFocus();
    }

    private void loadUsage() {
        if (usageBox == null) return;
        if (!UsageTracker.hasPermission(this)) {
            usageBox.removeAllViews();
            usageBox.addView(permRow("Dostęp do statystyk użycia", "potrzebny do liczenia czasu korzystania z aplikacji",
                    Ui.text(this, "\u2716 brak", 15, 0xFFE0A050, false),
                    button("Nadaj dostęp", v -> openPermission(Settings.ACTION_USAGE_ACCESS_SETTINGS))));
            return;
        }
        new Thread(() -> {
            final List<UsageTracker.Entry> list = UsageTracker.today(this);
            runOnUiThread(() -> showUsage(list));
        }, "usage-ui").start();
    }

    private void showUsage(List<UsageTracker.Entry> list) {
        usageBox.removeAllViews();
        long total = UsageTracker.totalMs(list);
        usageBox.addView(Ui.text(this, "Razem: " + UsageTracker.fmt(total) + "   ·   w HA: sensor.ha_launcher_"
                + App.I.cfg.deviceSlug() + "_czas_korzystania", 14, GREY, false));
        long max = list.isEmpty() ? 1 : Math.max(1, list.get(0).ms);
        int shown = 0;
        for (UsageTracker.Entry e : list) {
            if (shown++ >= 12) break;
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(6), 0, dp(6));
            TextView name = Ui.text(this, e.label, 16, Color.WHITE, false);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(name, new LinearLayout.LayoutParams(dp(260), -2));
            View bar = new View(this);
            bar.setBackground(Ui.rounded(this, 0xFF41BDF5, 4));
            row.addView(bar, new LinearLayout.LayoutParams((int) (dp(420) * e.ms / max) + dp(4), dp(12)));
            TextView t = Ui.text(this, "  " + UsageTracker.fmt(e.ms), 15, Color.WHITE, true);
            row.addView(t);
            TextView ent = Ui.text(this, "   sensor.ha_launcher_" + App.I.cfg.deviceSlug() + "_" + Config.slug(e.label), 12, GREY, false);
            row.addView(ent);
            usageBox.addView(row);
        }
        if (list.isEmpty()) usageBox.addView(Ui.text(this, "Dziś jeszcze nic nie oglądano.", 15, GREY, false));
    }

    private void refreshPerms() {
        loadUsage();
        if (installBox != null) buildInstaller();
        boolean home = isDefaultHome();
        boolean watcher = HomeWatcher.isEnabled(this);
        homeStatus.setText(home ? "\u2714 tak" : watcher ? "\u2714 przez usługę" : "\u2716 nie");
        homeStatus.setTextColor(home || watcher ? ON : 0xFFE0A050);
        watcherStatus.setText(watcher ? "\u2714 włączone" : "\u2716 wyłączone");
        watcherStatus.setTextColor(watcher ? ON : GREY);
        boolean overlay = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this);
        boolean install = Build.VERSION.SDK_INT < 26 || getPackageManager().canRequestPackageInstalls();
        permOverlay.setText(overlay ? "\u2714 nadane" : "\u2716 brak");
        permOverlay.setTextColor(overlay ? ON : 0xFFE0A050);
        permInstall.setText(install ? "\u2714 nadane" : "\u2716 brak");
        permInstall.setTextColor(install ? ON : 0xFFE0A050);
    }

    /** Otwiera ekran uprawnienia; jeśli telewizor go nie ma – szczegóły aplikacji albo ustawienia ogólne. */
    private void openPermission(String action) {
        Uri pkg = Uri.parse("package:" + getPackageName());
        Intent[] tries = {
                new Intent(action, pkg),
                new Intent(action),
                new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg),
                new Intent(Settings.ACTION_SETTINGS)
        };
        for (Intent i : tries) {
            try { startActivity(i); return; } catch (Exception ignored) { } // brak ekranu → następna próba
        }
        android.widget.Toast.makeText(this, "Ten telewizor nie ma ekranu tego uprawnienia – nadaj je przez adb.",
                android.widget.Toast.LENGTH_LONG).show();
    }

    private View permRow(String title, String desc, TextView status, View btn) {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setClipChildren(false);
        l.setPadding(0, dp(6), 0, dp(6));
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.addView(Ui.text(this, title, 16, Color.WHITE, false));
        TextView dsc = Ui.text(this, desc, 13, GREY, false);
        dsc.setMaxWidth(dp(560));
        t.addView(dsc);
        l.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        status.setMinWidth(dp(120));
        l.addView(status);
        l.addView(btn);
        return l;
    }

    private void toggle(Row r) {
        Set<String> hidden = App.I.cfg.hiddenApps();
        if (!hidden.remove(r.item.pkg)) hidden.add(r.item.pkg);
        App.I.cfg.setHiddenApps(hidden);
        refresh();
    }

    private void setAll(boolean visible) {
        Set<String> hidden = App.I.cfg.hiddenApps();
        hidden.clear();
        if (!visible) for (Row r : rows) hidden.add(r.item.pkg);
        App.I.cfg.setHiddenApps(hidden);
        refresh();
    }

    private void refresh() {
        Set<String> hidden = App.I.cfg.hiddenApps();
        int shown = 0;
        for (Row r : rows) {
            boolean vis = !hidden.contains(r.item.pkg);
            if (vis) shown++;
            r.check.setText(vis ? "\u2611" : "\u2610");
            r.check.setTextColor(vis ? ON : GREY);
            r.name.setTextColor(vis ? Color.WHITE : GREY);
        }
        counter.setText("Widoczne: " + shown + " z " + rows.size() + "   ·   OK – pokaż / ukryj   ·   \u25B2 \u25BC – zmień kolejność");
    }

    // ---------- pomocnicze widoki ----------

    private TextView section(String s) {
        TextView t = Ui.text(this, s, 20, 0xFFCFD8E0, true);
        t.setPadding(0, dp(28), 0, dp(10));
        return t;
    }

    private View info(String label, String value) {
        LinearLayout l = new LinearLayout(this);
        l.setPadding(0, dp(4), 0, dp(4));
        TextView a = Ui.text(this, label, 15, GREY, false);
        a.setMinWidth(dp(330));
        l.addView(a);
        l.addView(Ui.text(this, value, 15, Color.WHITE, false));
        return l;
    }

    private TextView button(String text, View.OnClickListener cl) {
        TextView b = Ui.text(this, text, 16, Color.WHITE, true);
        b.setPadding(dp(20), dp(10), dp(20), dp(10));
        Ui.focusable(b, Ui.rounded(this, 0xFF2A4A63, 10));
        b.setOnClickListener(cl);
        return b;
    }

    private LinearLayout.LayoutParams btnLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMargins(0, 0, dp(14), 0);
        return lp;
    }

    private String versionName() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (Exception e) { return "?"; }
    }

    private int dp(float v) { return Ui.dp(this, v); }
}

package pl.kamil.halauncher;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Ustawienia na samym telewizorze (pilotem): widoczność aplikacji + informacje. */
public class SettingsActivity extends Activity {
    private static final int BG = 0xFF0F151B, CARD = 0xFF1E2934, GREY = 0xFF8B98A5, ON = 0xFF5BD18B;

    private LinearLayout appsBox;
    private TextView counter, updStatus, updBtn;
    private Updater.Release latest;
    private boolean busy;
    private final List<Row> rows = new ArrayList<>();

    private static class Row { AppList.Item item; TextView check; TextView name; }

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

        col.addView(Ui.text(this, "Ustawienia", 32, Color.WHITE, true));

        // --- informacje
        Config c = App.I.cfg;
        String ip = Ui.localIp();
        boolean overlay = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this);
        col.addView(section("Połączenie"));
        col.addView(info("Home Assistant", c.url() + "   ·   " + App.I.ha.status));
        col.addView(info("go2rtc", c.go2rtc().isEmpty() ? "nie używany" : c.go2rtc()));
        col.addView(info("Strona konfiguracji", "http://" + ip + ":" + ConfigServer.PORT + "   (token, kafelki, kamery)"));
        col.addView(info("Okienka i powiadomienia nad aplikacjami", overlay ? "włączone" : "brak zgody – nadaj przez adb lub Ustawienia Androida"));
        col.addView(info("Wersja", versionName()));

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
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.setMargins(0, 0, 0, dp(8));
            appsBox.addView(row, lp);
            rows.add(r);
        }
        refresh();
        if (!rows.isEmpty()) appsBox.getChildAt(0).requestFocus();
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
        counter.setText("Widoczne: " + shown + " z " + rows.size() + "   ·   OK – pokaż / ukryj");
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

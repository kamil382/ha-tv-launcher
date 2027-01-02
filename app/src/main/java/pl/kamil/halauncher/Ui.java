package pl.kamil.halauncher;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.Locale;

public final class Ui {
    private Ui() { }

    public static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    public static GradientDrawable rounded(Context c, int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    /** Podświetlenie fokusu pilota: biała ramka + lekkie powiększenie. */
    /**
     * Okienka nad aplikacjami. Od Androida 12 okno „nie do dotknięcia” system rysuje półprzezroczyste,
     * więc tam ta flaga odpada (na telewizorze nie ma dotyku, pilot i tak omija okienko).
     */
    static final int OVERLAY_FLAGS = android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            | android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            | (android.os.Build.VERSION.SDK_INT >= 31 ? 0 : android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);

    /** Powiększony, zaznaczony element nie jest przycinany przez kontener (także na jego odstępach). */
    public static void noClip(android.view.ViewGroup g) {
        g.setClipChildren(false);
        g.setClipToPadding(false);
    }

    public static void focusable(View v, GradientDrawable bg) { focusable(v, bg, 0, 0); }

    /** idle, idleColor – cienka ramka elementu, gdy nie jest zaznaczony. */
    public static void focusable(final View v, final GradientDrawable bg, final int idle, final int idleColor) {
        final Context c = v.getContext();
        v.setFocusable(true);
        v.setClickable(true);
        v.setBackground(bg);
        v.setOnFocusChangeListener((view, has) -> {
            bg.setStroke(has ? dp(c, 3) : idle, has ? Color.WHITE : idleColor);
            view.animate().scaleX(has ? 1.07f : 1f).scaleY(has ? 1.07f : 1f).setDuration(120).start();
            view.setElevation(has ? dp(c, 8) : 0);
        });
    }

    public static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    public static View notifyView(Context c, String title, String msg) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = dp(c, 18);
        box.setPadding(p, p, p, p);
        GradientDrawable bg = rounded(c, 0xEE1E2A36, 14);
        bg.setStroke(dp(c, 2), 0xFF41BDF5);
        box.setBackground(bg);
        box.setMinimumWidth(dp(c, 320));
        TextView t = text(c, title, 20, Color.WHITE, true);
        box.addView(t);
        if (msg != null && !msg.isEmpty()) {
            TextView m = text(c, msg, 16, 0xFFD0D8E0, false);
            m.setMaxWidth(dp(c, 520));
            m.setPadding(0, dp(c, 6), 0, 0);
            box.addView(m);
        }
        return box;
    }

    public static String localIp() {
        String ip = findIp();
        return ip == null ? "IP-telewizora" : ip;
    }

    /** Adres strony konfiguracji albo null, gdy nie ma sieci. */
    public static String configUrl() {
        String ip = findIp();
        return ip == null ? null : "http://" + ip + ":" + ConfigServer.PORT;
    }

    /** Adres w sieci domowej: najpierw kabel i Wi‑Fi, dopiero potem inne (np. VPN). */
    private static String findIp() {
        String other = null;
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                boolean home = ni.getName().startsWith("eth") || ni.getName().startsWith("wlan");
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (!(a instanceof Inet4Address) || a.isLoopbackAddress() || !a.isSiteLocalAddress()) continue;
                    if (home) return a.getHostAddress();
                    if (other == null) other = a.getHostAddress();
                }
            }
        } catch (Exception ignored) { }
        return other;
    }

    /** „5452 W” → liczba duża, jednostka mniejsza i szara. */
    public static CharSequence valueSpan(String text) {
        if (text == null) return "";
        int sp = text.lastIndexOf(' ');
        if (sp <= 0 || sp == text.length() - 1) return text;
        String num = text.substring(0, sp);
        try { Double.parseDouble(num.replace(',', '.')); } catch (Exception e) { return text; }
        android.text.SpannableString ss = new android.text.SpannableString(text);
        ss.setSpan(new android.text.style.RelativeSizeSpan(0.65f), sp, text.length(), 0);
        ss.setSpan(new android.text.style.ForegroundColorSpan(0xFF9AA7B4), sp, text.length(), 0);
        ss.setSpan(new android.text.style.StyleSpan(Typeface.NORMAL), sp, text.length(), 0);
        return ss;
    }

    /** Kolor ikony czujnika wg rodzaju i stanu. */
    public static int sensorColor(String id, String s, JSONObject a) {
        if (s == null || "unavailable".equals(s) || "unknown".equals(s)) return 0xFF5C6670;
        if (id.startsWith("binary_sensor.") || id.startsWith("input_boolean.") || id.startsWith("switch.") || id.startsWith("light."))
            return isOn(s) ? 0xFFFFC14D : 0xFF7F8A95;
        String dc = a.optString("device_class", "");
        String icon = a.optString("icon", "") + " " + TileIcon.auto(id, a);
        switch (dc) {
            case "temperature": return 0xFFFF8A50;
            case "humidity": case "moisture": return 0xFF4FC3F7;
            case "battery": {
                try { return Double.parseDouble(s) < 20 ? 0xFFFF5C5C : 0xFF66D17A; } catch (Exception e) { return 0xFF66D17A; }
            }
            case "power": case "energy": case "current": case "voltage": return 0xFFFFC14D;
        }
        if (icon.contains("solar")) return 0xFFFFC14D;
        if (icon.contains("fire")) return 0xFFFF8A50;
        if (icon.contains("battery")) return 0xFF66D17A;
        return 0xFF41BDF5;
    }

    /** Obraz z kamery w zachowanych proporcjach (czarne pasy zamiast rozciągania). */
    public static void fitVideo(final android.view.TextureView tv, final int vw, final int vh) {
        if (vw <= 0 || vh <= 0) return;
        final Runnable fit = () -> {
            float w = tv.getWidth(), h = tv.getHeight();
            if (w <= 0 || h <= 0) return;
            float k = Math.min(w / vw, h / vh);
            float sx = vw * k / w, sy = vh * k / h;
            if (sx > 0.985f && sy > 0.985f) { sx = 1f; sy = 1f; } // np. 1920×1088 – bez cienkich pasów
            android.graphics.Matrix m = new android.graphics.Matrix();
            m.setScale(sx, sy, w / 2, h / 2);
            tv.setTransform(m);
            tv.invalidate();
        };
        if (tv.getWidth() > 0) fit.run(); else tv.post(fit);
    }

    /** Stan czujnika dwustanowego wg rodzaju: drzwi → Otwarte / Zamknięte, ruch → Ruch / Brak ruchu itd. */
    private static String binaryText(boolean on, String dc) {
        switch (dc) {
            case "door": case "garage_door": case "window": case "opening": return on ? "Otwarte" : "Zamknięte";
            case "lock": return on ? "Otwarty" : "Zamknięty";
            case "motion": case "moving": return on ? "Ruch" : "Brak ruchu";
            case "occupancy": case "presence": return on ? "Obecność" : "Pusto";
            case "moisture": return on ? "Zalanie!" : "Sucho";
            case "smoke": return on ? "Dym!" : "Brak dymu";
            case "gas": case "carbon_monoxide": return on ? "Gaz!" : "W normie";
            case "problem": case "safety": case "tamper": return on ? "Problem" : "OK";
            case "battery": return on ? "Słaba" : "W normie";
            case "connectivity": return on ? "Połączono" : "Rozłączono";
            case "plug": return on ? "Podłączone" : "Odłączone";
            case "running": return on ? "Działa" : "Nie działa";
            case "battery_charging": return on ? "Ładuje się" : "Nie ładuje";
            default: return on ? "Wł." : "Wył.";
        }
    }

    // ---------- teksty stanów ----------

    public static boolean isOn(String s) {
        if (s == null) return false;
        switch (s) {
            case "on": case "open": case "opening": case "unlocked": case "playing": case "heat":
            case "cool": case "heat_cool": case "auto": case "dry": case "fan_only": case "home":
                return true;
            default:
                return false;
        }
    }

    public static String stateText(String id, String s, JSONObject a) {
        if (s == null) return "…";
        String domain = id.substring(0, id.indexOf('.'));
        if (s.equals("unavailable")) return "Niedostępne";
        if (s.equals("unknown")) return "—";
        switch (domain) {
            case "light":
                if ("on".equals(s) && a.has("brightness"))
                    return "Wł. " + Math.round(a.optDouble("brightness") / 2.55) + "%";
                break;
            case "climate": {
                String cur = a.has("current_temperature") ? num(a.optString("current_temperature")) + "°" : "";
                String tgt = a.has("temperature") && !a.isNull("temperature") ? " → " + num(a.optString("temperature")) + "°" : "";
                return (cur + tgt).isEmpty() ? tr(s) : cur + tgt;
            }
            case "binary_sensor":
                if ("on".equals(s) || "off".equals(s)) return binaryText("on".equals(s), a.optString("device_class", ""));
                break;
            case "cover":
                if (a.has("current_position")) return tr(s) + " " + a.optInt("current_position") + "%";
                break;
            case "scene": case "script": case "button": case "input_button":
                return "running".equals(s) || "on".equals(s) ? "Działa…" : "Uruchom";
            case "media_player":
                if (a.has("media_title")) return tr(s) + ": " + a.optString("media_title");
                break;
        }
        String unit = a.optString("unit_of_measurement", "");
        String v = num(s);
        if (!unit.isEmpty()) return v + " " + unit;
        return tr(v);
    }

    private static String num(String s) {
        try {
            double d = Double.parseDouble(s);
            if (d == Math.rint(d) && Math.abs(d) < 1e9) return String.valueOf((long) d);
            return String.format(Locale.US, "%.1f", d);
        } catch (Exception e) {
            return s;
        }
    }

    private static String tr(String s) {
        switch (s) {
            case "on": return "Wł.";
            case "off": return "Wył.";
            case "open": return "Otwarte";
            case "closed": return "Zamknięte";
            case "opening": return "Otwiera…";
            case "closing": return "Zamyka…";
            case "locked": return "Zamknięty";
            case "unlocked": return "Otwarty";
            case "home": return "W domu";
            case "not_home": return "Poza domem";
            case "playing": return "Odtwarza";
            case "paused": return "Pauza";
            case "idle": return "Bezczynny";
            case "standby": return "Czuwanie";
            case "heat": return "Grzanie";
            case "cool": return "Chłodzenie";
            case "auto": return "Auto";
            default: return s;
        }
    }
}

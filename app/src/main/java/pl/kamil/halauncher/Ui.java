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
    public static void focusable(final View v, final GradientDrawable bg) {
        final Context c = v.getContext();
        v.setFocusable(true);
        v.setClickable(true);
        v.setBackground(bg);
        v.setOnFocusChangeListener((view, has) -> {
            bg.setStroke(has ? dp(c, 3) : 0, Color.WHITE);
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
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && !a.isLoopbackAddress() && a.isSiteLocalAddress())
                        return a.getHostAddress();
                }
            }
        } catch (Exception ignored) { }
        return "IP-telewizora";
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

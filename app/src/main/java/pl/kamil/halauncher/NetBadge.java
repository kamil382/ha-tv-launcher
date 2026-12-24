package pl.kamil.halauncher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Znaczek sieci na górnym pasku: Wi-Fi z siłą sygnału, kabel albo brak połączenia. */
public final class NetBadge extends LinearLayout {
    static final int NONE = 0, WIFI = 1, CABLE = 2, OTHER = 3;

    /** Stan sieci w jednej chwili; pct = -1, gdy system nie podał siły sygnału. */
    static final class Net {
        int kind = NONE, pct = -1, dbm, mbps, mhz;

        /** Pełny opis do Ustawień. */
        String details() {
            switch (kind) {
                case WIFI:
                    return "Wi-Fi" + (pct < 0 ? "" : "   ·   sygnał " + pct + "% (" + dbm + " dBm)")
                            + (mhz <= 0 ? "" : "   ·   " + (mhz >= 5925 ? "6" : mhz >= 4900 ? "5" : "2,4") + " GHz")
                            + (mbps <= 0 ? "" : "   ·   " + mbps + " Mb/s");
                case CABLE: return "kabel (Ethernet)";
                case OTHER: return "połączono";
                default: return "brak połączenia";
            }
        }
    }

    @SuppressWarnings("deprecation")
    static Net read(Context c) {
        Net n = new Net();
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            n.kind = kind(cm, cm.getActiveNetwork());
            // Wi-Fi bez internetu bywa „nieaktywne”, a Home Assistant i tak przez nie działa
            if (n.kind == NONE) for (Network w : cm.getAllNetworks()) if ((n.kind = kind(cm, w)) != NONE) break;
            if (n.kind != WIFI) return n;
            WifiInfo i = ((WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE)).getConnectionInfo();
            if (i == null) return n;
            n.mbps = i.getLinkSpeed();
            n.mhz = i.getFrequency();
            n.dbm = i.getRssi();
            if (n.dbm < 0 && n.dbm > -127) n.pct = percent(n.dbm);
        } catch (Exception ignored) { } // pasek ma działać nawet na dziwnym systemie
        return n;
    }

    /** Skala jak w Androidzie: -55 dBm i lepiej = 100%, -100 dBm = 0%. */
    static int percent(int dbm) { return Math.max(0, Math.min(100, (dbm + 100) * 100 / 45)); }

    private static int kind(ConnectivityManager cm, Network w) {
        NetworkCapabilities k = w == null ? null : cm.getNetworkCapabilities(w);
        if (k == null) return NONE;
        if (k.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return WIFI;
        if (k.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return CABLE;
        return OTHER;
    }

    private final Icon icon;
    private final TextView text;
    private String shown;

    NetBadge(Context c) {
        super(c);
        setGravity(Gravity.CENTER_VERTICAL);
        icon = new Icon(c);
        addView(icon, new LayoutParams(Ui.dp(c, 24), Ui.dp(c, 20)));
        text = Ui.text(c, "", 14, Color.WHITE, false);
        text.setSingleLine(true);
        text.setPadding(Ui.dp(c, 7), 0, 0, 0);
        addView(text, new LayoutParams(-2, -2));
    }

    void refresh() { show(read(getContext())); }

    void show(Net n) {
        String key = n.kind + "/" + n.pct;
        if (key.equals(shown)) return;
        shown = key;
        int color = n.kind == NONE ? 0xFFE57373
                : n.kind == WIFI && n.pct >= 0 && n.pct < 25 ? 0xFFE57373
                : n.kind == WIFI && n.pct >= 0 && n.pct < 50 ? 0xFFE0A050 : 0xFFCFD8E0;
        icon.set(n, color);
        text.setTextColor(color);
        text.setText(n.kind == NONE ? "brak sieci" : n.kind == CABLE ? "kabel" : n.kind == OTHER ? "sieć"
                : n.pct < 0 ? "Wi-Fi" : n.pct + "%");
        setContentDescription(n.details());
    }

    /** Wachlarz Wi-Fi (kropka i 3 łuki), gniazdo sieciowe albo przekreślony wachlarz. */
    private static final class Icon extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private int kind, lit, color;

        Icon(Context c) { super(c); }

        void set(Net n, int color) {
            kind = n.kind;
            this.color = color;
            lit = kind == NONE ? 0 : n.pct < 0 ? 3 : n.pct >= 75 ? 3 : n.pct >= 50 ? 2 : n.pct >= 25 ? 1 : 0;
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), s = h * 0.115f;
            p.setStrokeWidth(s);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(color);
            if (kind == CABLE) {
                p.setStyle(Paint.Style.STROKE);
                float l = w * 0.16f, t = h * 0.12f, b = h * 0.88f;
                r.set(l, t, w - l, b);
                c.drawRoundRect(r, s, s, p);
                for (int i = 0; i < 4; i++) {
                    float x = l + (w - 2 * l) * (i + 1) / 5f;
                    c.drawLine(x, t + s * 1.6f, x, t + h * 0.32f, p);
                }
                return;
            }
            float x = w / 2, y = h * 0.86f;
            for (int i = 1; i <= 3; i++) {
                float rad = h * 0.25f * i;
                p.setStyle(Paint.Style.STROKE);
                p.setAlpha(i <= lit ? 255 : 70);
                r.set(x - rad, y - rad, x + rad, y + rad);
                c.drawArc(r, 225, 90, false, p);
            }
            p.setStyle(Paint.Style.FILL);
            p.setAlpha(kind == NONE ? 70 : 255);
            c.drawCircle(x, y, s * 0.95f, p);
            if (kind == NONE) {
                p.setAlpha(255);
                p.setStyle(Paint.Style.STROKE);
                c.drawLine(w * 0.2f, h * 0.1f, w * 0.8f, h * 0.92f, p);
            }
        }
    }
}

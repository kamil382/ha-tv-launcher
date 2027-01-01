package pl.kamil.halauncher;

import android.content.Context;
import android.content.Intent;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.os.Build;

import java.util.LinkedHashMap;
import java.util.Map;

/** Wejścia telewizora (HDMI, AV…). Przystawki ich nie mają – lista jest wtedy pusta. */
final class TvInputs {
    private TvInputs() { }

    /** Identyfikator → nazwa. */
    static Map<String, String> list(Context c) {
        Map<String, String> m = new java.util.TreeMap<>();
        try {
            TvInputManager tm = (TvInputManager) c.getSystemService(Context.TV_INPUT_SERVICE);
            if (tm == null) return m;
            for (TvInputInfo i : tm.getTvInputList()) {
                if (!i.isPassthroughInput() || i.getParentId() != null) continue; // urządzenia CEC wiszą pod swoim HDMI
                CharSequence n = null;
                if (Build.VERSION.SDK_INT >= 24) n = i.loadCustomLabel(c);
                String label = String.valueOf(i.loadLabel(c));
                m.put(i.getId(), n == null || n.length() == 0 || n.toString().equals(label) ? label : label + " (" + n + ")");
            }
        } catch (Exception ignored) { }
        // kolejność wg nazwy: HDMI 1, HDMI 2…
        Map<String, String> out = new LinkedHashMap<>();
        java.util.List<Map.Entry<String, String>> l = new java.util.ArrayList<>(m.entrySet());
        java.util.Collections.sort(l, (a, b) -> a.getValue().compareToIgnoreCase(b.getValue()));
        for (Map.Entry<String, String> e : l) out.put(e.getKey(), e.getValue());
        return out;
    }

    static boolean open(Context c, String id) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(id)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            // gdy pasuje kilka aplikacji, bez pytania bierz telewizyjną od producenta
            for (android.content.pm.ResolveInfo r : c.getPackageManager().queryIntentActivities(i, 0))
                if ((r.activityInfo.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0) {
                    i.setPackage(r.activityInfo.packageName);
                    break;
                }
            c.startActivity(i);
            return true;
        } catch (Exception e) { return false; }
    }
}

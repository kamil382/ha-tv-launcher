package pl.kamil.halauncher;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Lista aplikacji do uruchomienia (Android TV + zwykłe), bez tego launchera. */
public final class AppList {
    private AppList() { }

    public static class Item {
        public String label, pkg, cls;
        public boolean leanback;
        public Drawable banner, icon;
    }

    private static final Map<String, Drawable[]> ICONS = new java.util.concurrent.ConcurrentHashMap<>();

    /** Czyści pamięć ikon (po instalacji / aktualizacji aplikacji). */
    public static void clearIcons(String pkg) {
        if (pkg == null) ICONS.clear(); else ICONS.remove(pkg);
    }

    public static List<Item> load(Context c, boolean withIcons) {
        PackageManager pm = c.getPackageManager();
        Map<String, Item> map = new LinkedHashMap<>();
        add(c, pm, map, Intent.CATEGORY_LEANBACK_LAUNCHER, true, withIcons);
        add(c, pm, map, Intent.CATEGORY_LAUNCHER, false, withIcons);
        List<Item> list = new ArrayList<>(map.values());
        Collections.sort(list, (x, y) -> x.label.compareToIgnoreCase(y.label));
        final List<String> order = App.I.cfg.appOrder();
        if (!order.isEmpty()) {
            Collections.sort(list, (x, y) -> Integer.compare(rank(order, x.pkg), rank(order, y.pkg))); // stabilne
        }
        return list;
    }

    /** Osobna kopia dla każdego widoku – jedna ikona nie może być naraz w kilku miejscach (zły rozmiar). */
    private static Drawable copy(Drawable d) {
        if (d == null) return null;
        Drawable.ConstantState cs = d.getConstantState();
        return cs != null ? cs.newDrawable().mutate() : d;
    }

    private static int rank(List<String> order, String pkg) {
        int i = order.indexOf(pkg);
        return i < 0 ? Integer.MAX_VALUE : i;
    }

    private static void add(Context c, PackageManager pm, Map<String, Item> map, String category,
                            boolean leanback, boolean withIcons) {
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(category);
        for (ResolveInfo ri : pm.queryIntentActivities(i, 0)) {
            ActivityInfo ai = ri.activityInfo;
            if (ai.packageName.equals(c.getPackageName()) || map.containsKey(ai.packageName)) continue;
            Item it = new Item();
            it.pkg = ai.packageName;
            it.cls = ai.name;
            it.leanback = leanback;
            it.label = String.valueOf(ri.loadLabel(pm));
            if (withIcons) {
                Drawable[] cached = ICONS.get(it.pkg);
                if (cached == null) {
                    cached = new Drawable[2];
                    try {
                        cached[0] = ai.loadBanner(pm);
                        if (cached[0] == null) cached[0] = ai.applicationInfo.loadBanner(pm);
                        if (cached[0] == null) cached[1] = ri.loadIcon(pm);
                    } catch (Throwable ignored) { }
                    ICONS.put(it.pkg, cached);
                }
                it.banner = copy(cached[0]);
                it.icon = copy(cached[1]);
            }
            map.put(it.pkg, it);
        }
    }
}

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
                try {
                    it.banner = ai.loadBanner(pm);
                    if (it.banner == null) it.banner = ai.applicationInfo.loadBanner(pm);
                    if (it.banner == null) it.icon = ri.loadIcon(pm);
                } catch (Exception ignored) { }
            }
            map.put(it.pkg, it);
        }
    }
}

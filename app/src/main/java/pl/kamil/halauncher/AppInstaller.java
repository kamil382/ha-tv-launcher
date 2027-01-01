package pl.kamil.halauncher;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;

import java.util.ArrayList;
import java.util.List;

/**
 * Lista dodatkowych aplikacji do zainstalowania razem z launcherem.
 * Linia: „Nazwa | źródło | pakiet”, gdzie źródło to link do APK (np. z folderu www w HA: {HA}/local/…)
 * albo play:<pakiet> (strona w sklepie Google Play).
 */
public final class AppInstaller {
    private AppInstaller() { }

    /** Wbudowane pozycje; nowe dopisywane raz do zapisanych list. Dodawaj tylko na końcu: wersja = liczba pozycji. */
    public static final String[] DEFAULT_LINES = {
            "Delta Media Player | https://www.deltamediaplayer.com/playercode/download/DeltaMediaPlayer-4.2.4.apk | com.dmp",
            "SmartTube | https://github.com/yuliskov/SmartTube/releases/download/latest/smarttube_stable.apk | org.smarttube.stable",
            "Aurora Store (aktualizacje bez konta Google) | https://f-droid.org/repo/com.aurora.store_76.apk | com.aurora.store",
            "APKPure (sklep z aplikacjami) | https://d.apkpure.com/b/APK/com.apkpure.aegon?version=latest | com.apkpure.aegon",
            "Amazon Luna (z APKPure) | https://d.apkpure.com/b/APK/com.amazon.spiderpork?version=latest | com.amazon.spiderpork",
            "Uptodown (sklep z aplikacjami) | https://d.apkpure.com/b/APK/com.uptodown?version=latest | com.uptodown",
    };
    public static final int DEFAULTS_VERSION = DEFAULT_LINES.length;
    public static final String DEFAULT = android.text.TextUtils.join("\n", DEFAULT_LINES);
    static final String OLD_DEFAULT_SRC = "{HA}/local/apk/DeltaMediaPlayer-4_2_4.apk";

    public static class Entry {
        public String name, src, pkg;
        public boolean play() { return src.startsWith("play:"); }
        public String url(Config c) { return src.replace("{HA}", c.url()); }
    }

    public static List<Entry> list(Config c) {
        List<Entry> out = new ArrayList<>();
        for (String line : c.installList().split("\\r?\\n")) {
            line = line.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            String[] p = line.split("\\|");
            Entry e = new Entry();
            if (p.length == 1) { e.src = p[0].trim(); e.name = e.src; }
            else { e.name = p[0].trim(); e.src = p[1].trim(); }
            if (p.length >= 3) e.pkg = p[2].trim();
            if (e.play() && (e.pkg == null || e.pkg.isEmpty())) e.pkg = e.src.substring(5).trim();
            if (!e.src.isEmpty()) out.add(e);
        }
        return out;
    }

    /** Wersja zainstalowanej aplikacji albo null. */
    public static String installedVersion(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty()) return null;
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(pkg, 0);
            return pi.versionName != null ? pi.versionName : "?";
        } catch (Exception e) {
            return null;
        }
    }

    public static void openPlay(Context c, String pkg) {
        try {
            c.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + pkg))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            c.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=" + pkg))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
    }
}

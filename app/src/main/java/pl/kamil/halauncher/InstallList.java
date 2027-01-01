package pl.kamil.halauncher;

/** Wbudowane pozycje instalatora i dopasowanie do nich zapisanej listy. Bez zależności od Androida – do sprawdzania na sucho. */
final class InstallList {
    private InstallList() { }

    /** Nowe dodawaj tylko na końcu, a wycofaną zastąp pustym "" i dopisz do RETIRED – miejsce w tablicy to numer wersji listy. */
    private static final String[] LINES = {
            "Delta Media Player | https://www.deltamediaplayer.com/playercode/download/DeltaMediaPlayer-4.2.4.apk | com.dmp",
            "SmartTube | https://github.com/yuliskov/SmartTube/releases/download/latest/smarttube_stable.apk | org.smarttube.stable",
            "Aurora Store (aktualizacje bez konta Google) | https://f-droid.org/repo/com.aurora.store_76.apk | com.aurora.store",
            "", // APKPure
            "", // Amazon Luna
            "Uptodown (sklep z aplikacjami) | https://d.apkpure.com/b/APK/com.uptodown?version=latest | com.uptodown",
            "", // wycofanie APKPure i Luny
    };
    private static final String[] RETIRED = {
            "APKPure (sklep z aplikacjami) | https://d.apkpure.com/b/APK/com.apkpure.aegon?version=latest | com.apkpure.aegon",
            "Amazon Luna (z APKPure) | https://d.apkpure.com/b/APK/com.amazon.spiderpork?version=latest | com.amazon.spiderpork",
    };
    static final int VERSION = LINES.length;
    static final String DEFAULT = update("", 0);

    /** Lista zapisana w wersji from: bez pozycji wycofanych (zmienione przez użytkownika zostają) i z dodanymi później. */
    static String update(String list, int from) {
        StringBuilder sb = new StringBuilder();
        for (String line : list.trim().split("\\r?\\n")) {
            boolean old = false;
            for (String r : RETIRED) old |= r.equals(line.trim());
            if (!old && !(line.isEmpty() && sb.length() == 0)) sb.append(sb.length() > 0 ? "\n" : "").append(line);
        }
        for (int i = from; i < LINES.length; i++) {
            if (LINES[i].isEmpty() || list.contains(LINES[i].substring(LINES[i].lastIndexOf('|') + 1).trim())) continue;
            sb.append(sb.length() > 0 ? "\n" : "").append(LINES[i]);
        }
        return sb.toString();
    }
}

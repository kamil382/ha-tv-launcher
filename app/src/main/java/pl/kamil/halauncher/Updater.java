package pl.kamil.halauncher;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Aktualizacje z GitHub Releases (kamil382/ha-tv-launcher). Numer wydania vN.N.X = versionCode X. */
public final class Updater {
    private Updater() { }

    public static final String REPO = "kamil382/ha-tv-launcher";

    public static class Release {
        public int code;
        public String tag, apkUrl;
        public long size;
    }

    public interface CheckCallback { void onResult(Release latest, String error); }
    public interface ProgressCallback { void onProgress(int percent); void onDone(String error); }

    /** Najnowsza znaleziona wersja (0 = nie sprawdzano / brak). */
    public static volatile int latestCode;

    private static final Handler H = new Handler(Looper.getMainLooper());
    static final OkHttpClient HTTP = Tls.apply(new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS))
            .build();

    public static int currentCode(Context c) {
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return Build.VERSION.SDK_INT >= 28 ? (int) pi.getLongVersionCode() : pi.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    public static String currentName(Context c) {
        try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName; }
        catch (Exception e) { return "?"; }
    }

    public static void check(final CheckCallback cb) {
        new Thread(() -> {
            Release r = null;
            String err = null;
            try {
                Request req = new Request.Builder()
                        .url("https://api.github.com/repos/" + REPO + "/releases/latest")
                        .header("Accept", "application/vnd.github+json")
                        .header("User-Agent", "ha-tv-launcher")
                        .build();
                try (Response resp = HTTP.newCall(req).execute()) {
                    if (!resp.isSuccessful() || resp.body() == null) throw new Exception("GitHub: HTTP " + resp.code());
                    JSONObject o = new JSONObject(resp.body().string());
                    r = new Release();
                    r.tag = o.optString("tag_name");
                    String num = r.tag.substring(r.tag.lastIndexOf('.') + 1);
                    r.code = Integer.parseInt(num.replaceAll("[^0-9]", ""));
                    JSONArray assets = o.optJSONArray("assets");
                    if (assets != null) for (int i = 0; i < assets.length(); i++) {
                        JSONObject a = assets.getJSONObject(i);
                        if (a.optString("name").endsWith(".apk")) {
                            r.apkUrl = a.optString("browser_download_url");
                            r.size = a.optLong("size");
                        }
                    }
                    if (r.apkUrl == null) throw new Exception("brak pliku APK w wydaniu");
                    latestCode = r.code;
                }
            } catch (Exception e) {
                r = null;
                err = e.getMessage() != null ? e.getMessage() : e.toString();
            }
            final Release fr = r;
            final String fe = err;
            H.post(() -> cb.onResult(fr, fe));
        }, "update-check").start();
    }

    /** Pobiera APK prosto do sesji PackageInstaller i zatwierdza instalację. */
    public static void install(final Context ctx, final Release r, final ProgressCallback cb) {
        installApk(ctx, r.apkUrl, r.size, ctx.getPackageName(), cb);
    }

    /** Dowolny APK z linku. pkg = oczekiwany pakiet (Android odrzuci plik z inną aplikacją w środku) albo null. */
    public static void installApk(final Context ctx, final String apkUrl, final long sizeHint, final String pkg,
                                  final ProgressCallback cb) {
        final Context c = ctx.getApplicationContext();
        new Thread(() -> {
            String err = null;
            PackageInstaller.Session session = null;
            try {
                PackageInstaller pi = c.getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams params =
                        new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                if (pkg != null && !pkg.isEmpty()) {
                    params.setAppPackageName(pkg);
                    if (Build.VERSION.SDK_INT >= 31 && pkg.equals(c.getPackageName()))
                        params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
                }
                int id = pi.createSession(params);
                session = pi.openSession(id);

                Request req = new Request.Builder().url(apkUrl).header("User-Agent", "ha-tv-launcher").build();
                try (Response resp = HTTP.newCall(req).execute()) {
                    ResponseBody body = resp.body();
                    if (!resp.isSuccessful() || body == null)
                        throw new Exception(resp.code() == 404 ? "nie ma pliku pod tym adresem (404)" : "pobieranie: HTTP " + resp.code());
                    if (body.contentType() != null && "html".equals(body.contentType().subtype()))
                        throw new Exception("serwis nie wydał pliku APK, tylko stronę WWW – pobierz w przeglądarce");
                    long total = body.contentLength() > 0 ? body.contentLength() : sizeHint;
                    try (InputStream in = body.byteStream();
                         OutputStream out = session.openWrite("app.apk", 0, total > 0 ? total : -1)) {
                        byte[] buf = new byte[64 * 1024];
                        long done = 0;
                        int n, last = -1;
                        while ((n = in.read(buf)) > 0) {
                            out.write(buf, 0, n);
                            done += n;
                            if (total > 0) {
                                final int pct = (int) (done * 100 / total);
                                if (pct != last) { last = pct; H.post(() -> cb.onProgress(pct)); }
                            }
                        }
                        session.fsync(out);
                    }
                }

                int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                PendingIntent status = PendingIntent.getBroadcast(c, 7,
                        new Intent(c, InstallReceiver.class), flags);
                session.commit(status.getIntentSender());
                session.close();
                session = null;
            } catch (Exception e) {
                err = e.getMessage() != null ? e.getMessage() : e.toString();
                if (session != null) { try { session.abandon(); } catch (Exception ignored) { } }
            }
            final String fe = err;
            H.post(() -> cb.onDone(fe));
        }, "update-install").start();
    }
}

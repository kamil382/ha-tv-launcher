package pl.kamil.halauncher;

import android.content.Context;

import java.io.InputStream;
import java.security.KeyStore;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

import okhttp3.OkHttpClient;

/**
 * HTTPS na starych Androidach: najpierw zaufane certyfikaty systemu, a gdy system nie zna serwera –
 * aktualne certyfikaty główne dołączone do aplikacji (res/raw/extra_roots.pem, z listy Mozilli).
 */
public final class Tls {
    private Tls() { }

    private static X509TrustManager combined;
    /** Do wyświetlenia w Ustawieniach. */
    public static volatile String status = "nie wczytano";
    private static SSLContext ctx;

    public static synchronized OkHttpClient.Builder apply(OkHttpClient.Builder b) {
        try {
            if (combined == null) init(App.I);
            if (combined != null) b.sslSocketFactory(ctx.getSocketFactory(), combined);
        } catch (Throwable e) {
            status = "błąd: " + e;
        }
        return b;
    }

    private static void init(Context c) throws Exception {
        final X509TrustManager system = tm(null);

        KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
        ks.load(null, null);
        // każdy certyfikat osobno – jeden uszkodzony nie psuje reszty
        String all;
        try (InputStream in = c.getResources().openRawResource(R.raw.extra_roots)) {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            all = bo.toString("US-ASCII");
        }
        CertificateFactory cf = CertificateFactory.getInstance("X.509");
        int ok = 0, bad = 0, from = 0;
        while (true) {
            int a = all.indexOf("-----BEGIN CERTIFICATE-----", from);
            if (a < 0) break;
            int z = all.indexOf("-----END CERTIFICATE-----", a);
            if (z < 0) break;
            z += "-----END CERTIFICATE-----".length();
            from = z;
            try {
                String b64 = all.substring(a + 27, z - 25).replaceAll("\\s", "");
                byte[] der = android.util.Base64.decode(b64, android.util.Base64.DEFAULT);
                ks.setCertificateEntry("extra" + ok, cf.generateCertificate(new java.io.ByteArrayInputStream(der)));
                ok++;
            } catch (Exception e) {
                bad++;
            }
        }
        status = "system + " + ok + " dołączonych" + (bad > 0 ? " (" + bad + " pominiętych)" : "");
        final X509TrustManager extra = tm(ks);

        combined = new X509TrustManager() {
            @Override public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                system.checkClientTrusted(chain, authType);
            }
            @Override public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                try {
                    system.checkServerTrusted(chain, authType);
                } catch (CertificateException e) {
                    extra.checkServerTrusted(chain, authType); // drugi zestaw – nowe certyfikaty główne
                }
            }
            @Override public X509Certificate[] getAcceptedIssuers() {
                List<X509Certificate> all = new ArrayList<>();
                for (X509Certificate x : system.getAcceptedIssuers()) all.add(x);
                for (X509Certificate x : extra.getAcceptedIssuers()) all.add(x);
                return all.toArray(new X509Certificate[0]);
            }
        };
        ctx = SSLContext.getInstance("TLS");
        ctx.init(null, new TrustManager[]{combined}, null);
    }

    private static X509TrustManager tm(KeyStore ks) throws Exception {
        TrustManagerFactory f = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        f.init(ks);
        for (TrustManager t : f.getTrustManagers()) if (t instanceof X509TrustManager) return (X509TrustManager) t;
        throw new IllegalStateException("brak X509TrustManager");
    }
}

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
    private static SSLContext ctx;

    public static synchronized OkHttpClient.Builder apply(OkHttpClient.Builder b) {
        try {
            if (combined == null) init(App.I);
            if (combined != null) b.sslSocketFactory(ctx.getSocketFactory(), combined);
        } catch (Throwable ignored) { }
        return b;
    }

    private static void init(Context c) throws Exception {
        final X509TrustManager system = tm(null);

        KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
        ks.load(null, null);
        try (InputStream in = c.getResources().openRawResource(R.raw.extra_roots)) {
            Collection<? extends java.security.cert.Certificate> certs =
                    CertificateFactory.getInstance("X.509").generateCertificates(in);
            int i = 0;
            for (java.security.cert.Certificate cert : certs) ks.setCertificateEntry("extra" + (i++), cert);
        }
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

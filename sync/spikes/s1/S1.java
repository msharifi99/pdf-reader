import java.io.FileInputStream;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URL;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;

/**
 * Spike S1: can Android 4.2 (API 17) reach the Quire Server over HTTPS?
 * Runs each URL three ways: platform defaults, TLS 1.2 on + system roots, TLS 1.2 on + bundled roots.
 * Uses the same javax.net.ssl stack the e-ink app will use. See sync/spikes/s1/README.md.
 * Usage: dalvikvm -cp s1.jar S1 <roots.pem> <url>...
 */
public final class S1 {
    public static void main(String[] args) throws Exception {
        SSLSocketFactory platform = HttpsURLConnection.getDefaultSSLSocketFactory();
        SSLContext sys = SSLContext.getInstance("TLSv1.2");
        sys.init(null, null, null);
        SSLContext bundled = SSLContext.getInstance("TLSv1.2");
        bundled.init(null, trust(args[0]), null);
        for (int i = 1; i < args.length; i++) {
            URL url = new URL(args[i]);
            run("platform-default", url, platform);
            run("tls12+system-roots", url, new Tls12(sys.getSocketFactory()));
            run("tls12+bundled-roots", url, new Tls12(bundled.getSocketFactory()));
        }
    }

    static javax.net.ssl.TrustManager[] trust(String pemPath) throws Exception {
        KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
        ks.load(null, null);
        InputStream in = new FileInputStream(pemPath);
        Collection<? extends Certificate> certs = CertificateFactory.getInstance("X.509").generateCertificates(in);
        in.close();
        int n = 0;
        for (Certificate c : certs) ks.setCertificateEntry("root" + n++, c);
        System.out.println("bundled roots: " + n);
        TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(ks);
        return tmf.getTrustManagers();
    }

    static void run(String mode, URL url, SSLSocketFactory f) {
        long t0 = System.currentTimeMillis();
        try {
            HttpsURLConnection c = (HttpsURLConnection) url.openConnection();
            c.setSSLSocketFactory(f);
            c.setConnectTimeout(15000);
            c.setReadTimeout(15000);
            int code = c.getResponseCode();
            String issuer = ((X509Certificate) c.getServerCertificates()[c.getServerCertificates().length - 1]).getIssuerDN().getName();
            System.out.println("OK   " + mode + " " + url + " -> HTTP " + code + " " + c.getCipherSuite()
                    + " top-issuer=[" + issuer + "] " + (System.currentTimeMillis() - t0) + "ms");
            c.disconnect();
        } catch (Throwable e) {
            Throwable r = e;
            while (r.getCause() != null) r = r.getCause();
            System.out.println("FAIL " + mode + " " + url + " -> " + e + (r != e ? " / root cause: " + r : ""));
        }
    }

    /** Turns on every protocol and cipher suite the platform supports (API 16-19 ship TLS 1.1/1.2 disabled). */
    static final class Tls12 extends SSLSocketFactory {
        private final SSLSocketFactory d;
        Tls12(SSLSocketFactory d) { this.d = d; }
        private Socket on(Socket s) {
            if (s instanceof SSLSocket) {
                SSLSocket ss = (SSLSocket) s;
                List<String> p = new ArrayList<String>();
                for (String x : ss.getSupportedProtocols()) if (x.startsWith("TLSv1")) p.add(x);
                ss.setEnabledProtocols(p.toArray(new String[0]));
                List<String> cs = new ArrayList<String>();
                for (String x : ss.getSupportedCipherSuites()) if (!x.contains("_anon_") && !x.contains("NULL") && !x.contains("EXPORT")) cs.add(x);
                ss.setEnabledCipherSuites(cs.toArray(new String[0]));
            }
            return s;
        }
        @Override public String[] getDefaultCipherSuites() { return d.getDefaultCipherSuites(); }
        @Override public String[] getSupportedCipherSuites() { return d.getSupportedCipherSuites(); }
        @Override public Socket createSocket(Socket s, String h, int p, boolean a) throws java.io.IOException { return on(d.createSocket(s, h, p, a)); }
        @Override public Socket createSocket(String h, int p) throws java.io.IOException { return on(d.createSocket(h, p)); }
        @Override public Socket createSocket(String h, int p, InetAddress l, int lp) throws java.io.IOException { return on(d.createSocket(h, p, l, lp)); }
        @Override public Socket createSocket(InetAddress h, int p) throws java.io.IOException { return on(d.createSocket(h, p)); }
        @Override public Socket createSocket(InetAddress h, int p, InetAddress l, int lp) throws java.io.IOException { return on(d.createSocket(h, p, l, lp)); }
    }
}

package app.quire.eink.sync;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URL;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;

/**
 * HTTP API v1 over HttpURLConnection. HTTPS uses {@link #tls}: TLS 1.1/1.2 switched on (off by default before API 20)
 * and trust in the bundled roots (assets/sync/roots.pem: ISRG X1/X2, GTS R1/R3/R4), which Android 4.2 lacks (spike S1).
 * Blocking: call from the sync thread.
 */
public final class Api {
    /** Why a call failed. */
    public static final class Failure extends Exception {
        public static final int OFFLINE = 0, UNAUTHORIZED = 1, SERVER = 2, CANCELLED = 3;
        public final int kind, status;

        Failure(int kind, int status, String message) {
            super(message);
            this.kind = kind;
            this.status = status;
        }

        static Failure offline(Throwable t) { return new Failure(OFFLINE, 0, "Can't reach the server (" + t.getMessage() + ")."); }

        public String userMessage() {
            switch (kind) {
                case UNAUTHORIZED: return "This Device was revoked on the server.";
                case CANCELLED: return "Cancelled.";
                case SERVER: return "The server said " + getMessage() + " (" + status + ").";
                default: return getMessage();
            }
        }
    }

    private static volatile SSLSocketFactory tls;

    /** Load the bundled roots once (from assets). */
    public static synchronized void initTls(InputStream pem) throws Exception {
        if (tls != null) return;
        KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
        ks.load(null, null);
        int n = 0;
        for (Certificate c : CertificateFactory.getInstance("X.509").generateCertificates(pem)) ks.setCertificateEntry("root" + n++, c);
        TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(ks);
        SSLContext ctx = SSLContext.getInstance("TLSv1.2");
        ctx.init(null, tmf.getTrustManagers(), null);
        tls = new Tls12(ctx.getSocketFactory());
    }

    public final String base;
    private final String token;

    public Api(String base, String token) {
        this.base = base.replaceAll("/+$", "");
        this.token = token;
    }

    static HttpURLConnection open(String url, String method, int readTimeoutMs) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        if (c instanceof HttpsURLConnection && tls != null) ((HttpsURLConnection) c).setSSLSocketFactory(tls);
        c.setRequestMethod(method);
        c.setConnectTimeout(10000);
        c.setReadTimeout(readTimeoutMs);
        c.setUseCaches(false);
        c.setRequestProperty("Connection", "close");   // the API 17 stack mishandles reused connections after a POST
        return c;
    }

    HttpURLConnection authed(String path, String method, int readTimeoutMs) throws IOException {
        HttpURLConnection c = open(base + path, method, readTimeoutMs);
        c.setRequestProperty("Authorization", "Bearer " + token);
        return c;
    }

    static byte[] readAll(InputStream in, int max) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        try {
            while ((n = in.read(buf)) > 0) {
                o.write(buf, 0, n);
                if (o.size() > max) throw new IOException("response too large");
            }
        } finally { in.close(); }
        return o.toByteArray();
    }

    /** Status check, then the body as JSON. */
    static Object json(HttpURLConnection c) throws Failure {
        try {
            int code = c.getResponseCode();
            if (code == 401) throw new Failure(Failure.UNAUTHORIZED, 401, "unauthorized");
            if (code >= 400) {
                String msg = "an error";
                try {
                    Object e = Json.parse(new String(readAll(c.getErrorStream(), 1 << 16), "UTF-8"));
                    Object m = Json.get(e, "message") != null ? Json.get(e, "message") : Json.get(e, "error");
                    if (m instanceof String) msg = (String) m;
                } catch (Exception ignored) {}
                throw new Failure(Failure.SERVER, code, msg);
            }
            if (code == 204) return null;
            // shortcut: whole body in memory (a 500-record page is well under 2 MB); stream with JsonReader if pages grow.
            return Json.parse(new String(readAll(c.getInputStream(), 16 << 20), "UTF-8"));
        } catch (IOException e) {
            throw Failure.offline(e);
        } catch (IllegalArgumentException e) {
            throw new Failure(Failure.SERVER, 0, "a reply Quire can't read");
        } finally { c.disconnect(); }
    }

    static Object send(HttpURLConnection c, Object body) throws Failure {
        try {
            byte[] b = Json.write(body).getBytes("UTF-8");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            c.setFixedLengthStreamingMode(b.length);
            OutputStream o = c.getOutputStream();
            o.write(b);
            o.close();
        } catch (IOException e) {
            c.disconnect();
            throw Failure.offline(e);
        }
        return json(c);
    }

    /** True when {@code base}/healthz answers quickly (used to prefer the home address). */
    public static boolean reachable(String base) {
        HttpURLConnection c = null;
        try {
            c = open(base.replaceAll("/+$", "") + "/healthz", "GET", 2500);
            c.setConnectTimeout(2500);
            return c.getResponseCode() == 200;
        } catch (IOException e) {
            return false;
        } finally { if (c != null) c.disconnect(); }
    }

    /** {device_id, token}. */
    public static Object pair(String base, String code, String deviceName) throws Failure {
        try {
            return send(open(base.replaceAll("/+$", "") + "/api/v1/pair", "POST", 30000), Json.map("code", code, "device_name", deviceName, "kind", "eink"));
        } catch (IOException e) {
            throw Failure.offline(e);
        }
    }

    public Object sync(long cursor, String hlc, List<Object> ops) throws Failure {
        try {
            return send(authed("/api/v1/sync", "POST", 60000), Json.map("cursor", cursor, "hlc", hlc, "ops", ops));
        } catch (IOException e) {
            throw Failure.offline(e);
        }
    }

    /** POST /uploads: {book_id} when the server has the file already, else {upload_id, chunk_size, received}. */
    public Object uploadStart(String sha256, long size, String format, Map<String, Object> metadata) throws Failure {
        try {
            return send(authed("/api/v1/uploads", "POST", 60000), Json.map("sha256", sha256, "size", size, "format", format, "metadata", metadata));
        } catch (IOException e) {
            throw Failure.offline(e);
        }
    }

    /** One chunk, streamed from the file (a 32 MB chunk never sits in the 48 MB heap). */
    public void uploadChunk(String upload, long n, File file, long offset, long len, AtomicBoolean cancel) throws Failure {
        HttpURLConnection c = null;
        RandomAccessFile f = null;
        try {
            c = authed("/api/v1/uploads/" + upload + "/chunks/" + n, "PUT", 120000);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/octet-stream");
            c.setFixedLengthStreamingMode((int) len);
            f = new RandomAccessFile(file, "r");
            f.seek(offset);
            OutputStream o = c.getOutputStream();
            byte[] buf = new byte[64 * 1024];
            long left = len;
            while (left > 0) {
                if (cancel.get()) throw new Failure(Failure.CANCELLED, 0, "cancelled");
                int r = f.read(buf, 0, (int) Math.min(buf.length, left));
                if (r < 0) throw new IOException("file shrank");
                o.write(buf, 0, r);
                left -= r;
            }
            o.close();
        } catch (IOException e) {
            if (c != null) c.disconnect();
            throw Failure.offline(e);
        } finally {
            if (f != null) try { f.close(); } catch (IOException ignored) {}
        }
        json(c);
    }

    /** Story 3: the Synced Books this Device holds a copy of (replaces the last report). */
    public void putDownloads(List<String> bookIds) throws Failure {
        try {
            send(authed("/api/v1/downloads", "PUT", 60000), Json.map("book_ids", bookIds));
        } catch (IOException e) {
            throw Failure.offline(e);
        }
    }

    public Object uploadComplete(String upload) throws Failure {
        try {
            return json(authed("/api/v1/uploads/" + upload + "/complete", "POST", 120000));
        } catch (IOException e) {
            throw Failure.offline(e);
        }
    }

    public interface Progress { void on(long done, long total); }

    /** Download a book into {@code part}, resuming from its current length (Range). */
    public void download(String bookId, File part, AtomicBoolean cancel, Progress progress) throws Failure {
        HttpURLConnection c = null;
        OutputStream out = null;
        try {
            long have = part.exists() ? part.length() : 0;
            c = authed("/api/v1/books/" + bookId + "/file", "GET", 60000);
            if (have > 0) c.setRequestProperty("Range", "bytes=" + have + "-");
            int code = c.getResponseCode();
            if (code == 401) throw new Failure(Failure.UNAUTHORIZED, 401, "unauthorized");
            if (code == 416) { have = 0; part.delete(); throw new Failure(Failure.SERVER, 416, "the download has to start over"); }
            if (code >= 400) throw new Failure(Failure.SERVER, code, "no file");
            boolean resumed = code == 206;
            long len = -1;
            String cl = c.getHeaderField("Content-Length");
            try { if (cl != null) len = Long.parseLong(cl); } catch (NumberFormatException ignored) {}
            long total = len < 0 ? 0 : resumed ? have + len : len;
            out = new FileOutputStream(part, resumed);
            long done = resumed ? have : 0;
            InputStream in = c.getInputStream();
            byte[] buf = new byte[64 * 1024];
            int n;
            long lastReport = 0;
            while ((n = in.read(buf)) > 0) {
                if (cancel.get()) throw new Failure(Failure.CANCELLED, 0, "cancelled");
                out.write(buf, 0, n);
                done += n;
                if (done - lastReport >= 256 * 1024) { progress.on(done, total); lastReport = done; }
            }
            out.close();
            out = null;
            progress.on(done, total);
            if (total > 0 && done != total) throw new Failure(Failure.OFFLINE, 0, "The download was cut short.");
        } catch (IOException e) {
            throw Failure.offline(e);
        } finally {
            if (out != null) try { out.close(); } catch (IOException ignored) {}
            if (c != null) c.disconnect();
        }
    }

    public byte[] cover(String bookId, long rev) throws Failure {
        HttpURLConnection c = null;
        try {
            c = authed("/api/v1/books/" + bookId + "/cover?rev=" + rev, "GET", 30000);
            int code = c.getResponseCode();
            if (code == 401) throw new Failure(Failure.UNAUTHORIZED, 401, "unauthorized");
            if (code >= 400) throw new Failure(Failure.SERVER, code, "no cover");
            return readAll(c.getInputStream(), 16 << 20);
        } catch (IOException e) {
            throw Failure.offline(e);
        } finally { if (c != null) c.disconnect(); }
    }

    /** Turns on every TLS version and cipher suite the platform has (API 16-19 ship TLS 1.1/1.2 disabled). */
    static final class Tls12 extends SSLSocketFactory {
        private final SSLSocketFactory d;

        Tls12(SSLSocketFactory d) { this.d = d; }

        private Socket on(Socket s) {
            if (s instanceof SSLSocket) {
                SSLSocket ss = (SSLSocket) s;
                List<String> p = new ArrayList<>();
                for (String x : ss.getSupportedProtocols()) if (x.startsWith("TLSv1")) p.add(x);
                ss.setEnabledProtocols(p.toArray(new String[0]));
                List<String> cs = new ArrayList<>();
                for (String x : ss.getSupportedCipherSuites()) if (!x.contains("_anon_") && !x.contains("NULL") && !x.contains("EXPORT")) cs.add(x);
                ss.setEnabledCipherSuites(cs.toArray(new String[0]));
            }
            return s;
        }

        @Override public String[] getDefaultCipherSuites() { return d.getDefaultCipherSuites(); }
        @Override public String[] getSupportedCipherSuites() { return d.getSupportedCipherSuites(); }
        @Override public Socket createSocket(Socket s, String h, int p, boolean a) throws IOException { return on(d.createSocket(s, h, p, a)); }
        @Override public Socket createSocket(String h, int p) throws IOException { return on(d.createSocket(h, p)); }
        @Override public Socket createSocket(String h, int p, InetAddress l, int lp) throws IOException { return on(d.createSocket(h, p, l, lp)); }
        @Override public Socket createSocket(InetAddress h, int p) throws IOException { return on(d.createSocket(h, p)); }
        @Override public Socket createSocket(InetAddress h, int p, InetAddress l, int lp) throws IOException { return on(d.createSocket(h, p, l, lp)); }
    }
}

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.security.SecureRandom;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;

public class TlsDebugDemo {
    public static void main(String[] args) throws Exception {
        URI uri = URI.create(args.length == 0 ? "https://example.com/" : args[0]);
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            throw new IllegalArgumentException("Une URL HTTPS est nécessaire.");
        }
        System.out.println("PID : " + ProcessHandle.current().pid());
        System.out.println("URL : " + uri);
        System.out.println("Entrée : nouvel appel HTTPS ; q : quitter.");
        try (BufferedReader console = new BufferedReader(new InputStreamReader(System.in))) {
            String line;
            while ((line = console.readLine()) != null && !line.equalsIgnoreCase("q")) {
                try {
                    call(uri);
                } catch (Exception e) {
                    e.printStackTrace(System.err);
                }
                System.out.println("Entrée : nouvel appel HTTPS ; q : quitter.");
            }
        }
    }

    private static void call(URI uri) throws Exception {
        SSLContext context = SSLContext.getInstance("TLS");
        // Utilise les gestionnaires de confiance par défaut du JDK.
        context.init(null, null, new SecureRandom());
        HttpsURLConnection conn = (HttpsURLConnection) uri.toURL().openConnection();
        conn.setSSLSocketFactory(context.getSocketFactory());
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(10000);
        conn.setInstanceFollowRedirects(false);
        conn.setRequestProperty("Connection", "close");
        try {
            int status = conn.getResponseCode();
            System.out.println("HTTP " + status);
            conn.getSSLSession().ifPresent(s -> System.out.println("TLS : " + s.getProtocol()
                    + " / " + s.getCipherSuite()));
            try (InputStream in = status >= 400 ? conn.getErrorStream() : conn.getInputStream()) {
                if (in != null) System.out.println("Octets reçus (max. 4096 lus) : " + in.readNBytes(4096).length);
            }
        } finally {
            conn.disconnect();
        }
    }
}

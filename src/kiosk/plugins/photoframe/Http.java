// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** The network calls the plugin makes. Tests replace it with canned responses. */
interface Http {
    final class Response {
        final int status;
        /** Final URL after redirects. */
        final String url;
        final byte[] body;

        Response(int status, String url, byte[] body) {
            this.status = status;
            this.url = url;
            this.body = body;
        }

        String text() { return new String(body, StandardCharsets.UTF_8); }
    }

    /** GET, or a form POST when form is not null. Reads at most maxBytes. */
    Response request(String url, String form, int maxBytes) throws IOException;

    /** Abandon the request in progress, from any thread. Socket reads ignore interruption. */
    default void abort() {}

    /** Whether an address is HTTPS on one of the few Google servers this plugin needs. Everything else is refused. */
    static boolean allowed(URL url) {
        String host = url.getHost().toLowerCase(Locale.ROOT);
        return "https".equals(url.getProtocol()) && (url.getPort() == -1 || url.getPort() == 443) && url.getUserInfo() == null
            && (host.equals("photos.app.goo.gl") || host.equals("photos.google.com") || host.equals("lh3.googleusercontent.com"));
    }

    /** HttpURLConnection client. Runs only on the plugin's worker thread. */
    final class Default implements Http {
        /** Google serves the album page only to browsers. */
        private static final String USER_AGENT =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36";
        private static final int MAX_REDIRECTS = 5;
        private volatile HttpURLConnection active;

        @Override
        public void abort() {
            HttpURLConnection connection = active;
            if (connection != null) connection.disconnect();
        }

        @Override
        public Response request(String address, String form, int maxBytes) throws IOException {
            URL url = new URL(address);
            for (int redirect = 0; ; redirect++) {
                if (!allowed(url)) {
                    throw new IOException(url.getHost().toLowerCase(Locale.ROOT).endsWith("google.com")
                        ? "Google asked to sign in. Check that the album is shared by link" : "Refused an address outside Google Photos");
                }
                HttpURLConnection connection = (HttpURLConnection) url.openConnection();
                active = connection;
                try {
                    connection.setConnectTimeout(15_000);
                    connection.setReadTimeout(30_000);
                    connection.setInstanceFollowRedirects(false);
                    connection.setRequestProperty("User-Agent", USER_AGENT);
                    connection.setRequestProperty("Accept-Language", "en-US,en;q=0.8");
                    connection.setRequestProperty("Accept", form == null ? "text/html,image/webp,image/*,*/*;q=0.8" : "*/*");
                    if (form != null) {
                        byte[] payload = form.getBytes(StandardCharsets.UTF_8);
                        connection.setRequestMethod("POST");
                        connection.setDoOutput(true);
                        connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8");
                        connection.setFixedLengthStreamingMode(payload.length);
                        try (OutputStream out = connection.getOutputStream()) { out.write(payload); }
                    }
                    int status = connection.getResponseCode();
                    String location = connection.getHeaderField("Location");
                    if (status >= 301 && status <= 308 && status != 304 && status != 305 && location != null) {
                        if (redirect >= MAX_REDIRECTS) throw new IOException("Too many redirects");
                        url = new URL(url, location);
                        // Like a browser, a redirected POST becomes a GET unless the server asks to repeat it.
                        if (status != 307 && status != 308) form = null;
                        continue;
                    }
                    InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
                    return new Response(status, url.toString(), stream == null ? new byte[0] : read(stream, maxBytes));
                } finally {
                    active = null;
                    connection.disconnect();
                }
            }
        }

        private static byte[] read(InputStream stream, int maxBytes) throws IOException {
            try (InputStream in = stream) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[16384];
                int n;
                while ((n = in.read(buffer)) > 0) {
                    if (Thread.currentThread().isInterrupted()) throw new IOException("Interrupted");
                    if (out.size() + n > maxBytes) throw new IOException("Response larger than " + maxBytes + " bytes");
                    out.write(buffer, 0, n);
                }
                return out.toByteArray();
            }
        }
    }
}

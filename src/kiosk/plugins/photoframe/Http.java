// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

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

    /** Downloads a video to a file. Anything but a complete answer fails. */
    default void save(String url, File file, long maxBytes) throws IOException { throw new IOException("No videos here"); }

    /** Abandon the request in progress, from any thread. Socket reads ignore interruption. */
    default void abort() {}

    /** Whether an address is HTTPS on one of the few Google servers this plugin needs. Everything else is refused. */
    static boolean allowed(URL url) {
        String host = url.getHost().toLowerCase(Locale.ROOT);
        return "https".equals(url.getProtocol()) && (url.getPort() == -1 || url.getPort() == 443) && url.getUserInfo() == null
            && (host.equals("photos.app.goo.gl") || host.equals("photos.google.com") || host.equals("lh3.googleusercontent.com"));
    }

    /** Whether an address is HTTPS on Google's video servers, which only a video download may be sent on to. */
    static boolean allowedVideo(URL url) {
        return "https".equals(url.getProtocol()) && (url.getPort() == -1 || url.getPort() == 443) && url.getUserInfo() == null
            && url.getHost().toLowerCase(Locale.ROOT).endsWith(".googlevideo.com");
    }

    /** HttpURLConnection client, for any number of threads. */
    final class Default implements Http {
        /** Google serves the album page only to browsers. */
        private static final String USER_AGENT =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36";
        private static final int MAX_REDIRECTS = 5;
        /** The requests in progress, which may be several. */
        private final Set<HttpURLConnection> active = ConcurrentHashMap.newKeySet();

        @Override
        public void abort() {
            for (HttpURLConnection connection : active) connection.disconnect();
        }

        /** What to do with an answer. */
        private interface Body { void take(int status, String url, long length, InputStream in) throws IOException; }

        @Override
        public Response request(String address, String form, int maxBytes) throws IOException {
            Response[] answer = new Response[1];
            exchange(address, form, false, (status, url, length, in) -> answer[0] = new Response(status, url, in == null ? new byte[0] : read(in, maxBytes)));
            return answer[0];
        }

        @Override
        public void save(String address, File file, long maxBytes) throws IOException {
            exchange(address, null, true, (status, url, length, in) -> {
                if (status != 200 || in == null) throw new IOException("Google Photos returned HTTP " + status + " for a video");
                // Known beforehand, so nothing is downloaded in vain. -1 when the server does not say.
                if (length > maxBytes) throw new IOException("Video larger than " + maxBytes + " bytes");
                try (InputStream from = in; OutputStream out = new FileOutputStream(file)) {
                    byte[] buffer = new byte[65536];
                    long size = 0;
                    for (int n; (n = from.read(buffer)) > 0; ) {
                        if (Thread.currentThread().isInterrupted()) throw new IOException("Interrupted");
                        if ((size += n) > maxBytes) throw new IOException("Video larger than " + maxBytes + " bytes");
                        out.write(buffer, 0, n);
                    }
                }
            });
        }

        private void exchange(String address, String form, boolean video, Body body) throws IOException {
            URL url = new URL(address);
            for (int redirect = 0; ; redirect++) {
                if (!allowed(url) && !(video && allowedVideo(url))) {
                    throw new IOException(url.getHost().toLowerCase(Locale.ROOT).endsWith("google.com")
                        ? "Google asked to sign in. Check that the album is shared by link" : "Refused an address outside Google Photos");
                }
                HttpURLConnection connection = (HttpURLConnection) url.openConnection();
                active.add(connection);
                try {
                    connection.setConnectTimeout(15_000);
                    // A photo or a place that takes this long is stuck, and asking again is faster than waiting.
                    connection.setReadTimeout(video || url.getHost().endsWith(".goo.gl") || address.endsWith(Album.LIST) || url.getPath().startsWith("/share/") ? 30_000 : 8_000);
                    connection.setInstanceFollowRedirects(false);
                    connection.setRequestProperty("User-Agent", USER_AGENT);
                    connection.setRequestProperty("Accept-Language", "en-US,en;q=0.8");
                    connection.setRequestProperty("Accept", form == null && !video ? "text/html,image/webp,image/*,*/*;q=0.8" : "*/*");
                    if (video) connection.setRequestProperty("Referer", "https://photos.google.com/");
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
                    body.take(status, url.toString(), length(connection), status >= 400 ? connection.getErrorStream() : connection.getInputStream());
                    return;
                } finally {
                    active.remove(connection);
                    connection.disconnect();
                }
            }
        }

        private static long length(HttpURLConnection connection) {
            try {
                return Long.parseLong(connection.getHeaderField("Content-Length"));
            } catch (NumberFormatException unknown) {
                return -1;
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

// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the photo list of a Google Photos album shared by link. Google has no API for this, so it follows the album's
 * public web page and the paging call that page makes. Either can change without notice.
 */
final class Album {
    /** One photo or video. Width and height are the original's, or 0 when unknown. */
    static final class Photo {
        /** The date taken when Google gives none. Photos from before 1970 have negative times. */
        static final long UNDATED = Long.MIN_VALUE;

        final String id;
        /** Google's image address, to which a size is added. */
        final String url;
        final int width;
        final int height;
        /** Epoch milliseconds, or {@link #UNDATED}. */
        final long taken;
        /** How far local time was from UTC where it was taken, in milliseconds. */
        final int offset;
        /** The album's share key, which looking up the photo's location needs. */
        final String key;
        /** A video, whose address gives a still picture of it. */
        final boolean video;

        Photo(String id, String url, int width, int height, long taken, int offset, String key) {
            this(id, url, width, height, taken, offset, key, false);
        }

        Photo(String id, String url, int width, int height, long taken, int offset, String key, boolean video) {
            this.id = id;
            this.url = url;
            this.width = width;
            this.height = height;
            this.taken = taken;
            this.offset = offset;
            this.key = key;
            this.video = video;
        }

        boolean dated() { return taken != UNDATED; }

        /** The local calendar day it was taken, counted from 1970. */
        long day() { return Math.floorDiv(taken + offset, 86_400_000L); }

        /** Clearly taller than wide. Near-square photos, unknown sizes and videos, which show alone, are neither tall nor wide. */
        boolean tall() { return !video && width > 0 && height > width * 1.05; }

        boolean wide() { return !video && height > 0 && width > height * 1.05; }
    }

    static final int MAX_PAGES = 100;
    private static final int MAX_PAGE_BYTES = 8 * 1024 * 1024;
    private static final String RPC_ID = "snAcKc";
    private static final String RPC_URL = "https://photos.google.com/_/PhotosUi/data/batchexecute?rpcids=";
    static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{16,128}");
    /** Album media is under /pw/ or the older bare path. Profile pictures live under /a/ and are left out. */
    static final Pattern URL = Pattern.compile("https://lh3\\.googleusercontent\\.com/(?!a/)[A-Za-z0-9_/-]+");
    /** A media item: ["id",["https://lh3.googleusercontent.com/...",width,height,...],takenMillis,"hash",offsetMillis. */
    private static final Pattern ITEM = Pattern.compile("\\[\"(" + ID + ")\",\\[\"(" + URL + ")\",(\\d+),(\\d+)");
    /** The date follows the array holding the address and size. It is negative before 1970. */
    private static final Pattern TAKEN = Pattern.compile(",(-?\\d{1,15})(?:,(?:\"[^\"]*\"|null),(-?\\d{1,8}))?[,\\]]");
    private static final Pattern CANONICAL = Pattern.compile("<link\\s+rel=\"canonical\"\\s+href=\"([^\"]+)\"");
    private static final Pattern SHARE_PATH = Pattern.compile("/share/([A-Za-z0-9_-]+)");
    static final Pattern KEY = Pattern.compile("[?&]key=([A-Za-z0-9_-]+)");
    /** Google marks a video with this key. Motion photos carry a different one and stay, as still photos. */
    private static final Pattern VIDEO_KEY = Pattern.compile("[{,]\\s*\"?76647426\"?\\s*:");
    private static final int MAX_OFFSET = 15 * 60 * 60 * 1000;

    private final Http http;

    Album(Http http) { this.http = http; }

    /** Split the setting into album links. Accepts spaces, commas or new lines between them. */
    static List<String> links(String setting) {
        List<String> links = new ArrayList<>();
        if (setting == null) return links;
        for (String part : setting.trim().split("[\\s,]+")) {
            if (!part.isEmpty() && !links.contains(part)) links.add(part);
        }
        return links;
    }

    /** Only Google Photos share links are fetched. */
    static void validate(String link) {
        URI uri;
        try {
            uri = new URI(link);
        } catch (URISyntaxException bad) {
            throw new IllegalArgumentException("That is not a link");
        }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || !(host.equals("photos.app.goo.gl") || host.equals("photos.google.com"))) {
            throw new IllegalArgumentException("Use a Google Photos share link, which starts with https://photos.app.goo.gl/");
        }
        if (host.equals("photos.google.com") && (uri.getPath() == null || !uri.getPath().startsWith("/share/"))) {
            throw new IllegalArgumentException("That album is private. In Google Photos, choose Share > Create link and paste that link");
        }
    }

    /** Every photo and video in the album, in album order. */
    List<Photo> load(String link) throws IOException {
        validate(link);
        Http.Response page = http.request(link, null, MAX_PAGE_BYTES);
        if (page.status == 404) throw new IOException("Album not found. Check the link and that sharing is still on");
        if (page.status != 200) throw new IOException("Google Photos returned HTTP " + page.status);
        String html = page.text();
        String canonical = first(CANONICAL, html);
        String shareUrl = canonical != null ? canonical.replace("&amp;", "&") : page.url;
        String albumId = first(SHARE_PATH, shareUrl);
        String key = first(KEY, shareUrl);
        if (key == null) key = first(KEY, page.url);

        Map<String, Photo> photos = new LinkedHashMap<>();
        if (albumId == null || key == null) {
            collect(html, "", photos);
        } else {
            String token = null;
            for (int number = 0; number < MAX_PAGES; number++) {
                if (Thread.currentThread().isInterrupted()) throw new IOException("Interrupted");
                String payload = call(http, RPC_ID, "[" + Json.quote(albumId) + "," + (token == null ? "null" : Json.quote(token))
                    + ",null," + Json.quote(key) + "]", MAX_PAGE_BYTES);
                // A page that fails fails the whole load, so half an album never replaces a good list.
                int added = collect(payload, key, photos);
                Object parsed = Json.parse(payload);
                Object next = parsed instanceof List && ((List<?>) parsed).size() > 2 ? ((List<?>) parsed).get(2) : null;
                boolean more = next instanceof String && !((String) next).isEmpty() && !next.equals(token);
                if (!more) break;
                token = (String) next;
            }
        }
        if (photos.isEmpty()) throw new IOException("No photos found. Check that the link opens the album in a private browser window");
        return new ArrayList<>(photos.values());
    }

    /** Makes one of the calls Google's own page makes and returns its result text. */
    static String call(Http http, String id, String args, int maxBytes) throws IOException {
        String request = "[[[" + Json.quote(id) + "," + Json.quote(args) + ",null,\"generic\"]]]";
        Http.Response response = http.request(RPC_URL + id, "f.req=" + URLEncoder.encode(request, "UTF-8"), maxBytes);
        if (response.status != 200) throw new IOException("Google Photos returned HTTP " + response.status);
        String body = response.text();
        int start = body.indexOf('[');
        if (start < 0) throw new IOException("Unexpected answer from Google Photos");
        Object parsed;
        try {
            parsed = Json.parse(body.substring(start).trim());
        } catch (IllegalArgumentException bad) {
            throw new IOException("Unexpected answer from Google Photos", bad);
        }
        if (parsed instanceof List) {
            for (Object entry : (List<?>) parsed) {
                if (!(entry instanceof List)) continue;
                List<?> result = (List<?>) entry;
                if (result.size() > 2 && "wrb.fr".equals(result.get(0)) && id.equals(result.get(1)) && result.get(2) instanceof String) {
                    return (String) result.get(2);
                }
            }
        }
        throw new IOException("Google Photos gave no answer for the album");
    }

    /** Adds the photos and videos found in text. Returns how many were new. */
    static int collect(String text, String key, Map<String, Photo> photos) {
        int added = 0;
        Matcher matcher = ITEM.matcher(text);
        while (matcher.find()) {
            String id = matcher.group(1);
            if (photos.containsKey(id)) continue;
            // Android copies the whole text for every matcher, so these get only this item to look at.
            String item = text.substring(matcher.start(), itemEnd(text, matcher.start()));
            boolean moving = VIDEO_KEY.matcher(item).find();
            long taken = Photo.UNDATED;
            int offset = 0;
            // The array with the address can nest others to any depth, so it is skipped by matching its brackets.
            Matcher date = TAKEN.matcher(item.substring(itemEnd(item, item.indexOf('[', 1))));
            if (date.lookingAt()) {
                taken = Long.parseLong(date.group(1));
                offset = date.group(2) == null ? Integer.MAX_VALUE : Integer.parseInt(date.group(2));
                if (Math.abs((long) offset) > MAX_OFFSET) offset = TimeZone.getDefault().getOffset(taken);
            }
            photos.put(id, new Photo(id, matcher.group(2), size(matcher.group(3)), size(matcher.group(4)), taken, offset, key, moving));
            added++;
        }
        return added;
    }

    /** The index just past the bracket closing the array that opens at start, skipping strings. */
    static int itemEnd(String text, int start) {
        int depth = 0;
        boolean inString = false;
        for (int i = start; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inString) {
                if (c == '\\') i++;
                else if (c == '"') inString = false;
            } else if (c == '"') {
                inString = true;
            } else if (c == '[' || c == '{') {
                depth++;
            } else if (c == ']' || c == '}') {
                if (--depth == 0) return i + 1;
            }
        }
        return text.length();
    }

    /** The image address with Google's sizing options: within width x height, WebP when the server allows it. */
    static String sized(Photo photo, int width, int height) {
        return photo.url + "=w" + Math.max(1, width) + "-h" + Math.max(1, height) + "-rw"
            // Without this a video's picture has a play button on it.
            + (photo.video ? "-no" : "");
    }

    private static int size(String digits) {
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException tooLarge) {
            return 0;
        }
    }

    private static String first(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        return matcher.find() ? matcher.group(1) : null;
    }
}

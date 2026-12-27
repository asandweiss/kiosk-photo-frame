// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import me.jxl.kiosk.plugins.OverlayFactory;
import me.jxl.kiosk.plugins.PluginHost;

/** The album reader, the choice of photos, saving, the overlay's words and the plugin's whole life, without a device. */
public final class FrameTest {
    static final TimeZone UTC = TimeZone.getTimeZone("UTC");
    static final long DAY = 86_400_000L;
    static final String LINK = "https://photos.app.goo.gl/abc123", KEY = "Sharekey_0123-abc";
    static final String SHARE = "https://photos.google.com/share/AF1QipAlbumIdentifier0123456789?key=" + KEY;
    static final String LH3 = "https://lh3.googleusercontent.com/pw/";

    static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }

    static void await(BooleanSupplier ok, String message) throws InterruptedException {
        long end = System.nanoTime() + 5_000_000_000L;
        while (!ok.getAsBoolean() && System.nanoTime() < end) Thread.sleep(5);
        check(ok.getAsBoolean(), message);
    }

    static long date(int year, int month, int day, int hour) {
        Calendar c = new GregorianCalendar(UTC);
        c.clear();
        c.set(year, month - 1, day, hour, 0, 0);
        return c.getTimeInMillis();
    }

    static String id(String name) { return ("AF1Qip" + name + "00000000000000000000").substring(0, 26); }

    static Album.Photo photo(String name, int w, int h, long taken) { return new Album.Photo(id(name), LH3 + id(name), w, h, taken, 0, KEY); }

    static File temp() throws IOException {
        File dir = File.createTempFile("frame", "");
        dir.delete();
        dir.mkdirs();
        return dir;
    }

    static void delete(File file) {
        File[] inside = file.listFiles();
        if (inside != null) for (File f : inside) delete(f);
        file.delete();
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.US);
        TimeZone.setDefault(UTC);
        addresses();
        reading();
        words();
        readings();
        apart();
        rounds();
        aroundToday();
        pairs();
        swipingBack();
        newPhotos();
        fingers();
        touches();
        blur();
        manyAtOnce();
        holidays();
        notes();
        looks();
        lines();
        saving();
        FrameLifeTest.run();
        System.out.println("FrameTest passed");
    }

    static void addresses() throws Exception {
        for (String ok : new String[] {LINK, SHARE, LH3 + "x=w10-h10-rw"}) check(Http.allowed(new java.net.URL(ok)), "Allowed: " + ok);
        for (String bad : new String[] {"http://photos.google.com/share/x", "https://accounts.google.com/", "https://photos.google.com.evil.example/",
            "https://evil.example/", "https://photos.google.com:8443/", "https://me@photos.google.com/", "http://10.0.0.1/"}) {
            check(!Http.allowed(new java.net.URL(bad)), "Refused: " + bad);
        }
        java.net.URL video = new java.net.URL("https://rr5---sn-x.googlevideo.com/videoplayback");
        check(Http.allowedVideo(video) && !Http.allowed(video), "The video server, for videos only");
        for (String bad : new String[] {"http://rr5.googlevideo.com/", "https://googlevideo.com.evil.example/", "https://evilgooglevideo.com/"}) check(!Http.allowedVideo(new java.net.URL(bad)), "Refused: " + bad);
        for (String bad : new String[] {"http://photos.app.goo.gl/a", "https://photos.google.com/album/x", "https://example.com/share/x", "file:///etc/hosts", "https://photos.google.com"}) {
            try { Album.validate(bad); throw new AssertionError("Accepted " + bad); } catch (IllegalArgumentException expected) { }
        }
        check(Album.links(" a,b\n a ").equals(Arrays.asList("a", "b")), "Links split");
    }

    static String item(String name, int w, int h, long taken, String extra) {
        String id = id(name);
        return "[\"" + id + "\",[\"" + LH3 + id + "\"," + w + "," + h + ",null,\"x]\",[[1,[2]]]]," + taken + ",\"hash\",-21600000,1000,[\"a\"],[[2]],2" + extra + "]";
    }

    static byte[] page(String token, String... items) {
        String inner = "[null,[" + String.join(",", items) + "]," + (token == null ? "\"\"" : Json.quote(token)) + "]";
        return (")]}'\n\n[[\"wrb.fr\",\"snAcKc\"," + Json.quote(inner) + ",null,null,null,\"generic\"]]").getBytes(StandardCharsets.UTF_8);
    }

    static void reading() throws Exception {
        List<String> forms = new ArrayList<>();
        Http http = (url, form, max) -> {
            if (url.equals(LINK)) return new Http.Response(200, SHARE, "<html></html>".getBytes(StandardCharsets.UTF_8));
            forms.add(java.net.URLDecoder.decode(form, "UTF-8"));
            return new Http.Response(200, url, forms.size() == 1
                ? page("next-1", item("Old", 800, 600, date(1935, 2, 18, 12), ""), item("Video", 800, 600, 5, ",{\"76647426\":[1]}"))
                : page(null, item("New", 3000, 4000, date(2026, 12, 25, 3), ",{\"146008172\":[1]}"), item("Old", 800, 600, 1, "")));
        };
        List<Album.Photo> album = new Album(http).load(LINK);
        check(album.size() == 3 && album.get(1).video && !album.get(0).video, "Two photos and a video, no repeat: " + album.size());
        check(Album.sized(album.get(1), 9, 9).endsWith("-no") && !Album.sized(album.get(0), 9, 9).endsWith("-no"), "No play button");
        album.remove(1);
        check(album.get(0).taken == date(1935, 2, 18, 12), "A date before 1970 is read");
        check(album.get(1).day() == Math.floorDiv(date(2026, 12, 24, 21), DAY), "The day is the one where it was taken");
        check(album.get(1).tall() && album.get(0).wide(), "Shapes");
        check(forms.size() == 2 && forms.get(1).contains("next-1") && forms.get(0).contains(KEY), "Every page is asked for");
        Http failing = (url, form, max) -> url.equals(LINK) ? new Http.Response(200, SHARE, new byte[0])
            : form.contains("next") ? new Http.Response(500, url, new byte[0]) : new Http.Response(200, url, page("next", item("Old", 8, 6, 1, "")));
        try { new Album(failing).load(LINK); throw new AssertionError("Half an album accepted"); } catch (IOException expected) { }
        StringBuilder deep = new StringBuilder();
        for (int i = 0; i < 100_000; i++) deep.append('[');
        try { Json.parse(deep.toString()); throw new AssertionError("Too deep"); } catch (IllegalArgumentException expected) { }
        check("Paris, France".equals(Places.read("[[1,\"Our hike\",3,4,5,6,7,8,9,10,11,12,13,[null,null,[[null,[[\"Paris, France\",null,1]]]]]]]").place), "Place read");
        check(Places.read("[[1]]").place.isEmpty() && Places.read("[[1,\"Our hike\"]]").description.equals("Our hike") && Places.city("Houston, TX").equals("Houston"), "No place, and the city alone");
    }

    static void words() {
        long now = date(2026, 12, 26, 16) + 40 * 60_000L;
        TimeZone houston = TimeZone.getTimeZone("America/Chicago");
        check(Overlay.time(now, 12, houston).equals("10:40") && Overlay.date(now, houston).equals("Sat, Dec 26"), "Clock in Houston");
        check(Overlay.time(date(2026, 1, 1, 21), 12, UTC).equals("9:00") && Overlay.time(date(2026, 1, 1, 21), 24, UTC).equals("21:00"), "Both formats");
        check(Overlay.untilNextMinute(date(2026, 1, 1, 1) + 45_000, UTC) == 15_000, "Next minute");
        Album.Photo old = photo("Old", 8, 6, date(1935, 2, 18, 12));
        check(Overlay.caption(old, true, "Houston").equals("Feb 18, 1935, Houston"), "Caption: " + Overlay.caption(old, true, "Houston"));
        check(Overlay.caption(old, false, "Houston").equals("Houston") && Overlay.caption(old, true, "").equals("Feb 18, 1935"), "Either part alone");
        check(Overlay.caption(photo("None", 8, 6, Album.Photo.UNDATED), true, "").isEmpty(), "No date, no caption");
        check(Lines.wrap("one two three", 7, String::length).equals(Arrays.asList("one two", "three")), "Messages wrap");
    }

    static Map<String, Object> snapshot(String state, Object... attributes) {
        Map<String, Object> out = new HashMap<>(), a = new HashMap<>();
        for (int i = 0; i < attributes.length; i += 2) a.put((String) attributes[i], attributes[i + 1]);
        out.put("status", "available");
        out.put("state", state);
        out.put("attributes", a);
        return out;
    }

    static void readings() {
        Readings r = Readings.from(snapshot("sunny", "temperature", 63.6), snapshot("alert|Garage open"));
        check(r.condition.equals("sunny") && r.temperature == 64 && r.status.equals("Garage open") && r.level.equals(Readings.ALERT), "Readings");
        r = Readings.from(snapshot("unavailable", "temperature", 63.6), snapshot("unknown"));
        check(r.condition.isEmpty() && r.temperature == null && r.status.isEmpty(), "Nothing shows without a reading");
        r = Readings.from(null, snapshot("Alarm on", "level", "Good"));
        check(r.status.equals("Alarm on") && r.level.equals(Readings.GOOD), "Level from an attribute");
        for (String quiet : new String[] {"", "none", "OK", "alert|", "unknown"}) check(Readings.from(null, snapshot(quiet)).status.isEmpty(), "Quiet: " + quiet);
        check(Readings.from(null, snapshot("odd|Hello")).level.equals(Readings.NOTE), "Unknown level");
        check(Readings.from(null, snapshot("A very long message that would never fit here")).status.length() <= 28, "Long text is cut");
        check(Readings.problem("Weather", "weather.x", null).contains("waiting") && Readings.problem("Weather", "", null).isEmpty(), "Notes");
        check(Overlay.badgeColor(Readings.ALERT) != Overlay.badgeColor(Readings.WARN), "Badge colors");
    }

    static long dayOf(int y, int m, int d) { return Math.floorDiv(date(y, m, d, 0), DAY); }

    static void apart() {
        check(Deck.apart(dayOf(1987, 12, 30), dayOf(2026, 1, 2)) == 3, "Across New Year");
        check(Deck.apart(dayOf(1950, 12, 26), dayOf(2026, 12, 26)) == 0, "Same day, other year");
        check(Deck.apart(dayOf(2024, 2, 28), dayOf(2025, 3, 1)) <= 2 && Deck.apart(dayOf(2025, 6, 1), dayOf(2026, 12, 1)) == 183, "Others");
    }

    static void rounds() {
        Deck deck = new Deck(new Random(1));
        List<Album.Photo> all = new ArrayList<>();
        for (int i = 0; i < 50; i++) all.add(photo("P" + i + "x", 4000, 3000, date(2020, 6, 1, 0)));
        deck.album(all);
        String last = "";
        for (int round = 0; round < 5; round++) {
            Set<String> seen = new HashSet<>();
            for (int i = 0; i < 50; i++) {
                Deck.Slide slide = deck.draw(date(2026, 12, 26, 0), UTC, 0.33, 7, true, p -> true);
                check(slide.second == null && seen.add(slide.first.id), "Each photo once a round");
                check(!slide.first.id.equals(last), "Never twice in a row");
                last = slide.first.id;
                deck.add(slide);
                deck.move(1);
            }
        }
        check(deck.draw(0, UTC, 0.33, 7, true, p -> false) == null, "Nothing usable");
        String only = all.get(7).id;
        check(deck.draw(0, UTC, 0, 7, true, p -> p.id.equals(only)).first.id.equals(only), "Only usable photos");
    }

    static void aroundToday() {
        Deck deck = new Deck(new Random(2));
        List<Album.Photo> all = new ArrayList<>();
        for (int i = 0; i < 1000; i++) all.add(photo("P" + i + "x", 4000, 3000, i < 40 ? date(1980 + i, 12, 24, 0) : date(2020, 6, 1, 0)));
        deck.album(all);
        long now = date(2026, 12, 26, 0);
        check(deck.around(now, UTC, 7) == 40, "Counted");
        int near = 0;
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 90; i++) {
            Deck.Slide s = deck.draw(now, UTC, 1 / 3.0, 7, null, p -> true);
            if (s.first.day() % 1 == 0 && Deck.apart(s.first.day(), dayOf(2026, 12, 26)) <= 7) near++;
            check(seen.add(s.first.id), "No repeats while there are others");
        }
        check(near > 18 && near < 42, "About a third from around today: " + near);
        for (int i = 0; i < 400; i++) deck.draw(now, UTC, 1 / 3.0, 7, null, p -> true);
        near = 0;
        for (int i = 0; i < 60; i++) if (Deck.apart(deck.draw(now, UTC, 1, 7, null, p -> true).first.day(), dayOf(2026, 12, 26)) <= 7) near++;
        check(near == 0, "Each at most once a day: " + near);
        check(Deck.apart(deck.draw(now + DAY, UTC, 1, 7, null, p -> true).first.day(), dayOf(2026, 12, 27)) <= 7, "Back the next day");
    }

    static void pairs() {
        long t = date(2026, 12, 24, 12);
        Album.Photo first = photo("First", 3000, 4000, t), burst = photo("Burst", 3000, 4000, t + 5000), evening = photo("Evening", 3000, 4000, t + 8 * 3_600_000L);
        Album.Photo next = photo("NextDay", 3000, 4000, t + 13 * 3_600_000L), wide = photo("Wide", 4000, 3000, t + 60_000), far = photo("Far", 3000, 4000, t - 900 * DAY);
        check(partner(first, burst, evening, next, wide, far) == evening, "Same day, but not the same moment");
        check(partner(first, burst, next, wide, far) == burst, "The same moment before another day");
        check(partner(first, next, wide, far) == next, "Then the closest in time");
        check(partner(first, wide, far) == far, "However far");
        check(partner(first, wide) == null, "Never a wide one beside a tall one");
        Deck.Slide slide = new Deck.Slide(evening, first);
        check(slide.first == first && slide.second == evening, "Earlier photo on the left");
        check(partner(photo("NoDate", 3000, 4000, Album.Photo.UNDATED), far) == far, "Without a date, the next one");
    }

    static Album.Photo partner(Album.Photo first, Album.Photo... others) {
        for (int seed = 0; ; seed++) {
            Deck deck = new Deck(new Random(seed));
            List<Album.Photo> all = new ArrayList<>(Arrays.asList(others));
            all.add(first);
            deck.album(all);
            // Until the shuffle happens to start with the photo asked about.
            boolean[] started = {false};
            Deck.Slide s = deck.draw(date(2026, 6, 1, 0), UTC, 0, 0, true, p -> {
                if (p == first) started[0] = true;
                return started[0];
            });
            if (s.first == first || s.second == first) return s.first == first ? s.second : s.first;
        }
    }

    static void swipingBack() {
        Deck deck = new Deck(new Random(3));
        List<Album.Photo> all = new ArrayList<>();
        for (int i = 0; i < 200; i++) all.add(photo("P" + i + "x", 3000, 4000, date(2020, 1, 1, 0) + i * DAY / 3));
        deck.album(all);
        List<Deck.Slide> seen = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            Deck.Slide s = deck.draw(0, UTC, 0, 0, true, p -> true);
            deck.add(s);
            deck.move(1);
            seen.add(s);
        }
        for (int i = 58; i >= 9; i--) { deck.move(-1); check(deck.peek(0) == seen.get(i), "The same pair again, " + i); }
        check(deck.peek(-1) == null, "Fifty remembered");
        for (int i = 10; i < 60; i++) { deck.move(1); check(deck.peek(0) == seen.get(i), "And forward"); }
        check(deck.peek(1) == null, "Up to the newest");
        Deck.Slide last = deck.peek(0), before = deck.peek(-1);
        deck.drop(before);
        check(deck.peek(0) == last && deck.peek(-1) != before, "One taken out of the middle");
    }

    static long epochDay(int y, int m, int d) {
        Calendar c = new GregorianCalendar(TimeZone.getTimeZone("UTC"));
        c.clear();
        c.set(y, m - 1, d);
        return Math.floorDiv(c.getTimeInMillis(), 86_400_000L);
    }

    static Album.Photo at(String id, long day, int hour, int width, int height) {
        return new Album.Photo(id, "u", width, height, day * 86_400_000L + hour * 3_600_000L, 0, "");
    }

    static void blur() {
        int w = 90, h = 128;
        int[] p = new int[w * h];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) p[y * w + x] = x < w / 2 ? 0xFF000000 : 0xFFFFFFFF;
        Blur.soften(p, w, h, 5);
        int step = 0;
        for (int y = 0; y < h; y++) for (int x = 1; x < w; x++) step = Math.max(step, Math.abs((p[y * w + x] & 255) - (p[y * w + x - 1] & 255)));
        check(step > 5 && step < 24 && p[0] == 0xFF000000 && p[w - 1] == 0xFFFFFFFF && p[64 * w + 45] == p[3 * w + 45], "A hard edge turns soft: " + step);
    }

    static void touches() {
        for (int[] size : new int[][] {{1920, 1200}, {384, 800}, {800, 384}}) {
            int w = size[0], h = size[1];
            float u = Math.min(w, h) / 100f, x = w - 13.9f * u, y = 13.9f * u;
            check(Controls.soundAt(w, h, false, -1, x, y) == Controls.SPEAKER && Controls.soundAt(w, h, true, 20, x, y) == Controls.SPEAKER, "Speaker");
            check(Controls.soundAt(w, h, true, 20, x - 11 * u, y) == Controls.LOUDER && Controls.soundAt(w, h, true, 20, x - 33 * u, y) == Controls.QUIETER
                && Controls.soundAt(w, h, true, 20, x - 22 * u, y) == Controls.INSIDE_LEVEL, "Volume");
            check(Controls.soundAt(w, h, false, -1, x - 33 * u, y) == Controls.NOTHING && Controls.soundAt(w, h, true, 20, w / 2f, h / 2f) == Controls.NOTHING, "Elsewhere");
            check(Controls.doorAt(w, h, 2, 2) == Controls.OUTSIDE && Controls.doorAt(w, h, w / 2f, h / 2f) == Controls.INSIDE
                && Controls.doorAt(w, h, w / 2f, h / 2f + 33 * u) == Controls.CLOSE, "Window");
        }
        Controls.Door open = new Controls.Door("open", 0, false), asked = new Controls.Door("open", 1000, false), shut = new Controls.Door("closed", 0, false);
        check(open.closable(5) && open.title(5).equals("Open") && open.up(5) == 1, "Open");
        check(!asked.closable(2000) && asked.moving(2000) && asked.up(60_000 - 47_000) > 0, "Closing");
        check(asked.title(50_000).equals("Still open") && asked.closable(50_000), "It did not close");
        check(!shut.open() && shut.up(0) == 0 && !Controls.Door.NONE.open(), "Closed");
        check(new Controls.Door("open", 1000, true).title(1500).equals("Could not close"), "Refused");
        Dusk dusk = new Dusk(false);
        check(!dusk.dark(3, 0) && dusk.due(0) == 0, "No reading, no dark");
        dusk.reading(0.7f);
        check(dusk.dark(3, 100), "A dark room counts at once");
        dusk.reading(5);
        check(dusk.dark(3, 200) && dusk.dark(3, 60_000), "Its own glow does not end the dark");
        dusk.reading(30);
        check(dusk.dark(3, 70_000) && dusk.due(70_000) == Dusk.UP_MS && !dusk.dark(3, 71_500), "A lamp does");
        dusk.reading(1);
        check(!dusk.dark(3, 80_000) && !dusk.dark(3, 89_000) && dusk.due(89_000) == 1000, "Not for a shadow");
        dusk.reading(30);
        check(!dusk.dark(3, 89_500) && dusk.due(89_500) == 0, "The shadow passed");
        dusk.reading(1);
        check(!dusk.dark(3, 90_000) && dusk.dark(3, 100_000), "Dark for ten seconds");
        check(Overlay.important(new Readings("", null, "x", Readings.WARN)) && !Overlay.important(new Readings("", null, "Alarm on", Readings.GOOD)), "Only red and amber");
        Controls.Door loose = new Controls.Door("unlocked", 0, false, true), sent = new Controls.Door("unlocked", 1000, false, true);
        check(loose.open() && loose.closable(5) && loose.title(5).equals("Unlocked") && loose.button(5).equals("Lock") && !loose.wrong(5), "Unlocked");
        check(sent.moving(2000) && !sent.closable(2000) && sent.title(2000).equals("Locking\u2026"), "Locking");
        check(sent.title(50_000).equals("Still unlocked") && sent.closable(50_000) && sent.button(50_000).equals("Try again") && sent.wrong(50_000), "It did not lock");
        check(new Controls.Door("jammed", 1000, false, true).title(2000).equals("Jammed"), "Jammed");
        check(new Controls.Door("locked", 0, false, true).shut() && !new Controls.Door("locked", 0, false, true).open() && !Controls.Door.NO_LOCK.open(), "Locked");
    }

    static void manyAtOnce() {
        Deck deck = new Deck(new Random(4));
        List<Album.Photo> all = new ArrayList<>();
        for (int i = 0; i < 2000; i++) all.add(photo("P" + i + "x", 4000, 3000, date(2020, 6, 1, 0)));
        deck.album(all);
        for (int i = 0; i < 400; i++) all.add(new Album.Photo(id("V" + i + "x"), LH3, 4000, 3000, 5, 0, KEY, true));
        deck.album(all);
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 300; i++) check(!deck.draw(0, UTC, 0, 0, true, p -> true).first.video, "Photos and videos are picked apart");
        for (int i = 0; i < 400; i++) { Album.Photo v = deck.video(0, UTC, 0, 0, p -> true); check(v.video && seen.add(v.id), "Each video once a round"); }
        check(deck.video(0, UTC, 0, 0, p -> true).video, "And then again");
        Set<String> photos = new HashSet<>();
        for (int i = 0; i < 1700; i++) check(photos.add(deck.draw(0, UTC, 0, 0, null, p -> true).first.id), "The photos' own round goes on");
    }

    static void holidays() {
        Object[][] known = {{2026, 12, 25, "Christmas Day"}, {2026, 11, 26, "Thanksgiving"}, {2024, 11, 28, "Thanksgiving"}, {2026, 5, 10, "Mother's Day"},
            {2026, 6, 21, "Father's Day"}, {2025, 4, 20, "Easter"}, {2024, 3, 31, "Easter"}, {2026, 7, 4, "Fourth of July"}, {2024, 10, 3, "Rosh Hashanah"},
            {2026, 9, 12, "Rosh Hashanah"}, {2026, 9, 11, "Rosh Hashanah"}, {2026, 9, 21, "Yom Kippur"}, {2024, 4, 22, "Passover"}, {2024, 4, 23, "Passover"},
            {2026, 4, 1, "Passover"}, {2024, 12, 26, "Hanukkah"}, {2024, 12, 25, "Christmas Day"}, {2023, 12, 7, "Hanukkah"}, {2023, 12, 15, "Hanukkah"},
            {2023, 12, 16, ""}, {2026, 12, 4, "Hanukkah"}, {2026, 12, 12, "Hanukkah"}, {2026, 12, 13, ""}, {1994, 11, 27, "Hanukkah"}, {2013, 11, 29, "Hanukkah"},
            {1994, 1, 1, ""}, {2025, 1, 1, "New Year's Day"}, {1998, 10, 31, "Halloween"}, {2026, 3, 9, ""}, {1965, 11, 25, "Thanksgiving"}};
        for (Object[] k : known) {
            String is = Holidays.on(epochDay((Integer) k[0], (Integer) k[1], (Integer) k[2]));
            check(is.equals(k[3]), k[0] + "-" + k[1] + "-" + k[2] + " is " + is + ", not " + k[3]);
        }
    }

    static void notes() {
        Map<String, Object> main = new HashMap<>();
        main.put("salt", 7);
        main.put("people", Arrays.asList("Ann", "Bob", "Cat", "Dan", "Eve"));
        main.put("groups", Arrays.asList(Arrays.asList(0, 1), Arrays.asList(0, 1, 2, 3, 4), Arrays.asList(3)));
        main.put("events", Arrays.asList("Ann and Bob's Wedding", "Trip to Mars"));
        main.put("days", Arrays.asList(Arrays.asList(epochDay(2026, 12, 20), epochDay(2026, 12, 30), -600, "Trip to the Beach")));
        Notes empty = new Notes(main, Collections.<String>emptyList());
        String digits = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
        StringBuilder data = new StringBuilder();
        int[][] rows = {{1, 1}, {2, 2050}, {3, 0}};
        for (int i = 0; i < rows.length; i++) {
            int key = empty.key("photo" + i), rest = rows[i][0] << 12 | rows[i][1];
            for (int v : new int[] {key, rest}) for (int shift = 18; shift >= 0; shift -= 6) data.append(digits.charAt(v >> shift & 63));
        }
        Notes notes = new Notes(main, Collections.singletonList(data.toString()));
        long d = epochDay(2026, 12, 23);
        check(new Notes(Collections.singletonMap("salt", 4.0), Collections.<String>emptyList()).key("AF1QipTestPhoto_-9") == 1207528, "The same key as the list's maker");
        check(notes.size() == 3 && notes.names(at("photo0", d, 9, 4, 3)).equals("Ann and Bob") && notes.event(at("photo0", d, 9, 4, 3)).equals("Ann and Bob's Wedding"), "First photo");
        check(notes.names(at("photo1", d, 9, 4, 3)).equals("Ann, Bob, Cat and 2 others") && notes.event(at("photo1", d, 9, 4, 3)).equals("Trip to Mars"), "Many people");
        check(!notes.dated(at("photo1", d, 9, 4, 3)) && notes.dated(at("photo0", d, 9, 4, 3)), "A wrong date stays hidden");
        check(notes.names(at("photo2", d, 9, 4, 3)).equals("Dan") && notes.event(at("photo2", d, 9, 4, 3)).isEmpty(), "One person, no event");
        Album.Photo beach = new Album.Photo("new", "u", 4, 3, d * 86_400_000L + 72_000_000L, -36_000_000, ""), home = new Album.Photo("new", "u", 4, 3, d * 86_400_000L + 72_000_000L, -21_600_000, "");
        check(notes.event(beach).equals("Trip to the Beach") && notes.event(home).isEmpty() && notes.names(beach).isEmpty(), "A new photo by date and time zone");
        check(new Notes(Collections.singletonMap("people", "x"), Arrays.asList("abc", "!!!!!!!!")).size() == 0, "Nonsense is left out");
        check(Notes.join(Arrays.asList("A", "B", "C", "D")).equals("A, B, C and D"), "Four in full");
    }

    static byte[] look(int seed, int shift, int noise) {
        Random random = new Random(seed), extra = new Random(seed + 1);
        int[] waves = new int[6];
        for (int i = 0; i < 6; i++) waves[i] = 1 + random.nextInt(5);
        byte[] look = new byte[256];
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
            double v = 128 + 50 * Math.sin((x + shift) * waves[0] / 5.0 + waves[1]) + 50 * Math.cos(y * waves[2] / 5.0 + waves[3]) + extra.nextInt(noise + 1);
            look[y * 16 + x] = (byte) Math.max(0, Math.min(255, v));
        }
        return look;
    }

    static void looks() {
        long d = epochDay(2024, 3, 9);
        Album.Photo a = at("a", d, 9, 3, 4), later = new Album.Photo("b", "u", 3, 4, a.taken + 5_000, 0, ""), scan = new Album.Photo("c", "u", 3, 4, a.taken, 0, ""),
            year = at("d", d + 400, 9, 3, 4);
        byte[] one = look(1, 0, 0), moved = look(1, 1, 4), other = look(9, 0, 0);
        check(Looks.alike(one, one, 0) > 0.999 && Looks.alike(one, moved, 2) > 0.95 && Looks.alike(one, other, 2) < 0.6, "Alike: " + Looks.alike(one, moved, 2) + ", " + Looks.alike(one, other, 2));
        check(Looks.dull(a, one, later, other), "Seconds apart");
        check(!Looks.dull(a, one, scan, other) && Looks.dull(a, one, scan, moved), "Scans go by how they look");
        check(Looks.copy(a, one, later, moved) && Looks.copy(a, one, year, one) && !Looks.copy(a, one, year, other), "Copies");
        Looks looks = new Looks();
        looks.add(a, one);
        check(!looks.repeats(a, one) && looks.repeats(later, moved) && !looks.repeats(later, other) && !looks.repeats(later, null), "Remembered");
    }

    static void lines() {
        String e = Overlay.EVENT_LINE;
        List<String> none = Arrays.asList("", ""), same = Arrays.asList("W", "W");
        check(Overlay.lines(same, Arrays.asList("x", "x")).equals(Arrays.asList(e + "W", "x")), "Said once");
        check(Overlay.lines(same, Arrays.asList("x", "y")).equals(Arrays.asList(e + "W", "x", "y")), "One event, two photos");
        check(Overlay.lines(none, Arrays.asList("x", "x")).equals(Arrays.asList("x")), "No event");
        check(Overlay.lines(Arrays.asList("W", ""), Arrays.asList("x", "y")).equals(Arrays.asList("y", e + "W", "x")), "The one without an event goes first");
        check(Overlay.lines(Arrays.asList("", "W"), Arrays.asList("x", "x")).equals(Arrays.asList("x", e + "W", "x")), "Second has the event");
        check(Overlay.lines(Arrays.asList("W"), Arrays.asList("")).equals(Arrays.asList(e + "W")), "Event alone");
        check(Overlay.caption("Ann", "Houston").equals("Ann \u00b7 Houston") && Overlay.caption("", "Houston").equals("Houston"), "Names first");
    }

    static void fingers() {
        check(Swipe.side(-5) == 1 && Swipe.side(5) == -1 && Swipe.side(0) == 0, "Left is next, right is back");
        check(Swipe.release(-500, 0, 1200, 900) == 1 && Swipe.release(500, 0, 1200, 900) == -1, "A long slow drag turns");
        check(Swipe.release(-300, 0, 1200, 900) == 0, "A short slow one goes back");
        check(Swipe.release(-60, -2000, 1200, 900) == 1 && Swipe.release(60, 2000, 1200, 900) == -1, "A flick turns");
        check(Swipe.release(-700, 2000, 1200, 900) == 0, "Thrown back stays");
        check(Swipe.follow(-321, true, 1200) == -321, "Exactly with the finger");
        check(Math.abs(Swipe.follow(-300, false, 1200)) < 100, "Stiff when nothing waits");
        check(Swipe.settle(1200, 0) <= 280 && Swipe.settle(5, 9000) >= 90, "Never slow, never a jump");
    }

    static void newPhotos() {
        Deck deck = new Deck(new Random(4));
        List<Album.Photo> all = new ArrayList<>();
        for (int i = 0; i < 1000; i++) all.add(photo("P" + i + "x", 4000, 3000, date(2020, 6, 1, 0)));
        deck.album(all);
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 300; i++) seen.add(deck.draw(0, UTC, 0, 0, null, p -> true).first.id);
        List<Album.Photo> later = new ArrayList<>(all.subList(1, 1000));
        Album.Photo added = photo("Fresh", 4000, 3000, date(2026, 12, 26, 0));
        later.add(added);
        deck.album(later);
        int found = -1;
        for (int i = 0; i < 400; i++) {
            String id = deck.draw(0, UTC, 0, 0, null, p -> true).first.id;
            check(seen.add(id), "A new album list does not start the round over");
            if (id.equals(added.id)) found = i;
        }
        check(found >= 0 && found <= 61, "A new photo comes up soon: " + found);
    }

    static void saving() throws Exception {
        File dir = temp();
        try {
            Store store = new Store(dir);
            store.limit(1000);
            for (int i = 0; i < 4; i++) { store.write(id("S" + i + "x"), 100, 50, new byte[300]); Thread.sleep(15); }
            check(store.count() == 3 && store.bytes() == 900 && !store.has(id("S0x")), "The oldest makes way");
            check(store.read(id("S1x"), 100, 50, false).length == 300 && store.read(id("S1x"), 200, 50, false) == null
                && store.read(id("S1x"), 200, 50, true) != null, "Sizes");
            Thread.sleep(15);
            store.place(id("S1x"), new Places("Houston, TX\n", ""), 5);
            store.saveAlbum(LINK, Arrays.asList(photo("S1x", 8, 6, date(1935, 1, 1, 0)), photo("S2x", 8, 6, Album.Photo.UNDATED)));
            new java.io.FileOutputStream(new File(dir, "photos/" + id("Cut") + ".9x9.photo.part")).close();
            store = new Store(dir);
            store.limit(1000);
            check(store.count() == 3 && new File(dir, "photos").list().length == 3, "Found again, without the cut download");
            check("Houston, TX".equals(store.place(id("S1x")).place) && store.place("other") == null, "Places too");
            List<Album.Photo> album = store.loadAlbum(LINK);
            check(album.size() == 2 && album.get(0).taken == date(1935, 1, 1, 0) && !album.get(1).dated() && album.get(0).key.equals(KEY), "Album list");
            check(store.loadAlbum("other").isEmpty(), "Not for another link");
            check(!new String(java.nio.file.Files.readAllBytes(new File(dir, "album.txt").toPath()), "UTF-8").contains(LINK), "The link itself is not written");
            store.write(id("S5x"), 100, 50, new byte[300]);
            check(store.has(id("S1x")) && !store.has(id("S2x")), "Order of use survives a restart");
            store.keepOnly(Collections.singleton(id("S1x")));
            check(store.count() == 1, "Photos that left the album go");
            store.limit(0);
            check(store.count() == 0 && store.bytes() == 0, "Off clears it");
            store.write("../../evil", 1, 1, new byte[1]);
            check(store.count() == 0, "Names are checked");
            new Store(null).write(id("S1x"), 1, 1, new byte[1]);
        } finally {
            delete(dir);
        }
    }
}

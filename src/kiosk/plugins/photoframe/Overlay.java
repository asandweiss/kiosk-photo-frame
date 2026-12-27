// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Everything drawn over the photos: the date, a large clock and the weather at the lower left, and when and where the
 * photos were taken at the lower right. Sizes are in hundredths of the screen's short side.
 */
final class Overlay {
    private static final int WHITE = 0xFFFFFFFF;
    private static final float EDGE = 8.7f, TIME = 12.6f, DATE = 3.9f, CAPTION = 2.5f, CAPTION_STEP = 3.5f, EVENT = 3.3f, EVENT_STEP = 4.4f, COVER = 8.2f;
    /** Starts a line that names an event, which stands larger above the photo's own line. */
    static final String EVENT_LINE = "\u0001";

    private Overlay() {}

    /** The hour format: 12, 24 or 0 for no clock. A 12 hour clock shows no AM or PM. */
    static String time(long now, int clock, TimeZone zone) {
        return format(clock == 24 ? "HH:mm" : "h:mm", now, zone);
    }

    static String date(long now, TimeZone zone) { return format("EEE, MMM d", now, zone); }

    /** "Dec 24, 2026, Houston", by the calendar where the photo was taken. Either part may be missing. */
    static String caption(Album.Photo photo, boolean date, String city) {
        String when = date && photo.dated() ? format("MMM d, yyyy", photo.taken + photo.offset, TimeZone.getTimeZone("UTC")) : "";
        return when.isEmpty() || city.isEmpty() ? when + city : when + ", " + city;
    }

    /** "Ann and Bob \u00b7 Dec 24, 2026, Houston". Either part may be missing. */
    static String caption(String names, String whenAndWhere) {
        return names.isEmpty() || whenAndWhere.isEmpty() ? names + whenAndWhere : names + " \u00b7 " + whenAndWhere;
    }

    /** The lines for one photo, or two when their events and details are given in the same order, saying nothing twice. */
    static List<String> lines(List<String> events, List<String> details) {
        List<String> lines = new ArrayList<>();
        String event = "";
        for (int i = 0; i < details.size(); i++) {
            if (!events.get(i).isEmpty() && !events.get(i).equals(event)) lines.add(EVENT_LINE + events.get(i));
            // A photo without an event must not seem to belong to the one above, so it goes first.
            if (i == 1 && events.get(1).isEmpty() && !event.isEmpty()) {
                if (!details.get(1).isEmpty()) lines.add(0, details.get(1));
                break;
            }
            event = events.get(i);
            if (!details.get(i).isEmpty() && !(i == 1 && details.get(0).equals(details.get(1)) && events.get(0).equals(event))) lines.add(details.get(i));
        }
        return lines;
    }

    private static String format(String pattern, long when, TimeZone zone) {
        SimpleDateFormat format = new SimpleDateFormat(pattern, Locale.getDefault());
        format.setTimeZone(zone);
        return format.format(new Date(when));
    }

    /** Milliseconds until the clock changes. */
    static long untilNextMinute(long now, TimeZone zone) { return 60_000 - Math.floorMod(now + zone.getOffset(now), 60_000L); }

    /** The shade that keeps white text readable on bright photos. */
    static void shade(Pen pen, int width, int height) {
        pen.shade(width, height - 45 * Math.min(width, height) / 100f, height, 0x78000000);
    }

    /**
     * Returns where the house badge is, as left, top, right and bottom, or null without one. arrow marks it as a button.
     * song is what this display plays, or null, and free is where the captions beside it begin.
     */
    static float[] clock(Pen pen, int width, int height, long now, TimeZone zone, int clock, Readings readings, boolean arrow, Song song, float free) {
        float unit = Math.min(width, height) / 100f, shadow = 0.9f * unit;
        float left = EDGE * unit, base = height - EDGE * unit;
        if (clock != 0) {
            pen.text(date(now, zone), left + 0.6f * unit, base - 13.8f * unit, DATE * unit, false, WHITE, shadow);
            String time = time(now, clock, zone);
            pen.text(time, left, base, TIME * unit, false, WHITE, shadow);
            left += pen.measure(time, TIME * unit, false) + 3.8f * unit;
        }
        boolean weather = !readings.condition.isEmpty() || readings.temperature != null;
        // The house badge stands under the temperature. An upright screen has no room beside the captions, so it goes on top.
        boolean badge = !readings.status.isEmpty(), above = height > width;
        // The song stands below both, on the line the clock stands on.
        float lift = song == null || above ? 0 : COVER * unit + 1.7f * unit;
        float line = base - (badge && !above ? 6f : lift > 0 ? 0.4f : 2.1f) * unit - lift;
        float end = left;
        if (weather) {
            float x = left;
            if (Sky.draw(pen, readings.condition, x, line - 4.6f * unit, 5.8f * unit)) x += 6.7f * unit;
            if (readings.temperature != null) pen.text(readings.temperature + "\u00b0", x, line, 5 * unit, false, WHITE, shadow);
            end = x + (readings.temperature == null ? 0 : pen.measure(readings.temperature + "\u00b0", 5 * unit, false)) + 3 * unit;
        }
        // An upright screen has room to the right of the weather, and nothing else stands there.
        if (song != null) song(pen, song, above ? end : left, base + 0.7f * unit, above ? width - 6 * unit : Math.max(free - 3 * unit, left + 34 * unit), unit);
        if (!badge) return null;
        float size = 3.1f * unit, wide = pen.measure(readings.status, size, true) + (arrow ? 5.6f : 3.6f) * unit;
        if (above) left = EDGE * unit;
        float bottom = above ? base - (clock != 0 ? 19.5f : weather ? 9 : 0) * unit : base + (weather || lift > 0 ? 0.7f : -2) * unit - lift;
        pen.pill(left, bottom - 4.9f * unit, left + wide, bottom, 1.1f * unit, badgeColor(readings.level));
        int ink = readings.level.equals(Readings.WARN) ? 0xFF202124 : WHITE;
        pen.text(readings.status, left + 1.8f * unit, bottom - 1.4f * unit, size, true, ink, 0);
        if (arrow) {
            float x = left + wide - 1.7f * unit, y = bottom - 2.45f * unit, arm = 0.85f * unit;
            pen.line(x - arm, y - arm, x, y, 0.4f * unit, ink);
            pen.line(x - arm, y + arm, x, y, 0.4f * unit, ink);
        }
        return new float[] {left, bottom - 4.9f * unit, left + wide, bottom};
    }

    /** The cover, and beside it the title and the artist, up to right at most. */
    private static void song(Pen pen, Song song, float left, float bottom, float right, float unit) {
        float size = COVER * unit, top = bottom - size, shadow = 0.9f * unit;
        if (song.cover != null) pen.cover(song.cover, left, top, size, 0.9f * unit);
        else {
            // A note until the cover arrives, or when there is none.
            pen.pill(left, top, left + size, bottom, 0.9f * unit, 0xCC3C4043);
            float x = left + 0.33f * size, y = top + 0.72f * size;
            pen.circle(x, y, 0.1f * size, WHITE);
            pen.circle(x + 0.32f * size, y - 0.06f * size, 0.1f * size, WHITE);
            pen.line(x + 0.08f * size, y, x + 0.08f * size, y - 0.42f * size, 0.05f * size, WHITE);
            pen.line(x + 0.4f * size, y - 0.06f * size, x + 0.4f * size, y - 0.48f * size, 0.05f * size, WHITE);
            pen.line(x + 0.08f * size, y - 0.42f * size, x + 0.4f * size, y - 0.48f * size, 0.09f * size, WHITE);
        }
        float x = left + size + 1.7f * unit, room = right - x;
        if (song.artist.isEmpty()) pen.text(fit(pen, song.title, 3.1f * unit, room), x, top + 0.62f * size, 3.1f * unit, true, WHITE, shadow);
        else {
            pen.text(fit(pen, song.title, 3.1f * unit, room), x, top + 0.44f * size, 3.1f * unit, true, WHITE, shadow);
            pen.text(fit(pen, song.artist, 2.6f * unit, room), x, top + 0.86f * size, 2.6f * unit, false, WHITE, shadow);
        }
    }

    /** Where the captions begin, from the left, or the whole width without any. */
    static float captionsLeft(Pen pen, int width, int height, List<String> lines) {
        float unit = Math.min(width, height) / 100f, widest = 0;
        for (String line : lines) {
            boolean event = line.startsWith(EVENT_LINE);
            widest = Math.max(widest, pen.measure(event ? line.substring(EVENT_LINE.length()) : line, (event ? EVENT : CAPTION) * unit, true));
        }
        return widest == 0 ? width - 5 * unit : width - 8.2f * unit - Math.min(widest, width - 80 * unit);
    }

    /**
     * What a dark room gets instead of photos: a large warm clock in the middle of a black screen, and below it the badge,
     * but only when it is red or amber. level dims it all, from 0 to 1. Returns where the badge is, like clock().
     */
    static float[] night(Pen pen, int width, int height, long now, TimeZone zone, int clock, Readings readings, boolean arrow, float level, float shown) {
        int alpha = Math.round(255 * Math.max(0, Math.min(1, shown))) << 24;
        float unit = Math.min(width, height) / 100f;
        pen.pill(0, 0, width, height, 0, alpha);
        int hours = clock == 0 ? 12 : clock;
        // As large for 1:05 as for 10:19, so that it never changes size.
        float size = Math.min(60 * unit, 0.62f * width / pen.measure("10:09", 1000, true) * 1000);
        String time = time(now, hours, zone);
        pen.text(time, (width - pen.measure(time, size, true)) / 2, height / 2f + size * 0.36f, size, true, alpha | dim(0xF0DDB0, level), 0);
        if (readings.status.isEmpty() || !important(readings)) return null;
        boolean red = readings.level.equals(Readings.ALERT);
        float text = 4.4f * unit, wide = pen.measure(readings.status, text, true) + (arrow ? 7.6f : 4.8f) * unit;
        float left = (width - wide) / 2, bottom = Math.min(height - 6 * unit, height / 2f + size * 0.36f + 17 * unit), top = bottom - 7.2f * unit;
        pen.pill(left, top, left + wide, bottom, 1.5f * unit, alpha | dim(badgeColor(readings.level), level));
        int ink = alpha | (red ? dim(0xFFFFFF, Math.min(1, level * 1.6f)) : 0);
        pen.text(readings.status, left + 2.4f * unit, bottom - 2.1f * unit, text, true, ink, 0);
        if (arrow) {
            float x = left + wide - 2.4f * unit, y = bottom - 3.6f * unit, arm = 1.15f * unit;
            pen.line(x - arm, y - arm, x, y, 0.55f * unit, ink);
            pen.line(x - arm, y + arm, x, y, 0.55f * unit, ink);
        }
        return new float[] {left, top, left + wide, bottom};
    }

    /** Worth showing in the dark. "Alarm on" is not. */
    static boolean important(Readings readings) { return readings.level.equals(Readings.ALERT) || readings.level.equals(Readings.WARN); }

    private static int dim(int rgb, float level) {
        int r = Math.round((rgb >> 16 & 255) * level), g = Math.round((rgb >> 8 & 255) * level), b = Math.round((rgb & 255) * level);
        return r << 16 | g << 8 | b;
    }

    /** The photos' own lines at the lower right, the left photo's on top. alpha fades them with the photos. */
    static void captions(Pen pen, int width, int height, List<String> lines, int alpha) {
        float unit = Math.min(width, height) / 100f;
        // Beside the clock on a wide screen, and above it on an upright one, which has no room beside it.
        boolean above = height > width;
        float room = above ? width - 17 * unit : width - 80 * unit;
        float baseline = height - (EDGE + (above ? 27 : 0)) * unit;
        for (int i = lines.size() - 1; i >= 0; i--) {
            boolean event = lines.get(i).startsWith(EVENT_LINE);
            float size = (event ? EVENT : CAPTION) * unit;
            String text = fit(pen, event ? lines.get(i).substring(EVENT_LINE.length()) : lines.get(i), size, room);
            pen.text(text, width - 8.2f * unit - pen.measure(text, size, true), baseline, size, true, alpha << 24 | 0xFFFFFF, 0.9f * unit);
            baseline -= (event ? EVENT_STEP + 0.6f : i > 0 && lines.get(i - 1).startsWith(EVENT_LINE) ? CAPTION_STEP + 0.3f : CAPTION_STEP) * unit;
        }
    }

    private static String fit(Pen pen, String text, float size, float room) {
        if (pen.measure(text, size, true) <= room) return text;
        int end = text.length();
        while (end > 1 && pen.measure(text.substring(0, end).trim() + "\u2026", size, true) > room) end--;
        return text.substring(0, end).trim() + "\u2026";
    }

    /** Red needs someone now, amber is worth knowing, green is all well, and gray is only news. */
    static int badgeColor(String level) {
        return level.equals(Readings.ALERT) ? 0xFFD93025 : level.equals(Readings.WARN) ? 0xFFF9B938
            : level.equals(Readings.GOOD) ? 0xFF3F8F3A : 0xCC3C4043;
    }
}

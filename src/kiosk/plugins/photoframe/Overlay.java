// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

import java.text.SimpleDateFormat;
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
    private static final float EDGE = 8.7f, TIME = 12.6f, DATE = 3.9f, CAPTION = 2.5f, CAPTION_STEP = 3.5f;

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

    static void clock(Pen pen, int width, int height, long now, TimeZone zone, int clock, Readings readings) {
        float unit = Math.min(width, height) / 100f, shadow = 0.9f * unit;
        float left = EDGE * unit, base = height - EDGE * unit;
        if (clock != 0) {
            pen.text(date(now, zone), left + 0.6f * unit, base - 13.8f * unit, DATE * unit, false, WHITE, shadow);
            String time = time(now, clock, zone);
            pen.text(time, left, base, TIME * unit, false, WHITE, shadow);
            left += pen.measure(time, TIME * unit, false) + 3.8f * unit;
        }
        boolean weather = !readings.condition.isEmpty() || readings.temperature != null;
        // The air quality badge stands under the temperature, or in its place when there is no weather.
        float line = base - (readings.air != null ? 6f : 2.1f) * unit;
        if (weather) {
            float x = left;
            if (Sky.draw(pen, readings.condition, x, line - 4.6f * unit, 5.8f * unit)) x += 6.7f * unit;
            if (readings.temperature != null) pen.text(readings.temperature + "\u00b0", x, line, 5 * unit, false, WHITE, shadow);
        }
        if (readings.air != null) {
            String air = readings.air + " AQI";
            float size = 3.1f * unit, bottom = base + (weather ? 0.7f : -2) * unit, top = bottom - 4.9f * unit;
            float wide = Math.max(13.2f * unit, pen.measure(air, size, true) + 3.6f * unit);
            pen.pill(left, top, left + wide, bottom, 1.1f * unit, airColor(readings.air));
            pen.text(air, left + (wide - pen.measure(air, size, true)) / 2, bottom - 1.35f * unit, size, true,
                airText(readings.air), 0);
        }
    }

    /** The photos' own lines at the lower right, the left photo's on top. alpha fades them with the photos. */
    static void captions(Pen pen, int width, int height, List<String> lines, int alpha) {
        float unit = Math.min(width, height) / 100f;
        float baseline = height - EDGE * unit - CAPTION_STEP * unit * (lines.size() - 1);
        for (String text : lines) {
            float wide = pen.measure(text, CAPTION * unit, true);
            pen.text(text, width - 8.2f * unit - wide, baseline, CAPTION * unit, true, alpha << 24 | 0xFFFFFF, 0.9f * unit);
            baseline += CAPTION_STEP * unit;
        }
    }

    /** The US EPA's colors for the air quality index. */
    static int airColor(int index) {
        return index <= 50 ? 0xFF4C9A2A : index <= 100 ? 0xFFF9D648 : index <= 150 ? 0xFFEF8533 : index <= 200 ? 0xFFD93025
            : index <= 300 ? 0xFF8F3F97 : 0xFF7E0023;
    }

    private static int airText(int index) { return index > 50 && index <= 150 ? 0xFF202124 : WHITE; }
}

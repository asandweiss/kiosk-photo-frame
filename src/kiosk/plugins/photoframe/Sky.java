// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

/** Small color pictures of the weather, drawn from circles and lines. Each fits a square. */
final class Sky {
    private static final int SUN = 0xFFFFA726, MOON = 0xFFF6E3A1, CLOUD = 0xFFF5F7FA, GRAY = 0xFFB4BDC9, DARK = 0xFF8C98A8;
    private static final int RAIN = 0xFF64B5F6, SNOW = 0xFFFFFFFF, BOLT = 0xFFFFD54F;

    private Sky() {}

    /** Draws Home Assistant's condition in the square at left, top. False for a condition it does not know. */
    static boolean draw(Pen pen, String condition, float left, float top, float size) {
        switch (condition) {
            case "sunny": sun(pen, left + size * 0.5f, top + size * 0.5f, size * 0.27f, true); return true;
            case "clear-night": moon(pen, left + size * 0.5f, top + size * 0.5f, size * 0.38f); return true;
            case "partlycloudy":
                sun(pen, left + size * 0.42f, top + size * 0.36f, size * 0.31f, false);
                cloud(pen, left + size * 0.08f, top + size * 0.38f, size * 0.88f, CLOUD);
                return true;
            case "cloudy":
                cloud(pen, left + size * 0.3f, top + size * 0.1f, size * 0.68f, DARK);
                cloud(pen, left, top + size * 0.28f, size * 0.9f, CLOUD);
                return true;
            case "rainy": cloud(pen, left, top, size, CLOUD); drops(pen, left, top, size, 3, 0.16f); return true;
            case "pouring": cloud(pen, left, top, size, GRAY); drops(pen, left, top, size, 4, 0.26f); return true;
            case "snowy": cloud(pen, left, top, size, CLOUD); flakes(pen, left, top, size, 0.27f, 0.5f, 0.73f); return true;
            case "snowy-rainy":
                cloud(pen, left, top, size, CLOUD);
                flakes(pen, left, top, size, 0.27f, 0.73f);
                pen.line(left + size * 0.53f, top + size * 0.72f, left + size * 0.47f, top + size * 0.92f, size * 0.07f, RAIN);
                return true;
            case "hail": cloud(pen, left, top, size, GRAY); flakes(pen, left, top, size, 0.27f, 0.5f, 0.73f); return true;
            case "lightning": cloud(pen, left, top, size, GRAY); bolt(pen, left, top, size); return true;
            case "lightning-rainy":
                cloud(pen, left, top, size, GRAY);
                pen.line(left + size * 0.24f, top + size * 0.7f, left + size * 0.18f, top + size * 0.88f, size * 0.07f, RAIN);
                pen.line(left + size * 0.82f, top + size * 0.7f, left + size * 0.76f, top + size * 0.88f, size * 0.07f, RAIN);
                bolt(pen, left, top, size);
                return true;
            case "fog":
                for (int i = 0; i < 4; i++) {
                    float y = top + size * (0.22f + 0.19f * i), in = size * (i % 2 == 0 ? 0.08f : 0.2f);
                    pen.line(left + in, y, left + size - in, y, size * 0.09f, i % 2 == 0 ? CLOUD : GRAY);
                }
                return true;
            case "windy":
            case "windy-variant":
                pen.line(left + size * 0.05f, top + size * 0.32f, left + size * 0.7f, top + size * 0.32f, size * 0.09f, CLOUD);
                pen.line(left + size * 0.2f, top + size * 0.52f, left + size * 0.95f, top + size * 0.52f, size * 0.09f, GRAY);
                pen.line(left + size * 0.05f, top + size * 0.72f, left + size * 0.55f, top + size * 0.72f, size * 0.09f, CLOUD);
                return true;
            case "exceptional":
                pen.shape(new float[] {left + size * 0.5f, top + size * 0.1f, left + size * 0.95f, top + size * 0.88f,
                    left + size * 0.05f, top + size * 0.88f}, BOLT);
                pen.line(left + size * 0.5f, top + size * 0.4f, left + size * 0.5f, top + size * 0.62f, size * 0.09f, 0xFF202124);
                pen.circle(left + size * 0.5f, top + size * 0.76f, size * 0.05f, 0xFF202124);
                return true;
            default: return false;
        }
    }

    private static void sun(Pen pen, float x, float y, float radius, boolean rays) {
        pen.circle(x, y, radius, SUN);
        if (!rays) return;
        for (int i = 0; i < 8; i++) {
            double angle = Math.PI * i / 4;
            float cos = (float) Math.cos(angle), sin = (float) Math.sin(angle);
            pen.line(x + cos * radius * 1.38f, y + sin * radius * 1.38f, x + cos * radius * 1.72f, y + sin * radius * 1.72f, radius * 0.24f, SUN);
        }
    }

    /** A crescent: the outer edge of one circle and the inner edge of another. */
    private static void moon(Pen pen, float x, float y, float radius) {
        int steps = 28;
        float[] points = new float[steps * 4];
        double from = Math.toRadians(-62), to = Math.toRadians(208);
        double x1 = Math.cos(from), y1 = Math.sin(from), x2 = Math.cos(to), y2 = Math.sin(to);
        // The inner circle passes through both tips.
        double cx = (x1 + x2) / 2 + 0.42 * Math.cos(Math.toRadians(-107)), cy = (y1 + y2) / 2 + 0.42 * Math.sin(Math.toRadians(-107));
        double inner = Math.hypot(x1 - cx, y1 - cy), start = Math.atan2(y2 - cy, x2 - cx), end = Math.atan2(y1 - cy, x1 - cx);
        if (start < end) start += 2 * Math.PI;
        for (int i = 0; i < steps; i++) {
            double part = i / (steps - 1.0), out = from + (to - from) * part, in = start + (end - start) * part;
            points[i * 2] = x + radius * (float) Math.cos(out);
            points[i * 2 + 1] = y + radius * (float) Math.sin(out);
            points[(steps + i) * 2] = x + radius * (float) (cx + inner * Math.cos(in));
            points[(steps + i) * 2 + 1] = y + radius * (float) (cy + inner * Math.sin(in));
        }
        pen.shape(points, MOON);
    }

    private static void cloud(Pen pen, float left, float top, float size, int color) {
        pen.circle(left + size * 0.27f, top + size * 0.43f, size * 0.18f, color);
        pen.circle(left + size * 0.5f, top + size * 0.32f, size * 0.24f, color);
        pen.circle(left + size * 0.75f, top + size * 0.44f, size * 0.17f, color);
        pen.pill(left + size * 0.09f, top + size * 0.36f, left + size * 0.92f, top + size * 0.61f, size * 0.12f, color);
    }

    private static void drops(Pen pen, float left, float top, float size, int count, float length) {
        for (int i = 0; i < count; i++) {
            float x = left + size * (0.5f + (i - (count - 1) / 2f) * (count == 3 ? 0.23f : 0.19f));
            pen.line(x, top + size * 0.71f, x - size * length * 0.35f, top + size * (0.71f + length), size * 0.07f, RAIN);
        }
    }

    private static void flakes(Pen pen, float left, float top, float size, float... across) {
        for (int i = 0; i < across.length; i++) pen.circle(left + size * across[i], top + size * (i % 2 == 0 ? 0.76f : 0.88f), size * 0.055f, SNOW);
    }

    private static void bolt(Pen pen, float left, float top, float size) {
        float[] at = {0.56f, 0.5f, 0.36f, 0.77f, 0.49f, 0.77f, 0.42f, 1f, 0.66f, 0.69f, 0.52f, 0.69f};
        for (int i = 0; i < at.length; i++) at[i] = (i % 2 == 0 ? left : top) + size * at[i];
        pen.shape(at, BOLT);
    }
}

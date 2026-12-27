// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

/**
 * What can be tapped on the photos: the sound button on a video, and the window that closes the garage door. Sizes are in
 * hundredths of the screen's short side.
 */
final class Controls {
    static final int NOTHING = 0, SPEAKER = 1, QUIETER = 2, LOUDER = 3;
    /** Parts of the door window. */
    static final int OUTSIDE = 0, INSIDE = 1, DISMISS = 2, CLOSE = 3;
    /** How long the drawn door takes to come down, and how long the real one gets before something seems wrong. */
    static final long DOOR_MS = 12_000, PATIENCE_MS = 45_000;

    private static final int WHITE = 0xFFFFFFFF, INK = 0xFF1F1F1F, SOFT = 0xFF6B6A66, PAPER = 0xFFF0EFEA, ORANGE = 0xFFE0672A;
    private static final float EDGE = 8.7f, RADIUS = 5.2f, STEP = 11f;

    private Controls() {}

    // ---- Sound

    /** The round button at the upper right of a video. With sound on it grows to hold the volume. */
    static void sound(Pen pen, int width, int height, boolean loud, int volume) {
        float u = Math.min(width, height) / 100f, x = width - (EDGE + RADIUS) * u, y = (EDGE + RADIUS) * u, r = RADIUS * u;
        boolean levels = loud && volume >= 0;
        float far = levels ? x - 3 * STEP * u : x;
        pen.pill(far - r, y - r, x + r, y + r, r, 0x99202124);
        speaker(pen, x, y, u, loud);
        if (!levels) return;
        float arm = 1.5f * u, line = 0.55f * u;
        pen.line(x - STEP * u - arm, y, x - STEP * u + arm, y, line, WHITE);
        pen.line(x - STEP * u, y - arm, x - STEP * u, y + arm, line, WHITE);
        String level = Integer.toString(volume);
        float size = 3.2f * u;
        pen.text(level, x - 2 * STEP * u - pen.measure(level, size, true) / 2, y + size * 0.36f, size, true, WHITE, 0);
        pen.line(far - arm, y, far + arm, y, line, WHITE);
    }

    private static void speaker(Pen pen, float x, float y, float u, boolean loud) {
        float s = u * 0.95f, l = x - 0.7f * s;
        pen.shape(new float[] {l - 2.1f * s, y - 0.9f * s, l - 0.9f * s, y - 0.9f * s, l + 0.8f * s, y - 2.4f * s, l + 0.8f * s, y + 2.4f * s,
            l - 0.9f * s, y + 0.9f * s, l - 2.1f * s, y + 0.9f * s}, WHITE);
        if (loud) {
            arc(pen, l + 0.8f * s, y, 1.4f * s, 0.42f * s);
            arc(pen, l + 0.8f * s, y, 2.6f * s, 0.42f * s);
        } else {
            float a = l + 2f * s, b = l + 4f * s;
            pen.line(a, y - s, b, y + s, 0.45f * s, WHITE);
            pen.line(a, y + s, b, y - s, 0.45f * s, WHITE);
        }
    }

    private static void arc(Pen pen, float x, float y, float r, float line) {
        double from = -0.8, step = 0.2;
        for (int i = 0; i < 8; i++) {
            double a = from + i * step, b = a + step;
            pen.line(x + (float) Math.cos(a) * r, y + (float) Math.sin(a) * r, x + (float) Math.cos(b) * r, y + (float) Math.sin(b) * r, line, WHITE);
        }
    }

    /** Which part of the sound button a tap is on. */
    static int soundAt(int width, int height, boolean loud, int volume, float tapX, float tapY) {
        float u = Math.min(width, height) / 100f, x = width - (EDGE + RADIUS) * u, y = (EDGE + RADIUS) * u, reach = STEP / 2 * u;
        // Easy to hit: everything up to the corner of the screen counts.
        if (tapY > y + 1.6f * RADIUS * u) return NOTHING;
        if (tapX > x - (loud && volume >= 0 ? reach : 1.6f * RADIUS * u)) return SPEAKER;
        if (!loud || volume < 0) return NOTHING;
        if (tapX > x - STEP * u - reach) return LOUDER;
        if (tapX > x - 2 * STEP * u - reach) return INSIDE_LEVEL;
        return tapX > x - 3 * STEP * u - 1.6f * RADIUS * u ? QUIETER : NOTHING;
    }

    /** A tap on the number itself, which does nothing. */
    static final int INSIDE_LEVEL = 4;

    // ---- The door

    /** What the window says and shows. Immutable. */
    static final class Door {
        /** Home Assistant's word: open, opening, closing or closed. Empty when unknown or not chosen. */
        final String state;
        /** When it was asked to close, or 0. */
        final long asked;
        final boolean refused;

        Door(String state, long asked, boolean refused) {
            this.state = state;
            this.asked = asked;
            this.refused = refused;
        }

        static final Door NONE = new Door("", 0, false);

        /** Not closed, so there is something to do about it. */
        boolean open() { return state.equals("open") || state.equals("opening") || state.equals("closing"); }

        boolean shut() { return state.equals("closed"); }

        boolean moving(long now) { return !refused && !shut() && (state.equals("closing") || asked > 0 && now - asked < PATIENCE_MS); }

        String title(long now) {
            return shut() ? "Closed" : moving(now) ? "Closing\u2026" : refused ? "Could not close" : asked > 0 ? "Still open"
                : state.isEmpty() ? "Not connected" : state.equals("opening") ? "Opening\u2026" : "Open";
        }

        boolean closable(long now) { return open() && !moving(now); }

        /** How far up the drawn door is, 0 to 1. It never looks shut before the real one says so. */
        float up(long now) {
            if (shut()) return 0;
            return moving(now) && asked > 0 ? (float) Math.max(0.06, 1 - (now - asked) / (double) DOOR_MS) : 1;
        }
    }

    /** The window: left, top, right, bottom and the unit it is measured in. */
    private static float[] window(int width, int height) {
        float u = Math.min(width, height) / 100f, w = Math.min(78 * u, width - 10 * u), h = 82 * u;
        return new float[] {(width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2, u};
    }

    static void door(Pen pen, int width, int height, Door door, long now) {
        pen.pill(0, 0, width, height, 0, 0x99101418);
        float[] b = window(width, height);
        float u = b[4], l = b[0], t = b[1], r = b[2], bottom = b[3], pad = 4 * u;
        pen.pill(l, t, r, bottom, 3.4f * u, PAPER);
        pen.text("Garage door", l + pad, t + 8.6f * u, 4.2f * u, true, INK, 0);
        float x = r - pad - 4 * u, y = t + 7.4f * u;
        pen.pill(x - 4 * u, y - 4 * u, x + 4 * u, y + 4 * u, 2 * u, WHITE);
        pen.line(x - 1.3f * u, y - 1.3f * u, x + 1.3f * u, y + 1.3f * u, 0.5f * u, INK);
        pen.line(x - 1.3f * u, y + 1.3f * u, x + 1.3f * u, y - 1.3f * u, 0.5f * u, INK);
        float top = t + 14.5f * u, base = bottom - 18.5f * u;
        pen.pill(l + pad, top, r - pad, base, 2.4f * u, WHITE);
        String word = door.title(now);
        float size = 5f * u;
        pen.text(word, (l + r - pen.measure(word, size, false)) / 2, top + 7.4f * u, size, false, door.refused || word.equals("Still open") ? 0xFFC5221F : INK, 0);
        garage(pen, (l + r) / 2, base - 2.6f * u, u, door.up(now));
        boolean ready = door.closable(now);
        String text = door.shut() ? "Closed" : door.moving(now) ? "Closing\u2026" : door.asked > 0 ? "Try again" : "Close";
        float bt = bottom - 14.5f * u, bb = bottom - pad;
        pen.pill(l + pad, bt, r - pad, bb, 2.4f * u, ready ? ORANGE : 0xFFE3E1DA);
        size = 3.7f * u;
        pen.text(text, (l + r - pen.measure(text, size, true)) / 2, (bt + bb) / 2 + size * 0.36f, size, true, ready ? WHITE : SOFT, 0);
    }

    /** A brick garage front, standing on the ground line, with its door this far up. */
    private static void garage(Pen pen, float x, float ground, float u, float up) {
        float w = 21 * u, wall = ground - 22 * u, roof = wall - 9 * u;
        pen.pill(x - w - 4 * u, ground - 0.9f * u, x + w + 4 * u, ground + 0.4f * u, 0.6f * u, 0xFFD5D0C6);
        pen.pill(x - w, wall - 0.5f * u, x + w, ground - 0.6f * u, 0, 0xFFC98A72);
        for (int row = 0; row < 11; row++) {
            float y = wall + (0.9f + row * 1.95f) * u;
            if (y < ground - u) pen.line(x - w + 0.2f * u, y, x + w - 0.2f * u, y, 0.16f * u, 0xFFDCB2A0);
        }
        pen.shape(new float[] {x - w - 2.4f * u, wall, x - w + 5 * u, roof, x + w - 5 * u, roof, x + w + 2.4f * u, wall}, 0xFF5B6577);
        pen.pill(x - w - 2.4f * u, wall - 0.3f * u, x + w + 2.4f * u, wall + 0.9f * u, 0.3f * u, 0xFFEDE6D6);
        float dl = x - 15 * u, dr = x + 15 * u, dt = wall + 4.6f * u, db = ground - 0.6f * u, tall = db - dt;
        pen.pill(dl - 1.1f * u, dt - 1.1f * u, dr + 1.1f * u, db, 0.3f * u, 0xFFEDE6D6);
        // Inside: a lit back wall and the floor.
        pen.pill(dl, dt, dr, db, 0, 0xFF6E5B45);
        pen.pill(dl, db - 3.2f * u, dr, db, 0, 0xFF9B948A);
        pen.pill(x - 2.6f * u, dt + 5.4f * u, x + 2.6f * u, db - 3.2f * u, 0.2f * u, 0xFFE7DFCF);
        pen.circle(x + 1.7f * u, dt + 10.6f * u, 0.35f * u, 0xFF8A7B5E);
        // The door, whose panels disappear upwards as it opens.
        float low = db - tall * up, panel = tall / 4;
        if (low <= dt + 0.2f * u) return;
        pen.pill(dl, dt, dr, low, 0, 0xFFD9CFBC);
        for (int i = 1; i <= 4; i++) {
            float foot = low - (i - 1) * panel, head = foot - panel;
            if (foot <= dt) break;
            if (i > 1) pen.line(dl + 0.1f * u, foot, dr - 0.1f * u, foot, 0.2f * u, 0xFFB5A98F);
            for (int c = 0; c < 6; c++) {
                float a = dl + (0.6f + c * 4.95f) * u, high = Math.max(dt + 0.2f * u, head + 0.8f * u), deep = foot - 0.8f * u;
                if (deep > high) pen.pill(a, high, a + 4.05f * u, deep, 0.2f * u, 0xFFCBBFA8);
            }
        }
    }

    static int doorAt(int width, int height, float x, float y) {
        float[] b = window(width, height);
        float u = b[4];
        if (x < b[0] || x > b[2] || y < b[1] || y > b[3]) return OUTSIDE;
        if (x > b[2] - 14 * u && y < b[1] + 13.5f * u) return DISMISS;
        return y > b[3] - 16 * u ? CLOSE : INSIDE;
    }
}

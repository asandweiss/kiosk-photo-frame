// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

/**
 * Decides from the light sensor whether the room is dark. A passing shadow does not count, and it takes clearly more light
 * to end the dark than to start it, so that the display's own glow never makes it flicker. Used by one thread.
 */
final class Dusk {
    static final long DOWN_MS = 10_000, UP_MS = 1_500;

    private boolean dark;
    private float lux = -1;
    /** When the light crossed the line, or -1. */
    private long since = -1;
    /** The first reading counts at once, so a dark room never sees a photo first. */
    private boolean first = true;

    Dusk(boolean dark) { this.dark = dark; }

    void reading(float now) { lux = now; }

    /** Whether it is dark, with everything at or below the limit counting as dark. */
    boolean dark(float limit, long now) {
        if (lux < 0) return dark;
        boolean next = lux <= (dark ? Math.max(2 * limit, limit + 2) : limit);
        if (next == dark) since = -1;
        else {
            if (since < 0) since = now;
            if (first || now - since >= (next ? DOWN_MS : UP_MS)) {
                dark = next;
                since = -1;
            }
        }
        first = false;
        return dark;
    }

    /** Milliseconds until it is worth asking again without a new reading, or 0 for never. */
    long due(long now) { return since < 0 ? 0 : Math.max(1, since + (dark ? UP_MS : DOWN_MS) - now); }
}

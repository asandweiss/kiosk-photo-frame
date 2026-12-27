// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

/** A soft blur for small pictures: a box blur, three times over, which is close to a real lens's. */
final class Blur {
    private Blur() {}

    /** Blurs opaque pixels in place. The edges repeat outwards, so they do not darken. */
    static void soften(int[] pixels, int width, int height, int radius) {
        int[] other = new int[pixels.length];
        for (int pass = 0; pass < 3; pass++) {
            // Each run turns the picture on its side, so two runs do both directions.
            run(pixels, other, width, height, radius);
            run(other, pixels, height, width, radius);
        }
    }

    private static void run(int[] from, int[] to, int width, int height, int radius) {
        int span = 2 * radius + 1;
        for (int y = 0; y < height; y++) {
            int row = y * width, r = span / 2, g = r, b = r;
            for (int x = -radius; x <= radius; x++) {
                int p = from[row + Math.max(0, Math.min(width - 1, x))];
                r += p >> 16 & 255;
                g += p >> 8 & 255;
                b += p & 255;
            }
            for (int x = 0; x < width; x++) {
                to[x * height + y] = 0xFF000000 | r / span << 16 | g / span << 8 | b / span;
                int in = from[row + Math.min(width - 1, x + radius + 1)], out = from[row + Math.max(0, x - radius)];
                r += (in >> 16 & 255) - (out >> 16 & 255);
                g += (in >> 8 & 255) - (out >> 8 & 255);
                b += (in & 255) - (out & 255);
            }
        }
    }
}

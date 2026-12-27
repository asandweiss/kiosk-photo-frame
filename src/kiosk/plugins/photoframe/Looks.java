// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Tells near copies apart from different photos. Each photo is reduced to a small gray picture, and two are compared a
 * little shifted each way, since shots of one moment are rarely framed quite the same. Worker thread only.
 */
final class Looks {
    static final int SIDE = 16;
    /** Two photos side by side should differ more than this when they are from the same day. */
    private static final double PAIR = 0.6;
    /** Alike enough, minutes apart, that the second adds nothing. */
    private static final double MOMENT = 0.8;
    /** The same picture, whenever it was taken: a second scan or a copy in another format. */
    private static final double COPY = 0.97;
    private static final long MOMENT_MS = 10 * 60_000L;
    private static final long BURST_MS = 60_000L;
    private static final long DAY_MS = 86_400_000L;
    private static final int KEEP = 4000;

    private static final class Seen {
        final byte[] look;
        final Album.Photo photo;

        Seen(byte[] look, Album.Photo photo) {
            this.look = look;
            this.photo = photo;
        }
    }

    private final Map<String, Seen> seen = new LinkedHashMap<>();

    /** Remembers a photo that will be shown. */
    void add(Album.Photo photo, byte[] look) {
        if (look == null) return;
        seen.put(photo.id, new Seen(look, photo));
        Iterator<String> oldest = seen.keySet().iterator();
        while (seen.size() > KEEP) {
            oldest.next();
            oldest.remove();
        }
    }

    /** Whether a near copy of this photo was shown already. */
    boolean repeats(Album.Photo photo, byte[] look) {
        if (look == null) return false;
        for (Seen other : seen.values()) if (!other.photo.id.equals(photo.id) && copy(photo, look, other.photo, other.look)) return true;
        return false;
    }

    static boolean copy(Album.Photo a, byte[] lookA, Album.Photo b, byte[] lookB) {
        if (lookA == null || lookB == null || a.tall() != b.tall() || a.video != b.video) return false;
        return gap(a, b) <= MOMENT_MS ? alike(lookA, lookB, 2) >= MOMENT : alike(lookA, lookB, 0) >= COPY;
    }

    /** Whether two photos are too much alike to stand side by side. */
    static boolean dull(Album.Photo a, byte[] lookA, Album.Photo b, byte[] lookB) {
        long gap = gap(a, b);
        // Scans share one made up time, so no gap at all says nothing.
        if (gap > 0 && gap <= BURST_MS) return true;
        if (lookA == null || lookB == null) return false;
        return alike(lookA, lookB, 2) >= (gap <= DAY_MS ? PAIR : 0.9);
    }

    private static long gap(Album.Photo a, Album.Photo b) {
        return a.dated() && b.dated() ? Math.abs(a.taken - b.taken) : Long.MAX_VALUE;
    }

    /** How alike two looks are, from -1 to 1, at the best of the shifts up to this many cells each way. */
    static double alike(byte[] a, byte[] b, int shift) {
        double best = -1;
        for (int dy = -shift; dy <= shift; dy++) {
            for (int dx = -shift; dx <= shift; dx++) {
                long n = 0, sa = 0, sb = 0, aa = 0, bb = 0, ab = 0;
                for (int y = Math.max(0, dy); y < Math.min(SIDE, SIDE + dy); y++) {
                    for (int x = Math.max(0, dx); x < Math.min(SIDE, SIDE + dx); x++) {
                        int u = a[y * SIDE + x] & 255, v = b[(y - dy) * SIDE + x - dx] & 255;
                        n++;
                        sa += u;
                        sb += v;
                        aa += u * u;
                        bb += v * v;
                        ab += u * v;
                    }
                }
                double spread = Math.sqrt(Math.max(1.0, (double) (n * aa - sa * sa) * (n * bb - sb * sb)));
                best = Math.max(best, (n * ab - sa * sb) / spread);
            }
        }
        return best;
    }
}

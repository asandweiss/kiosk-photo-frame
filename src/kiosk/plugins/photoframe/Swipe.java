// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

/** Where a photo under a finger goes. Turns count forward: 1 is the next photo, coming in from the right. */
final class Swipe {
    private Swipe() {}

    /** The turn a drag leads to: 1 to the left, -1 to the right, 0 for none. */
    static int side(float drag) { return drag < 0 ? 1 : drag > 0 ? -1 : 0; }

    /**
     * What letting go does. A quick flick goes the way it was thrown, or stays when thrown back. Otherwise the photo
     * turns once a third of it has moved. velocity is in pixels a second and flick the least that counts as one.
     */
    static int release(float drag, float velocity, int width, float flick) {
        int side = side(drag);
        if (side == 0 || width <= 0) return 0;
        if (Math.abs(velocity) >= flick) return side(velocity) == side ? side : 0;
        return Math.abs(drag) >= width / 3f ? side : 0;
    }

    /** How far the photo moves for a finger's travel: exactly along with it, or stiffly when nothing waits on that side. */
    static float follow(float travel, boolean ready, int width) {
        return ready ? Math.max(-width, Math.min(width, travel)) : travel * 0.2f;
    }

    /** Milliseconds for the rest of the way, keeping about the finger's speed. */
    static long settle(float distance, float velocity) {
        double speed = Math.max(Math.abs(velocity), 1800);
        return (long) Math.max(90, Math.min(280, Math.abs(distance) / speed * 1500));
    }
}

// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

/** The few drawing steps the overlay needs, so the same layout draws on the display and in the preview tests. */
interface Pen {
    float measure(String text, float size, boolean medium);

    /** Text standing on a baseline, with a soft dark shadow of the given radius behind it, or none at 0. */
    void text(String text, float x, float baseline, float size, boolean medium, int argb, float shadow);

    void circle(float x, float y, float radius, int argb);

    void pill(float left, float top, float right, float bottom, float radius, int argb);

    /** A line with round ends. */
    void line(float x1, float y1, float x2, float y2, float width, int argb);

    /** A filled shape through x, y pairs. */
    void shape(float[] points, int argb);

    /** A square picture with rounded corners. */
    void cover(Object picture, float left, float top, float size, float radius);

    /** A shade from clear at the top to the color at the bottom, across the whole width. */
    void shade(float width, float top, float bottom, int argb);
}

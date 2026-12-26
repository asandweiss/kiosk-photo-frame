// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

import android.graphics.Bitmap;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** What is on screen. The worker builds immutable scenes and the stage hands each to the views on display. Thread safe. */
final class Stage {
    /** A decoded photo, upright and no larger than its part of the screen, with a tiny copy for a blurred background. */
    static final class Picture {
        final Bitmap bitmap;
        final Bitmap blurred;
        final int width;
        final int height;
        /** Fill its part of the screen, cropping the rest, rather than show whole over its blurred copy. */
        final boolean fill;
        /** The photo as {@link Looks} compares it, or null when it could not be made. */
        final byte[] look;

        Picture(Bitmap bitmap, Bitmap blurred, int width, int height, boolean fill, byte[] look) {
            this.bitmap = bitmap;
            this.blurred = blurred;
            this.width = width;
            this.height = height;
            this.fill = fill;
            this.look = look;
        }
    }

    /** One slide ready to draw. */
    static final class Layer {
        final Deck.Slide slide;
        final Picture first;
        /** The other half of a pair, or null. */
        final Picture second;
        /** A pair one above the other, on a portrait screen. */
        final boolean stacked;
        final List<String> captions;

        Layer(Deck.Slide slide, Picture first, Picture second, boolean stacked, List<String> captions) {
            this.slide = slide;
            this.first = first;
            this.second = second;
            this.stacked = stacked;
            this.captions = captions;
        }

        Layer captions(List<String> next) { return new Layer(slide, first, second, stacked, next); }
    }

    /** A message, or a slide fading in over the one before from fadeStart. */
    static final class Scene {
        final String message;
        final Layer previous;
        final Layer current;
        final long fadeStart;
        final long fadeMs;
        /** Which part of a cropped photo stays, from 0 for the top to 100 for the bottom. */
        final int focus;

        private Scene(String message, Layer previous, Layer current, long fadeStart, long fadeMs, int focus) {
            this.message = message;
            this.previous = previous;
            this.current = current;
            this.fadeStart = fadeStart;
            this.fadeMs = fadeMs;
            this.focus = focus;
        }

        static Scene message(String text) { return new Scene(text, null, null, 0, 0, 50); }

        static Scene slide(Layer previous, Layer current, long fadeStart, long fadeMs, int focus) {
            return new Scene(null, previous, current, fadeStart, fadeMs, focus);
        }
    }

    /** The slides on either side of one, ready to follow a finger. Either may be null while it loads. */
    static final class Around {
        static final Around NONE = new Around(null, null, null);
        final Layer center;
        final Layer before;
        final Layer after;

        Around(Layer center, Layer before, Layer after) {
            this.center = center;
            this.before = before;
            this.after = after;
        }
    }

    /** The clock and readings. */
    static final class Hud {
        static final Hud NONE = new Hud(0, Readings.NONE);
        final int clock;
        final Readings readings;

        Hud(int clock, Readings readings) {
            this.clock = clock;
            this.readings = readings;
        }
    }

    /** Turns a downloaded photo into a picture no larger than width x height. Tests replace it. */
    interface Decoder {
        Picture decode(byte[] image, int width, int height, boolean fill) throws IOException;
    }

    /** A view that draws scenes. Called from any thread. */
    interface Display {
        void show(Scene scene);

        void around(Around around);

        void hud(Hud hud);
    }

    private final List<Display> displays = new CopyOnWriteArrayList<>();
    private volatile Scene scene = Scene.message("Loading photos...");
    private volatile Around around = Around.NONE;
    private volatile Hud hud = Hud.NONE;
    private volatile int width;
    private volatile int height;
    private volatile Runnable resizeListener = () -> {};

    void onResize(Runnable listener) { resizeListener = listener; }

    /** The size a view was laid out at. */
    void resized(int newWidth, int newHeight) {
        if (newWidth <= 0 || newHeight <= 0 || newWidth == width && newHeight == height) return;
        width = newWidth;
        height = newHeight;
        resizeListener.run();
    }

    int width() { return width; }

    int height() { return height; }

    synchronized void show(Scene next) {
        scene = next;
        for (Display display : displays) display.show(next);
    }

    synchronized void around(Around next) {
        around = next;
        for (Display display : displays) display.around(next);
    }

    synchronized void hud(Hud next) {
        hud = next;
        for (Display display : displays) display.hud(next);
    }

    synchronized void attach(Display display) {
        displays.add(display);
        display.hud(hud);
        display.show(scene);
        display.around(around);
    }

    void detach(Display display) { displays.remove(display); }

    Scene scene() { return scene; }

    Hud hud() { return hud; }

    static List<String> none() { return Collections.emptyList(); }
}

// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

import android.graphics.Bitmap;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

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

    /** The slides on either side of one, nearest first, ready to follow a finger as fast as it goes. */
    static final class Around {
        static final Around NONE = new Around(null, Collections.<Layer>emptyList(), Collections.<Layer>emptyList());
        final Layer center;
        /** The nearest on each side, or null while it loads. */
        final Layer before;
        final Layer after;
        private final List<Layer> earlier;
        private final List<Layer> later;

        Around(Layer center, List<Layer> earlier, List<Layer> later) {
            this.center = center;
            this.earlier = earlier;
            this.later = later;
            before = earlier.isEmpty() ? null : earlier.get(0);
            after = later.isEmpty() ? null : later.get(0);
        }

        int ahead() { return later.size(); }

        /** The same line of slides seen from another one in it, or null when that one is not in it. */
        Around from(Deck.Slide slide) {
            if (center == null) return null;
            if (center.slide == slide) return this;
            for (int side = 0; side < 2; side++) {
                List<Layer> toward = side == 0 ? later : earlier, away = side == 0 ? earlier : later;
                for (int i = 0; i < toward.size(); i++) {
                    if (toward.get(i).slide != slide) continue;
                    List<Layer> passed = new ArrayList<>();
                    for (int j = i - 1; j >= 0; j--) passed.add(toward.get(j));
                    passed.add(center);
                    passed.addAll(away);
                    List<Layer> rest = new ArrayList<>(toward.subList(i + 1, toward.size()));
                    return side == 0 ? new Around(toward.get(i), passed, rest) : new Around(toward.get(i), rest, passed);
                }
            }
            return null;
        }
    }

    /** What a dark room does: show only a clock, at or below this much light, this bright from 0 to 1. Immutable. */
    static final class Night {
        static final Night OFF = new Night(false, 0, 1);
        final boolean on;
        final float lux;
        final float level;

        Night(boolean on, float lux, float level) {
            this.on = on;
            this.lux = lux;
            this.level = level;
        }
    }

    /** The clock and readings, and the doors the badge can open a window about. */
    static final class Hud {
        static final Hud NONE = new Hud(0, Readings.NONE, Controls.Door.NONE, Controls.Door.NO_LOCK, Night.OFF, null);
        final int clock;
        final Readings readings;
        final Controls.Door door;
        final Controls.Door lock;
        final Night night;
        /** What this display is playing, or null. */
        final Song song;

        Hud(int clock, Readings readings, Controls.Door door, Controls.Door lock, Night night, Song song) {
            this.night = night;
            this.song = song;
            this.clock = clock;
            this.readings = readings;
            this.door = door;
            this.lock = lock;
        }

        /** What a tap on the badge is about: the open garage, the lock when the badge says something is unlocked, or null. */
        Controls.Door action() {
            if (door.open()) return door;
            return lock.open() && unlocked() >= 0 ? lock : null;
        }

        private int unlocked() { return readings.status.toLowerCase(java.util.Locale.ROOT).indexOf("unlocked"); }

        /** The window's heading. "Kitchen door unlocked" is about the kitchen door. */
        String heading() {
            if (action() != lock) return "Garage door";
            String name = readings.status.substring(0, unlocked()).trim();
            return name.isEmpty() ? "Door lock" : name;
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

        /** How light the room is now. */
        default void light(float lux) {}

        /** A video arrived, or the sound changed. */
        default void refresh() {}

        /** The worker has caught up with one slide the view turned to by itself. */
        default void followed() {}
    }

    private final List<Display> displays = new CopyOnWriteArrayList<>();
    private volatile Scene scene = Scene.message("Loading photos...");
    private volatile Around around = Around.NONE;
    private volatile Hud hud = Hud.NONE;
    /** How light the room is, or -1 while unknown. */
    private volatile float lux = -1;
    private volatile int width;
    private volatile int height;
    private volatile Runnable resizeListener = () -> {};
    /** Finds a slide's video on this display, or null. */
    private volatile Function<Album.Photo, File> videos = photo -> null;
    /** The slide whose video may be heard, or null while all is silent, and the display's volume or -1. */
    private volatile Deck.Slide loud;
    private volatile int volume = -1;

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

    synchronized void light(float now) {
        lux = now;
        for (Display display : displays) display.light(now);
    }

    float lux() { return lux; }

    void videos(Function<Album.Photo, File> finder) { videos = finder; }

    /** The video to play for a slide, or null for a photo, or one that is not here yet. */
    File video(Deck.Slide slide) { return slide.second == null && slide.first.video ? videos.apply(slide.first) : null; }

    void sound(Deck.Slide slide, int level) {
        loud = slide;
        volume = level;
        refresh();
    }

    boolean loud(Deck.Slide slide) { return slide != null && slide == loud; }

    int volume() { return volume; }

    void volume(int level) {
        volume = level;
        refresh();
    }

    void followed() { for (Display display : displays) display.followed(); }

    void refresh() { for (Display display : displays) display.refresh(); }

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

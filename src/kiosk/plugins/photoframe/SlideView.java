// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Region;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.net.ConnectivityManager;
import android.os.Build;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.TextureView;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import java.io.File;
import java.util.List;
import java.util.TimeZone;
import me.jxl.kiosk.plugins.KsTheme;
import me.jxl.kiosk.plugins.OverlayFactory;

/** Draws the scenes: photos filling the screen or half of it, crossfading, with the clock and captions on top. */
@SuppressLint("ViewConstructor")
final class SlideView extends View implements Stage.Display {
    /** What touching the photos does. Called on the main thread. */
    interface Touch {
        /** A finger took hold of the photo, so it must not change by itself. */
        void hold();

        /** Only the clock shows now, or the photos are back. */
        void dark(boolean now);

        /** The finger let go without turning. */
        void release();

        /** The view turned to this slide by itself and shows it already. */
        void turned(Stage.Layer to);

        /** Swiped towards a slide that is not ready: show it, without a fade, once it is. */
        void turn(int side);

        void close();

        /** A video's picture started moving, or may go on for longer: it is over in this many milliseconds. */
        void playing(Deck.Slide slide, long leftMs);

        void failed(Deck.Slide slide, String why);

        /** Let this video be heard, or null for silence. */
        void sound(Deck.Slide slide);

        /** One step louder or quieter. */
        void volume(int step);

        void closeDoor();

        void lockDoor();

        void metered(boolean now);
    }

    private final Paint photoPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint blurPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint fillPaint = new Paint();
    private final RectF rect = new RectF();
    private final CanvasPen pen;
    private final Stage stage;
    private final Touch touch;
    private final int slop;
    private final float flick;
    private Stage.Scene scene;
    /** A scene that arrived while a finger held the photo. */
    private Stage.Scene waiting;
    private Stage.Around around = Stage.Around.NONE;
    /** Turns made by hand that the worker has not caught up with. Until it has, what it says is old news. */
    private int turns;
    private VelocityTracker tracker;
    private float downX, downY, grabX;
    private long downAt;
    private boolean pressed, dragging;
    /** How far the photo is from its place, negative to the left. */
    private float drag;
    private ValueAnimator settling;
    private int settlingTo;
    private Stage.Hud hud = Stage.Hud.NONE;
    private boolean visible;
    private boolean failed;
    private final Runnable minute = this::invalidate;
    /** Plays videos on a texture behind this view, which stays clear over it. Null in case there is none. */
    private VideoPlayer player;
    private final Runnable sync = this::sync;
    private final RectF still = new RectF();
    /** Where the house badge was drawn, or null. */
    private float[] badge;
    /** The window about the garage door or the lock is open, which of the two, and its heading. */
    private boolean window;
    private boolean aboutLock;
    private String heading = "";
    private long windowUsed;
    private final Runnable tidy = this::tidy;
    private boolean listening;
    private Dusk dusk = new Dusk(false);
    /** The room is dark, so a clock on black replaces the photos. night is how far the one has faded into the other. */
    private boolean dark;
    private float night;
    private ValueAnimator fading;
    private final Runnable look = this::look;

    SlideView(Context context, Stage stage, Typeface regular, Typeface medium, Touch touch) {
        super(context);
        this.stage = stage;
        pen = new CanvasPen(regular, medium);
        // The blurred copy is darkened to half brightness, so the photo stands out from it.
        ColorMatrix darker = new ColorMatrix();
        darker.setScale(0.5f, 0.5f, 0.5f, 1f);
        blurPaint.setColorFilter(new ColorMatrixColorFilter(darker));
        this.touch = touch;
        ViewConfiguration rules = ViewConfiguration.get(context);
        slop = rules.getScaledTouchSlop();
        flick = 350 * context.getResources().getDisplayMetrics().density;
    }

    /** The photo follows the finger, with its neighbor right beside it. A tap closes the screensaver. */
    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (window) {
            windowTouch(event);
            return true;
        }
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                // Catching a photo still gliding home finishes that turn, so quick swipes go on without a wait.
                if (settling != null) settling.end();
                pressed = true;
                dragging = false;
                downX = event.getX();
                downY = event.getY();
                downAt = event.getEventTime();
                if (tracker != null) tracker.recycle();
                tracker = VelocityTracker.obtain();
                tracker.addMovement(event);
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_POINTER_UP:
                // A second finger ends the swipe rather than making the photo jump.
                if (pressed) letGo(0);
                pressed = false;
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!pressed || dark) return true;
                tracker.addMovement(event);
                float dx = event.getX() - downX, dy = event.getY() - downY;
                if (!dragging) {
                    if (Math.abs(dx) < slop || Math.abs(dx) < Math.abs(dy)) return true;
                    if (scene == null || scene.current == null) return true;
                    dragging = true;
                    grabX = event.getX();
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    touch.hold();
                }
                float travel = event.getX() - grabX;
                drag = Swipe.follow(travel, neighbor(Swipe.side(travel)) != null, getWidth());
                placeVideo();
                postInvalidateOnAnimation();
                return true;
            case MotionEvent.ACTION_UP:
                if (!pressed) return true;
                pressed = false;
                if (dragging) {
                    tracker.addMovement(event);
                    tracker.computeCurrentVelocity(1000);
                    float velocity = tracker.getXVelocity();
                    // How far the finger went counts, even when the photo could not follow.
                    glide(Swipe.release(event.getX() - grabX, velocity, getWidth(), flick), velocity);
                } else if (Math.abs(event.getX() - downX) < slop && Math.abs(event.getY() - downY) < slop
                    && event.getEventTime() - downAt < 600) {
                    tapped(event.getX(), event.getY());
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (pressed) letGo(0);
                pressed = false;
                return true;
            default: return true;
        }
    }

    /** The sound button and the house badge come first. A tap anywhere else closes the screensaver. */
    private void tapped(float x, float y) {
        Deck.Slide slide = playing();
        if (slide != null) {
            boolean loud = stage.loud(slide);
            switch (Controls.soundAt(getWidth(), getHeight(), loud, stage.volume(), x, y)) {
                case Controls.SPEAKER:
                    touch.sound(loud ? null : slide);
                    // Someone who wants to hear it gets to hear all of it.
                    if (!loud) touch.playing(slide, player.left());
                    return;
                case Controls.LOUDER: touch.volume(1); return;
                case Controls.QUIETER: touch.volume(-1); return;
                case Controls.INSIDE_LEVEL: return;
                default: break;
            }
        }
        float room = 2.5f * Math.min(getWidth(), getHeight()) / 100f;
        if (hud.action() != null && badge != null && x > badge[0] - room && x < badge[2] + room && y > badge[1] - room && y < badge[3] + room) {
            aboutLock = hud.action() == hud.lock;
            heading = hud.heading();
            window = true;
            windowUsed = System.currentTimeMillis();
            tidy();
            invalidate();
            return;
        }
        touch.close();
    }

    private void windowTouch(MotionEvent event) {
        windowUsed = System.currentTimeMillis();
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            pressed = true;
            downX = event.getX();
            downY = event.getY();
        }
        if (event.getActionMasked() != MotionEvent.ACTION_UP || !pressed) return;
        pressed = false;
        int part = Controls.doorAt(getWidth(), getHeight(), event.getX(), event.getY());
        // Sliding off a button takes it back.
        if (part != Controls.doorAt(getWidth(), getHeight(), downX, downY)) return;
        if (part == Controls.OUTSIDE || part == Controls.DISMISS) closeWindow();
        else if (part == Controls.CLOSE && about(hud).closable(System.currentTimeMillis())) {
            if (aboutLock) touch.lockDoor();
            else touch.closeDoor();
        }
    }

    private Controls.Door about(Stage.Hud from) { return aboutLock ? from.lock : from.door; }

    /** Minds the light only while the photos are on screen and someone wants the clock in the dark. */
    private void listen() {
        boolean want = visible && hud.night.on;
        if (want == listening) return;
        listening = want;
        removeCallbacks(look);
        if (want) {
            dusk = new Dusk(dark);
            dusk.reading(stage.lux());
            look();
        } else if (!hud.night.on && dark) darken(false);
    }

    private void look() {
        removeCallbacks(look);
        if (!listening) return;
        long now = SystemClock.elapsedRealtime();
        if (dusk.dark(hud.night.lux, now) != dark) {
            Deck.Slide slide = playing();
            // Nobody loses a video they are listening to, or a photo or window under their finger.
            if (!dark && (pressed || dragging || settling != null || window || slide != null && stage.loud(slide))) postDelayed(look, 1000);
            else darken(!dark);
            return;
        }
        long wait = dusk.due(now);
        if (wait > 0) postDelayed(look, wait + 20);
    }

    private void darken(boolean next) {
        dark = next;
        touch.dark(next);
        sync();
        if (fading != null) fading.cancel();
        fading = ValueAnimator.ofFloat(night, next ? 1 : 0);
        fading.setDuration(next ? 2000 : 700);
        fading.addUpdateListener(step -> {
            night = (Float) step.getAnimatedValue();
            postInvalidateOnAnimation();
        });
        fading.start();
        invalidate();
    }

    /** Puts the window away a moment after the door has closed, or when nobody has touched it for a while. */
    private void tidy() {
        removeCallbacks(tidy);
        if (!window) return;
        long now = System.currentTimeMillis(), quiet = now - windowUsed;
        Controls.Door door = about(hud);
        if (door.state.isEmpty() || !door.moving(now) && quiet > (door.shut() ? 3_500 : 30_000)) closeWindow();
        else postDelayed(tidy, 1000);
        invalidate();
    }

    private void closeWindow() {
        window = false;
        pressed = false;
        removeCallbacks(tidy);
        invalidate();
    }

    private void letGo(float velocity) { if (dragging) glide(0, velocity); }

    /** The slide waiting on one side of the photo on screen, or null. */
    private Stage.Layer neighbor(int side) {
        if (side == 0 || scene == null || scene.current == null || around.center == null || around.center.slide != scene.current.slide) return null;
        return side > 0 ? around.after : around.before;
    }

    /** Moves the photo the rest of the way: to the neighbor on that side, or back to its place for 0. */
    private void glide(int side, float velocity) {
        dragging = false;
        Stage.Layer to = neighbor(side);
        if (side != 0 && to == null) touch.turn(side);
        settlingTo = to == null ? 0 : side;
        float target = -settlingTo * (getWidth() + gap());
        ValueAnimator animator = ValueAnimator.ofFloat(drag, target);
        animator.setDuration(Swipe.settle(target - drag, velocity));
        animator.setInterpolator(new DecelerateInterpolator(1.6f));
        animator.addUpdateListener(step -> {
            drag = (Float) step.getAnimatedValue();
            placeVideo();
            postInvalidateOnAnimation();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator done) {
                if (settling != animator) return;
                settling = null;
                drag = 0;
                if (settlingTo != 0) {
                    // Show it at once. The worker follows and brings the next neighbors.
                    scene = Stage.Scene.slide(null, to, 0, 0, scene.focus);
                    Stage.Around next = around.from(to.slide);
                    around = next == null ? Stage.Around.NONE : next;
                    waiting = null;
                    turns++;
                    touch.turned(to);
                } else {
                    if (waiting != null) scene = waiting;
                    waiting = null;
                    if (side == 0) touch.release();
                }
                sync();
                invalidate();
            }
        });
        settling = animator;
        animator.start();
    }

    /** The space between two photos on the move. */
    private float gap() { return Math.min(getWidth(), getHeight()) / 50f; }

    @Override
    public void show(Stage.Scene next) {
        post(() -> {
            failed = false;
            if (turns > 0) return;
            if (dragging || settling != null) waiting = next;
            else scene = next;
            sync();
            invalidate();
        });
    }

    @Override
    public void around(Stage.Around next) {
        post(() -> {
            // The finger may be further along than the worker knows.
            Stage.Around here = scene == null || scene.current == null ? next : next.from(scene.current.slide);
            if (here != null) around = here;
            invalidate();
        });
    }

    @Override
    public void followed() {
        post(() -> turns = Math.max(0, turns - 1));
    }

    @Override
    public void hud(Stage.Hud next) {
        post(() -> {
            // The window stays a moment longer, so that the closed door is seen.
            if (window && about(next).shut() && !about(hud).shut()) windowUsed = System.currentTimeMillis();
            hud = next;
            listen();
            if (listening) look();
            if (window) tidy();
            invalidate();
        });
    }

    @Override
    public void light(float lux) {
        post(() -> {
            dusk.reading(lux);
            look();
        });
    }

    @Override
    public void refresh() {
        post(() -> {
            sync();
            invalidate();
        });
    }

    /** The slide whose video is moving on screen, or null. */
    private Deck.Slide playing() {
        Stage.Scene current = scene;
        return player != null && current != null && current.current != null && player.showing(current.current.slide) ? current.current.slide : null;
    }

    /** Starts the video of the slide on screen once it has faded in, and stops one that has faded out. */
    private void sync() {
        removeCallbacks(sync);
        if (player == null || dragging || settling != null) return;
        Stage.Scene now = scene;
        if (now == null || now.current == null || getWindowToken() == null) {
            player.stop();
            return;
        }
        if (dark) {
            player.stop();
            return;
        }
        long left = now.previous == null ? 0 : now.fadeStart + now.fadeMs - System.currentTimeMillis();
        if (left > 0) {
            if (!player.showing(now.previous.slide)) player.stop();
            postDelayed(sync, left + 20);
            return;
        }
        File video = stage.video(now.current.slide);
        // A saved video that makes way for others can go on playing.
        if (video != null) player.play(now.current.slide, video);
        else if (!player.showing(now.current.slide)) player.stop();
        player.loud(stage.loud(now.current.slide));
        placeVideo();
    }

    /** Keeps the moving picture exactly where the still one would be, also under a finger. */
    private void placeVideo() {
        Stage.Scene now = scene;
        if (player == null || !player.busy() || now == null || now.current == null || getWidth() == 0) return;
        Stage.Layer layer = now.previous != null && player.showing(now.previous.slide) ? now.previous : now.current;
        if (layer.second != null) return;
        place(layer.first.width, layer.first.height, layer.first.fill, now.focus, 0, 0, getWidth(), getHeight());
        rect.offset(drag, 0);
        player.place(rect);
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        stage.resized(width, height);
        post(this::placeVideo);
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        visible = visibility == VISIBLE;
        listen();
        if (player != null) player.visible(visible);
        if (visible) post(sync);
        if (visible) invalidate();
        else removeCallbacks(minute);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        visible = false;
        listen();
        closeWindow();
        if (fading != null) fading.cancel();
        if (dark) {
            dark = false;
            touch.dark(false);
        }
        night = 0;
        removeCallbacks(sync);
        if (player != null) player.stop();
        if (settling != null) settling.end();
        if (dragging) {
            dragging = false;
            drag = 0;
            touch.release();
        }
        removeCallbacks(minute);
    }

    /** Kiosk Satellite turns off a plugin whose view throws, so a failure shows black instead and is logged once. */
    @Override
    protected void onDraw(Canvas canvas) {
        try {
            draw(canvas, getWidth(), getHeight());
        } catch (RuntimeException failure) {
            canvas.drawColor(Color.BLACK);
            if (!failed) {
                failed = true;
                android.util.Log.w("KioskPhotoFrame", "Could not draw the slide", failure);
            }
        }
    }

    private void draw(Canvas canvas, int width, int height) {
        // In full darkness the photos are not even drawn.
        if (night < 1) slides(canvas, width, height);
        if (width == 0 || height == 0) return;
        pen.canvas = canvas;
        long now = System.currentTimeMillis();
        TimeZone zone = TimeZone.getDefault();
        if (night > 0) badge = Overlay.night(pen, width, height, now, zone, hud.clock, hud.readings, hud.action() != null, hud.night.level, night);
        if (window) {
            Controls.door(pen, width, height, about(hud), heading, now);
            if (night > 0) pen.pill(0, 0, width, height, 0, (int) (0x99 * night) << 24);
            if (visible && !aboutLock && hud.door.moving(now)) postInvalidateOnAnimation();
        }
        removeCallbacks(minute);
        if (visible && (hud.clock != 0 || night > 0)) postDelayed(minute, Overlay.untilNextMinute(now, zone) + 50);
        pen.canvas = null;
    }

    private void slides(Canvas canvas, int width, int height) {
        Stage.Scene current = scene;
        Stage.Layer moving = current == null || player == null || width == 0 || height == 0 ? null
            : current.current != null && player.showing(current.current.slide) ? current.current
            : current.previous != null && player.showing(current.previous.slide) && System.currentTimeMillis() - current.fadeStart < current.fadeMs ? current.previous : null;
        if (moving == null) canvas.drawColor(Color.BLACK);
        else {
            // Black everywhere except over the video, which plays behind this view.
            place(moving.first.width, moving.first.height, moving.first.fill, current.focus, 0, 0, width, height);
            rect.offset(drag, 0);
            still.set(rect);
            if (still.intersect(drag, 0, drag + width, height)) {
                canvas.save();
                clear(canvas, still);
                canvas.drawColor(Color.BLACK);
                canvas.restore();
            } else canvas.drawColor(Color.BLACK);
        }
        if (current == null || width == 0 || height == 0) return;
        pen.canvas = canvas;
        long now = System.currentTimeMillis();
        TimeZone zone = TimeZone.getDefault();
        if (current.current == null) {
            message(current.message, width, height);
        } else if (drag != 0) {
            Stage.Layer beside = neighbor(Swipe.side(drag));
            moved(canvas, current.current, drag, current.focus, width, height);
            float beyond = drag + Swipe.side(drag) * (width + gap());
            if (beside != null) moved(canvas, beside, beyond, current.focus, width, height);
            Overlay.shade(pen, width, height);
            captions(canvas, current.current, drag, width, height);
            if (beside != null) captions(canvas, beside, beyond, width, height);
        } else {
            double shown = current.previous == null || current.fadeMs <= 0 ? 1
                : Math.max(0, Math.min(1, (now - current.fadeStart) / (double) current.fadeMs));
            if (shown < 1) layer(canvas, current.previous, 255, current.focus, width, height);
            layer(canvas, current.current, (int) Math.round(255 * shown), current.focus, width, height);
            Overlay.shade(pen, width, height);
            if (shown < 1) {
                Overlay.captions(pen, width, height, current.previous.captions, (int) Math.round(255 * (1 - shown)));
                if (visible) postInvalidateOnAnimation();
            }
            Overlay.captions(pen, width, height, current.current.captions, (int) Math.round(255 * shown));
        }
        float free = width;
        if (hud.song != null && current.current != null) {
            free = Overlay.captionsLeft(pen, width, height, current.current.captions);
            if (current.previous != null && now - current.fadeStart < current.fadeMs) free = Math.min(free, Overlay.captionsLeft(pen, width, height, current.previous.captions));
        }
        badge = Overlay.clock(pen, width, height, now, zone, hud.clock, hud.readings, hud.action() != null, hud.song, free);
        Deck.Slide playing = playing();
        if (playing != null && drag == 0) Controls.sound(pen, width, height, stage.loud(playing), stage.volume());
        pen.canvas = null;
    }

    /** Leaves out an area from what is drawn next. */
    @SuppressWarnings("deprecation")
    private static void clear(Canvas canvas, RectF area) {
        if (Build.VERSION.SDK_INT >= 26) canvas.clipOutRect(area);
        else canvas.clipRect(area, Region.Op.DIFFERENCE);
    }

    private void moved(Canvas canvas, Stage.Layer layer, float by, int focus, int width, int height) {
        canvas.save();
        canvas.translate(by, 0);
        layer(canvas, layer, 255, focus, width, height);
        canvas.restore();
    }

    /** The date and place belong to the photo, so they move along with it while the clock stays. */
    private void captions(Canvas canvas, Stage.Layer layer, float by, int width, int height) {
        canvas.save();
        canvas.translate(by, 0);
        Overlay.captions(pen, width, height, layer.captions, 255);
        canvas.restore();
    }

    private void message(String text, int width, int height) {
        float unit = Math.min(width, height) / 100f, size = 3.4f * unit;
        List<String> lines = Lines.wrap(text, width * 0.8f, part -> pen.measure(part, size, false));
        float baseline = height * 0.42f - (lines.size() - 1) * size * 0.7f;
        for (String line : lines) {
            pen.text(line, (width - pen.measure(line, size, false)) / 2, baseline, size, false, 0xFFDDDDDD, 0);
            baseline += size * 1.4f;
        }
    }

    private void layer(Canvas canvas, Stage.Layer layer, int alpha, int focus, int width, int height) {
        if (alpha <= 0) return;
        if (layer.second == null) {
            boolean hollow = player != null && player.showing(layer.slide);
            if (hollow) {
                place(layer.first.width, layer.first.height, layer.first.fill, focus, 0, 0, width, height);
                still.set(rect);
                canvas.save();
                clear(canvas, still);
            }
            picture(canvas, layer.first, alpha, focus, 0, 0, width, height);
            if (hollow) canvas.restore();
            return;
        }
        // Two photos, each filling its half, with a thin white line between them.
        float gap = Math.max(2f, Math.min(width, height) / 130f);
        fillPaint.setColor(Color.WHITE);
        fillPaint.setAlpha(alpha);
        if (layer.stacked) {
            float half = (height - gap) / 2f;
            picture(canvas, layer.first, alpha, focus, 0, 0, width, half);
            picture(canvas, layer.second, alpha, focus, 0, height - half, width, half);
            canvas.drawRect(0, half, width, height - half, fillPaint);
        } else {
            float half = (width - gap) / 2f;
            picture(canvas, layer.first, alpha, focus, 0, 0, half, height);
            picture(canvas, layer.second, alpha, focus, width - half, 0, half, height);
            canvas.drawRect(half, 0, width - half, height, fillPaint);
        }
    }

    private void picture(Canvas canvas, Stage.Picture picture, int alpha, int focus, float left, float top, float w, float h) {
        if (picture.bitmap == null) return;
        canvas.save();
        canvas.clipRect(left, top, left + w, top + h);
        if (!picture.fill && picture.blurred != null) {
            place(picture.blurred.getWidth(), picture.blurred.getHeight(), true, 50, left, top, w, h);
            canvas.save();
            // Enlarged a fifth so its soft edges stay out of view.
            canvas.scale(1.2f, 1.2f, left + w / 2f, top + h / 2f);
            blurPaint.setAlpha(alpha);
            canvas.drawBitmap(picture.blurred, null, rect, blurPaint);
            canvas.restore();
        }
        place(picture.width, picture.height, picture.fill, focus, left, top, w, h);
        photoPaint.setAlpha(alpha);
        canvas.drawBitmap(picture.bitmap, null, rect, photoPaint);
        canvas.restore();
    }

    /** Sets rect to cover the area, cropped around the focus, or to fit within it. */
    private void place(int photoWidth, int photoHeight, boolean cover, int focus, float left, float top, float w, float h) {
        float across = w / photoWidth, down = h / photoHeight, scale = cover ? Math.max(across, down) : Math.min(across, down);
        float width = photoWidth * scale, height = photoHeight * scale;
        float x = left + (w - width) / 2, y = top + (h - height) * (cover ? focus / 100f : 0.5f);
        rect.set(x, y, x + width, y + height);
    }

    /** Draws the overlay with Android's own graphics. */
    private static final class CanvasPen implements Pen {
        private final Paint regular = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        private final Paint medium = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint shadePaint = new Paint();
        private final Path path = new Path();
        private float shadeTop = -1, shadeBottom;
        private final Paint coverPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Matrix placed = new Matrix();
        private Bitmap shaded;
        private BitmapShader coverShader;
        Canvas canvas;

        CanvasPen(Typeface regularFace, Typeface mediumFace) {
            regular.setTypeface(regularFace);
            medium.setTypeface(mediumFace);
            ink.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override public float measure(String text, float size, boolean bold) {
            Paint paint = bold ? medium : regular;
            paint.setTextSize(size);
            return paint.measureText(text);
        }

        @Override public void text(String text, float x, float baseline, float size, boolean bold, int argb, float shadow) {
            Paint paint = bold ? medium : regular;
            paint.setTextSize(size);
            paint.setColor(argb);
            if (shadow > 0) paint.setShadowLayer(shadow, 0, shadow * 0.15f, (argb >>> 24) * 0x99 / 255 << 24);
            else paint.clearShadowLayer();
            canvas.drawText(text, x, baseline, paint);
        }

        @Override public void circle(float x, float y, float radius, int argb) {
            ink.setStyle(Paint.Style.FILL);
            ink.setColor(argb);
            canvas.drawCircle(x, y, radius, ink);
        }

        @Override public void pill(float left, float top, float right, float bottom, float radius, int argb) {
            ink.setStyle(Paint.Style.FILL);
            ink.setColor(argb);
            canvas.drawRoundRect(left, top, right, bottom, radius, radius, ink);
        }

        @Override public void line(float x1, float y1, float x2, float y2, float width, int argb) {
            ink.setStyle(Paint.Style.STROKE);
            ink.setStrokeWidth(width);
            ink.setColor(argb);
            canvas.drawLine(x1, y1, x2, y2, ink);
        }

        @Override public void shape(float[] points, int argb) {
            path.reset();
            path.moveTo(points[0], points[1]);
            for (int i = 2; i < points.length; i += 2) path.lineTo(points[i], points[i + 1]);
            path.close();
            ink.setStyle(Paint.Style.FILL);
            ink.setColor(argb);
            canvas.drawPath(path, ink);
        }

        @Override public void cover(Object picture, float left, float top, float size, float radius) {
            Bitmap bitmap = (Bitmap) picture;
            if (coverShader == null || shaded != bitmap) {
                shaded = bitmap;
                coverShader = new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            }
            // The middle of a picture that is not square.
            float scale = size / Math.min(bitmap.getWidth(), bitmap.getHeight());
            placed.setScale(scale, scale);
            placed.postTranslate(left + (size - bitmap.getWidth() * scale) / 2, top + (size - bitmap.getHeight() * scale) / 2);
            coverShader.setLocalMatrix(placed);
            coverPaint.setShader(coverShader);
            canvas.drawRoundRect(left, top, left + size, top + size, radius, radius, coverPaint);
        }

        @Override public void shade(float width, float top, float bottom, int argb) {
            if (top != shadeTop || bottom != shadeBottom) {
                shadeTop = top;
                shadeBottom = bottom;
                shadePaint.setShader(new LinearGradient(0, top, 0, bottom, argb & 0xFFFFFF, argb, Shader.TileMode.CLAMP));
            }
            canvas.drawRect(0, top, width, bottom, shadePaint);
        }
    }

    /** Builds a view each time the screensaver shows. */
    static final class Factory implements OverlayFactory {
        final Stage stage;
        private final Typeface regular;
        private final Typeface medium;
        final Touch touch;

        /** The typefaces may be null, which uses Kiosk Satellite's own. */
        Factory(Stage stage, Typeface regular, Typeface medium, Touch touch) {
            this.stage = stage;
            this.regular = regular;
            this.medium = medium;
            this.touch = touch;
        }

        @Override public View create(Context context, KsTheme theme) {
            touch.metered(metered(context));
            SlideView view = new SlideView(context, stage, regular != null ? regular : theme.typeface(400),
                medium != null ? medium : theme.typeface(500), touch);
            FrameLayout frame = new FrameLayout(context);
            TextureView texture = new TextureView(context);
            view.player = new VideoPlayer(texture, new VideoPlayer.Listener() {
                @Override public void playing(Deck.Slide slide, long lengthMs) {
                    touch.playing(slide, lengthMs);
                    view.placeVideo();
                    view.invalidate();
                }

                @Override public void stopped(Deck.Slide slide) {
                    if (stage.loud(slide)) touch.sound(null);
                    view.invalidate();
                }

                @Override public void failed(Deck.Slide slide, String why) { touch.failed(slide, why); }
            });
            frame.addView(texture, new FrameLayout.LayoutParams(1, 1));
            frame.addView(view, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            stage.attach(view);
            return frame;
        }

        /** Whether the connection is paid by the megabyte, as a phone's usually is away from home. */
        private static boolean metered(Context context) {
            try {
                ConnectivityManager network = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
                return network != null && network.isActiveNetworkMetered();
            } catch (RuntimeException unknown) {
                return false;
            }
        }

        @Override public void onDestroy(View view) {
            View slides = view instanceof FrameLayout ? ((FrameLayout) view).getChildAt(1) : null;
            if (!(slides instanceof SlideView)) return;
            stage.detach((SlideView) slides);
            ((SlideView) slides).player.stop();
        }
    }
}

// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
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

        /** The finger let go without turning. */
        void release();

        /** The view turned to this slide by itself and shows it already. */
        void turned(Stage.Layer to);

        /** Swiped towards a slide that is not ready: show it, without a fade, once it is. */
        void turn(int side);

        void close();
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
                if (!pressed) return true;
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
                    touch.close();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (pressed) letGo(0);
                pressed = false;
                return true;
            default: return true;
        }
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
            postInvalidateOnAnimation();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator done) {
                if (settling != animator) return;
                settling = null;
                drag = 0;
                if (settlingTo != 0) {
                    // Show it at once. The worker follows and brings the next neighbors.
                    Stage.Layer from = scene.current;
                    scene = Stage.Scene.slide(null, to, 0, 0, scene.focus);
                    around = settlingTo > 0 ? new Stage.Around(to, from, null) : new Stage.Around(to, null, from);
                    waiting = null;
                    touch.turned(to);
                } else {
                    if (waiting != null) scene = waiting;
                    waiting = null;
                    if (side == 0) touch.release();
                }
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
            if (dragging || settling != null) waiting = next;
            else scene = next;
            invalidate();
        });
    }

    @Override
    public void around(Stage.Around next) {
        post(() -> {
            around = next;
            invalidate();
        });
    }

    @Override
    public void hud(Stage.Hud next) {
        post(() -> {
            hud = next;
            invalidate();
        });
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        stage.resized(width, height);
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        visible = visibility == VISIBLE;
        if (visible) invalidate();
        else removeCallbacks(minute);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        visible = false;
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
        canvas.drawColor(Color.BLACK);
        Stage.Scene current = scene;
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
        Overlay.clock(pen, width, height, now, zone, hud.clock, hud.readings);
        removeCallbacks(minute);
        if (visible && hud.clock != 0) postDelayed(minute, Overlay.untilNextMinute(now, zone) + 50);
        pen.canvas = null;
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
            picture(canvas, layer.first, alpha, focus, 0, 0, width, height);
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
            SlideView view = new SlideView(context, stage, regular != null ? regular : theme.typeface(400),
                medium != null ? medium : theme.typeface(500), touch);
            stage.attach(view);
            return view;
        }

        @Override public void onDestroy(View view) {
            if (view instanceof SlideView) stage.detach((SlideView) view);
        }
    }
}

// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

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
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import java.util.List;
import java.util.TimeZone;
import me.jxl.kiosk.plugins.KsTheme;
import me.jxl.kiosk.plugins.OverlayFactory;

/** Draws the scenes: photos filling the screen or half of it, crossfading, with the clock and captions on top. */
@SuppressLint("ViewConstructor")
final class SlideView extends View implements Stage.Display {
    /** What touching the photos does. Called on the main thread. */
    interface Touch {
        void next();

        void previous();

        void close();
    }

    private final Paint photoPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint blurPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint fillPaint = new Paint();
    private final RectF rect = new RectF();
    private final CanvasPen pen;
    private final Stage stage;
    private final GestureDetector gestures;
    private Stage.Scene scene;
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
        final float distance = 56 * context.getResources().getDisplayMetrics().density;
        gestures = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent event) { return true; }

            @Override public boolean onSingleTapUp(MotionEvent event) {
                touch.close();
                return true;
            }

            @Override public boolean onFling(MotionEvent from, MotionEvent to, float velocityX, float velocityY) {
                if (from == null || to == null) return false;
                float dx = to.getX() - from.getX(), dy = to.getY() - from.getY();
                if (Math.abs(dx) < distance || Math.abs(dx) < Math.abs(dy) * 1.5f) return false;
                if (dx < 0) touch.next(); else touch.previous();
                return true;
            }
        });
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) { return gestures.onTouchEvent(event); }

    @Override
    public void show(Stage.Scene next) {
        post(() -> {
            scene = next;
            failed = false;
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
        private final Touch touch;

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

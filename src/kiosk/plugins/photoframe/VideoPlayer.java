// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.view.Surface;
import android.view.TextureView;
import android.widget.FrameLayout;
import java.io.File;
import java.io.IOException;

/**
 * Plays one slide's video behind the slide view, which leaves a hole over it. Always starts silent. Until its first
 * frame is there, and whenever nothing plays, the view shows the still picture instead. Main thread only.
 */
final class VideoPlayer implements TextureView.SurfaceTextureListener {
    /** Told when a video starts or stops showing. */
    interface Listener {
        void playing(Deck.Slide slide, long lengthMs);

        void stopped(Deck.Slide slide);

        void failed(Deck.Slide slide, String why);
    }

    private final TextureView texture;
    private final Listener listener;
    private Surface surface;
    private MediaPlayer player;
    private Deck.Slide slide;
    private File file;
    private boolean prepared;
    private boolean rendering;
    private boolean visible = true;
    private boolean loud;

    VideoPlayer(TextureView texture, Listener listener) {
        this.texture = texture;
        this.listener = listener;
        texture.setSurfaceTextureListener(this);
    }

    /** Plays this slide's video from the start, over and over. Does nothing when it already does. */
    void play(Deck.Slide next, File video) {
        if (next == slide && player != null) return;
        stop();
        slide = next;
        file = video;
        open();
    }

    boolean showing(Deck.Slide one) { return rendering && one == slide; }

    boolean busy() { return slide != null; }

    /** How much of this round is left, in milliseconds. */
    long left() {
        try {
            return rendering ? Math.max(0, player.getDuration() - player.getCurrentPosition()) : 0;
        } catch (IllegalStateException closing) {
            return 0;
        }
    }

    /** Whether it can be heard from now on, and could not before. */
    boolean loud(boolean now) {
        if (now == loud) return false;
        loud = now;
        if (player != null) player.setVolume(loud ? 1 : 0, loud ? 1 : 0);
        return now;
    }

    /** Puts the picture exactly where the still one is drawn. */
    void place(RectF rect) {
        FrameLayout.LayoutParams now = (FrameLayout.LayoutParams) texture.getLayoutParams();
        int width = Math.max(1, Math.round(rect.width())), height = Math.max(1, Math.round(rect.height()));
        if (now.width != width || now.height != height) {
            now.width = width;
            now.height = height;
            texture.setLayoutParams(now);
        }
        texture.setTranslationX(rect.left);
        texture.setTranslationY(rect.top);
    }

    void visible(boolean now) {
        visible = now;
        if (player == null || !prepared) return;
        if (now) player.start();
        else player.pause();
    }

    void stop() {
        Deck.Slide was = slide;
        slide = null;
        file = null;
        loud = false;
        close();
        if (was != null) listener.stopped(was);
    }

    private void close() {
        prepared = false;
        rendering = false;
        MediaPlayer old = player;
        player = null;
        if (old != null) old.release();
    }

    private void open() {
        if (slide == null || surface == null || player != null) return;
        MediaPlayer next = new MediaPlayer();
        player = next;
        try {
            next.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build());
            next.setDataSource(file.getPath());
            next.setSurface(surface);
            next.setVolume(loud ? 1 : 0, loud ? 1 : 0);
            next.setLooping(true);
            next.setOnPreparedListener(ready -> {
                if (ready != player) return;
                prepared = true;
                if (visible) ready.start();
            });
            next.setOnInfoListener((source, what, extra) -> {
                if (source == player && what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START && !rendering) {
                    rendering = true;
                    listener.playing(slide, source.getDuration());
                }
                return false;
            });
            next.setOnErrorListener((source, what, extra) -> {
                if (source == player) fail(what + "/" + extra);
                return true;
            });
            next.prepareAsync();
        } catch (IOException | RuntimeException problem) {
            fail(problem.toString());
        }
    }

    private void fail(String why) {
        Deck.Slide was = slide;
        stop();
        if (was != null) listener.failed(was, why);
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture available, int width, int height) {
        surface = new Surface(available);
        open();
    }

    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture destroyed) {
        close();
        if (surface != null) surface.release();
        surface = null;
        return true;
    }

    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture changed, int width, int height) {}

    @Override public void onSurfaceTextureUpdated(SurfaceTexture updated) {}
}

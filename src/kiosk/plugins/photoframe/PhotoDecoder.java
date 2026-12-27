// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import java.io.ByteArrayInputStream;
import java.io.IOException;

/** Decodes photos on the worker thread, at a reduced sample size so large ones fit in memory. */
final class PhotoDecoder implements Stage.Decoder {
    /** The longer side of the blurred copy, before it is enlarged to fill the screen. */
    private static final int SOFT_SIDE = 128;

    @Override
    public Stage.Picture decode(byte[] image, int maxWidth, int maxHeight, boolean fill) throws IOException {
        try {
            Bitmap bitmap = upright(image, maxWidth, maxHeight);
            int width = bitmap.getWidth(), height = bitmap.getHeight();
            Bitmap blurred = null;
            if (!fill) blurred = soft(bitmap);
            return new Stage.Picture(bitmap, blurred, width, height, fill, look(bitmap));
        } catch (OutOfMemoryError tooLarge) {
            throw new IOException("Not enough memory to show that photo");
        }
    }

    /** A small copy, halved step by step and blurred so well that no edge is left to turn into blocks when enlarged. */
    private static Bitmap soft(Bitmap bitmap) {
        double scale = Math.min(1, (double) SOFT_SIDE / Math.max(bitmap.getWidth(), bitmap.getHeight()));
        int width = Math.max(1, (int) Math.round(bitmap.getWidth() * scale)), height = Math.max(1, (int) Math.round(bitmap.getHeight() * scale));
        Bitmap small = bitmap;
        while (true) {
            Bitmap next = Bitmap.createScaledBitmap(small, Math.max(width, small.getWidth() / 2), Math.max(height, small.getHeight() / 2), true);
            boolean done = next.getWidth() == width && next.getHeight() == height;
            if (small != bitmap && small != next) small.recycle();
            small = next;
            if (done) break;
        }
        int[] pixels = new int[width * height];
        small.getPixels(pixels, 0, width, 0, 0, width, height);
        if (small != bitmap) small.recycle();
        Blur.soften(pixels, width, height, Math.max(1, Math.max(width, height) / 24));
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888);
    }

    /** A tiny gray copy, halved step by step so that every pixel counts. */
    private static byte[] look(Bitmap bitmap) {
        Bitmap small = bitmap;
        while (true) {
            int width = Math.max(Looks.SIDE, small.getWidth() / 2), height = Math.max(Looks.SIDE, small.getHeight() / 2);
            if (width < Looks.SIDE * 2) width = Looks.SIDE;
            if (height < Looks.SIDE * 2) height = Looks.SIDE;
            if (width == small.getWidth() && height == small.getHeight()) break;
            Bitmap next = Bitmap.createScaledBitmap(small, width, height, true);
            if (small != bitmap && small != next) small.recycle();
            small = next;
        }
        int[] pixels = new int[Looks.SIDE * Looks.SIDE];
        small.getPixels(pixels, 0, Looks.SIDE, 0, 0, Looks.SIDE, Looks.SIDE);
        if (small != bitmap) small.recycle();
        byte[] look = new byte[pixels.length];
        for (int i = 0; i < look.length; i++) {
            int p = pixels[i];
            look[i] = (byte) (((p >> 16 & 255) * 77 + (p >> 8 & 255) * 151 + (p & 255) * 28) >> 8);
        }
        return look;
    }

    /** The photo upright, fitted within maxWidth x maxHeight and never enlarged. */
    private static Bitmap upright(byte[] image, int maxWidth, int maxHeight) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(image, 0, image.length, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw new IOException("Could not read the photo");
        int degrees = rotation(image);
        boolean turned = degrees == 90 || degrees == 270;
        int width = turned ? bounds.outHeight : bounds.outWidth, height = turned ? bounds.outWidth : bounds.outHeight;
        double scale = Math.min(1, Math.min((double) maxWidth / width, (double) maxHeight / height));
        int targetWidth = Math.max(1, (int) Math.round(width * scale)), targetHeight = Math.max(1, (int) Math.round(height * scale));
        // Halve while the decoded photo stays at least as large as the target, so quality survives the final scale.
        int sample = 1;
        while (width / (sample * 2) >= targetWidth && height / (sample * 2) >= targetHeight) sample *= 2;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        Bitmap decoded = BitmapFactory.decodeByteArray(image, 0, image.length, options);
        if (decoded == null) throw new IOException("Could not read the photo");
        float factor = (float) targetWidth / (turned ? decoded.getHeight() : decoded.getWidth());
        if (degrees == 0 && Math.abs(factor - 1) < 0.001f) return decoded;
        Matrix matrix = new Matrix();
        matrix.postScale(factor, factor);
        if (degrees != 0) matrix.postRotate(degrees);
        Bitmap result = Bitmap.createBitmap(decoded, 0, 0, decoded.getWidth(), decoded.getHeight(), matrix, true);
        if (result != decoded) decoded.recycle();
        return result;
    }

    /** Clockwise rotation from the photo's EXIF orientation. */
    private static int rotation(byte[] image) {
        try {
            switch (new ExifInterface(new ByteArrayInputStream(image))
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                case ExifInterface.ORIENTATION_ROTATE_90:
                case ExifInterface.ORIENTATION_TRANSPOSE: return 90;
                case ExifInterface.ORIENTATION_ROTATE_180:
                case ExifInterface.ORIENTATION_FLIP_VERTICAL: return 180;
                case ExifInterface.ORIENTATION_ROTATE_270:
                case ExifInterface.ORIENTATION_TRANSVERSE: return 270;
                default: return 0;
            }
        } catch (IOException | RuntimeException unreadable) {
            return 0;
        }
    }
}

// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

import java.awt.*;
import java.awt.geom.*;
import java.awt.image.*;
import java.io.File;

/** Draws the overlay with the desktop's own graphics, to check the look without a device. */
final class AwtPen implements Pen {
    private final Graphics2D g;
    private final BufferedImage image;
    private final Font regular, medium;

    AwtPen(BufferedImage image, File assets) throws Exception {
        this.image = image;
        g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        regular = Font.createFont(Font.TRUETYPE_FONT, new File(assets, "regular.ttf"));
        medium = Font.createFont(Font.TRUETYPE_FONT, new File(assets, "medium.ttf"));
    }
    private Font font(float size, boolean bold) { return (bold ? medium : regular).deriveFont(size); }
    public float measure(String t, float size, boolean bold) { return (float) font(size, bold).getStringBounds(t, g.getFontRenderContext()).getWidth(); }
    public void text(String t, float x, float y, float size, boolean bold, int argb, float shadow) {
        Shape s = font(size, bold).createGlyphVector(g.getFontRenderContext(), t).getOutline(x, y);
        if (shadow > 0) for (int i = 5; i > 0; i--) {
            g.setColor(new Color(0, 0, 0, 14 * (argb >>> 24) / 255));
            g.setStroke(new BasicStroke(shadow * i / 2.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(s);
        }
        g.setColor(new Color(argb, true));
        g.fill(s);
    }
    public void circle(float x, float y, float r, int argb) { g.setColor(new Color(argb, true)); g.fill(new Ellipse2D.Float(x - r, y - r, r * 2, r * 2)); }
    public void pill(float l, float t, float r, float b, float radius, int argb) { g.setColor(new Color(argb, true)); g.fill(new RoundRectangle2D.Float(l, t, r - l, b - t, radius * 2, radius * 2)); }
    public void line(float x1, float y1, float x2, float y2, float w, int argb) {
        g.setColor(new Color(argb, true));
        g.setStroke(new BasicStroke(w, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(new Line2D.Float(x1, y1, x2, y2));
    }
    public void shape(float[] p, int argb) {
        Path2D path = new Path2D.Float();
        path.moveTo(p[0], p[1]);
        for (int i = 2; i < p.length; i += 2) path.lineTo(p[i], p[i + 1]);
        path.closePath();
        g.setColor(new Color(argb, true));
        g.fill(path);
    }
    public void cover(Object picture, float left, float top, float size, float radius) {
        Shape before = g.getClip();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.clip(new RoundRectangle2D.Float(left, top, size, size, radius * 2, radius * 2));
        g.drawImage((BufferedImage) picture, Math.round(left), Math.round(top), Math.round(size), Math.round(size), null);
        g.setClip(before);
    }
    public void shade(float w, float top, float bottom, int argb) {
        g.setPaint(new GradientPaint(0, top, new Color(argb & 0xFFFFFF, true), 0, bottom, new Color(argb, true)));
        g.fill(new Rectangle2D.Float(0, top, w, bottom - top));
    }
}

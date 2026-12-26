// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.*;
import javax.imageio.ImageIO;

/** Writes pictures of the overlay over plain colors: java kiosk.plugins.photoframe.Preview assets out */
public final class Preview {
    public static void main(String[] args) throws Exception {
        File assets = new File(args[0]), out = new File(args[1]);
        out.mkdirs();
        TimeZone zone = TimeZone.getTimeZone("America/Chicago");
        long now = 1798303200000L; // Sat Dec 26 2026, 10:40 in Chicago
        now += 0;
        frame(assets, new File(out, "pair.png"), 1280, 800, true, now, zone, new Readings("partlycloudy", 64, "Garage open", Readings.ALERT), Arrays.asList("Nov 10, 2026", "Dec 24, 2026, Houston"));
        frame(assets, new File(out, "quiet.png"), 1280, 800, false, now, zone, new Readings("sunny", 101, "", Readings.NOTE), Collections.singletonList("Jul 4, 1987, Phoenix"));
        frame(assets, new File(out, "phone.png"), 600, 1066, false, now + 3600000L * 2, zone, new Readings("lightning-rainy", 78, "Back door open", Readings.WARN), Collections.singletonList("Dec 24, 2026, Houston"));
        String e = Overlay.EVENT_LINE;
        Readings quiet = new Readings("rainy", 68, "", Readings.NOTE), badge = new Readings("rainy", 68, "Garage open", Readings.ALERT);
        frame(assets, new File(out, "event-pair.png"), 1280, 800, true, now, zone, quiet, Arrays.asList(e + "Ann and Bob's Wedding", "Ann and Bob \u00b7 Jun 7, 1980, Los Angeles", "Bob \u00b7 Jun 7, 1980, Los Angeles"));
        frame(assets, new File(out, "event-long.png"), 1280, 800, false, now, zone, badge, Arrays.asList(e + "Family Trip to the Beach", "Ann, Bob, Cat and 2 others \u00b7 Dec 23, 2026, South Queensferry"));
        frame(assets, new File(out, "event-phone.png"), 600, 1066, false, now, zone, badge, Arrays.asList(e + "Ann's College Graduation", "Ann, Bob, Cat and Dan \u00b7 May 12, 2006, Tucson"));
        String[] sky = {"sunny", "clear-night", "partlycloudy", "cloudy", "rainy", "pouring", "snowy", "snowy-rainy", "hail", "lightning", "lightning-rainy", "fog", "windy", "exceptional"};
        BufferedImage sheet = new BufferedImage(1120, 100, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = sheet.createGraphics(); g.setColor(new Color(0x5a7489)); g.fillRect(0, 0, 1120, 100);
        AwtPen pen = new AwtPen(sheet, assets);
        for (int i = 0; i < sky.length; i++) Sky.draw(pen, sky[i], i * 80 + 12, 22, 56);
        ImageIO.write(sheet, "png", new File(out, "sky.png"));
    }

    static void frame(File assets, File out, int w, int h, boolean pair, long now, TimeZone zone, Readings readings, java.util.List<String> captions) throws Exception {
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setPaint(new GradientPaint(0, 0, new Color(0xE9EDE6), 0, h, new Color(0x7D98A6)));
        g.fillRect(0, 0, w, h);
        if (pair) {
            g.setPaint(new GradientPaint(0, 0, new Color(0x3B332B), 0, h, new Color(0x6B6B6E)));
            g.fillRect(w / 2, 0, w / 2, h);
            g.setColor(Color.WHITE);
            g.fillRect(w / 2 - 3, 0, 6, h);
        }
        AwtPen pen = new AwtPen(image, assets);
        Overlay.shade(pen, w, h);
        Overlay.captions(pen, w, h, captions, 255);
        Overlay.clock(pen, w, h, now, zone, 12, readings);
        ImageIO.write(image, "png", out);
    }
}

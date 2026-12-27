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
        for (int[] size : new int[][] {{1280, 800}, {600, 1066}}) {
            night(assets, new File(out, "night-" + size[0] + ".png"), size, new Readings("sunny", 64, "Alarm on", Readings.GOOD), now - 21 * 60000L);
            night(assets, new File(out, "night-warn-" + size[0] + ".png"), size, new Readings("sunny", 64, "Kitchen door unlocked", Readings.WARN), now - 21 * 60000L);
            night(assets, new File(out, "night-alert-" + size[0] + ".png"), size, new Readings("sunny", 64, "Garage open", Readings.ALERT), now - 21 * 60000L);
        }
        for (int[] size : new int[][] {{1280, 800}, {600, 1066}}) {
            String shape = size[0] > size[1] ? "wide" : "tall";
            window(assets, new File(out, "lock-open-" + shape + ".png"), size, new Controls.Door("unlocked", 0, false, true), 1000);
            window(assets, new File(out, "lock-shut-" + shape + ".png"), size, new Controls.Door("locked", 0, false, true), 1000);
            window(assets, new File(out, "door-open-" + shape + ".png"), size, new Controls.Door("open", 0, false), 1000);
            window(assets, new File(out, "door-closing-" + shape + ".png"), size, new Controls.Door("open", 1000, false), 7500);
            window(assets, new File(out, "door-closed-" + shape + ".png"), size, new Controls.Door("closed", 0, false), 7500);
        }
        String[] sky = {"sunny", "clear-night", "partlycloudy", "cloudy", "rainy", "pouring", "snowy", "snowy-rainy", "hail", "lightning", "lightning-rainy", "fog", "windy", "exceptional"};
        BufferedImage sheet = new BufferedImage(1120, 100, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = sheet.createGraphics(); g.setColor(new Color(0x5a7489)); g.fillRect(0, 0, 1120, 100);
        AwtPen pen = new AwtPen(sheet, assets);
        for (int i = 0; i < sky.length; i++) Sky.draw(pen, sky[i], i * 80 + 12, 22, 56);
        ImageIO.write(sheet, "png", new File(out, "sky.png"));
        songs(assets, out);
    }

    /** What is playing, with and without a notice, a long title, no cover, and an upright screen. */
    static void songs(File assets, File out) throws Exception {
        BufferedImage cover = new BufferedImage(200, 200, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = cover.createGraphics();
        g.setPaint(new GradientPaint(0, 0, new Color(0x7B3FA0), 200, 200, new Color(0xE8862E))); g.fillRect(0, 0, 200, 200);
        g.setColor(new Color(0xFFE08A)); g.fillOval(60, 60, 80, 80);
        TimeZone zone = TimeZone.getTimeZone("America/Chicago");
        long now = 1798383600000L;
        Readings calm = new Readings("sunny", 64, "", ""), open = new Readings("sunny", 64, "Kitchen door unlocked", Readings.WARN);
        Song song = new Song("Evening Garden", "The Paper Lanterns", "", true, cover);
        Song longer = new Song("A Very Long Song Title That Goes On And On (Live at the Theater, Remastered)", "First Singer, Second Singer, Third Singer & The Orchestra", "", false, null);
        java.util.List<String> place = java.util.Arrays.asList("Beach trip", "Dec 24, 2026, San Juan Capistrano");
        frame(assets, new File(out, "song.png"), 1280, 800, false, now, zone, calm, place, song);
        frame(assets, new File(out, "song-notice.png"), 1280, 800, false, now, zone, open, place, song);
        frame(assets, new File(out, "song-long.png"), 1280, 800, false, now, zone, open, place, longer);
        frame(assets, new File(out, "song-upright.png"), 800, 1280, false, now, zone, open, place, song);
        frame(assets, new File(out, "song-upright-long.png"), 1080, 2340, false, now, zone, calm, place, longer);
    }

    static void night(File assets, File out, int[] size, Readings readings, long now) throws Exception {
        BufferedImage image = new BufferedImage(size[0], size[1], BufferedImage.TYPE_INT_RGB);
        Overlay.night(new AwtPen(image, assets), size[0], size[1], now, TimeZone.getTimeZone("America/Chicago"), 12, readings, !readings.level.equals(Readings.GOOD), 0.4f, 1);
        ImageIO.write(image, "png", out);
    }

    static void window(File assets, File out, int[] size, Controls.Door door, long now) throws Exception {
        frame(assets, out, size[0], size[1], false, 1798303200000L, TimeZone.getTimeZone("America/Chicago"), door.lock ? new Readings("sunny", 64, "Kitchen door unlocked", Readings.WARN) : new Readings("sunny", 64, "Garage open", Readings.ALERT), Collections.singletonList("Dec 24, 2026, Houston"));
        BufferedImage image = ImageIO.read(out);
        AwtPen pen = new AwtPen(image, assets);
        Controls.sound(pen, size[0], size[1], !door.shut(), 20);
        Controls.door(pen, size[0], size[1], door, door.lock ? "Kitchen door" : "Garage door", now);
        ImageIO.write(image, "png", out);
    }

    static void frame(File assets, File out, int w, int h, boolean pair, long now, TimeZone zone, Readings readings, java.util.List<String> captions) throws Exception { frame(assets, out, w, h, pair, now, zone, readings, captions, null); }

    static void frame(File assets, File out, int w, int h, boolean pair, long now, TimeZone zone, Readings readings, java.util.List<String> captions, Song song) throws Exception {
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
        Overlay.clock(pen, w, h, now, zone, 12, readings, readings.status.startsWith("Garage") || readings.status.endsWith("unlocked"), song, Overlay.captionsLeft(pen, w, h, captions));
        if (pair || w < h) Controls.sound(pen, w, h, w < h, 20);
        ImageIO.write(image, "png", out);
    }
}

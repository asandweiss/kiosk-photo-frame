// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Photos, their places and the album list, kept in the plugin's private storage so the slideshow carries on without the
 * internet. The photos shown longest ago make way for new ones. Saving is a convenience: when the disk refuses, the
 * slideshow just downloads again. Worker thread only.
 */
final class Store {
    /** Never leave the display with less free space than this. */
    static final long KEEP_FREE = 500L * 1024 * 1024;
    private static final Pattern NAME = Pattern.compile("(" + Album.ID + ")\\.(\\d{1,5})x(\\d{1,5})\\.photo");

    private static final class Saved {
        final File file;
        final int width;
        final int height;
        final long bytes;

        Saved(File file, int width, int height, long bytes) {
            this.file = file;
            this.width = width;
            this.height = height;
            this.bytes = bytes;
        }
    }

    private final File folder;
    private final File photos;
    /** By photo ID, the one shown longest ago first. */
    private final Map<String, Saved> saved = new LinkedHashMap<>(16, 0.75f, true);
    private final Map<String, String> places = new HashMap<>();
    private long total;
    private long limit;

    /** folder is null when the kiosk offers no storage, which leaves everything unsaved. */
    Store(File folder) {
        this.folder = folder;
        this.photos = folder == null ? null : new File(folder, "photos");
        if (folder == null) return;
        photos.mkdirs();
        File[] files = photos.listFiles();
        if (files != null) {
            Map<File, Long> used = new HashMap<>();
            for (File file : files) used.put(file, file.lastModified());
            Arrays.sort(files, (a, b) -> Long.compare(used.get(a), used.get(b)));
            for (File file : files) {
                Matcher name = NAME.matcher(file.getName());
                // Anything else is a download cut short.
                if (name.matches() && file.length() > 0) {
                    add(name.group(1), new Saved(file, Integer.parseInt(name.group(2)), Integer.parseInt(name.group(3)), file.length()));
                } else file.delete();
            }
        }
        for (String line : lines("places.txt")) {
            int tab = line.indexOf('\t');
            if (tab > 0) places.put(line.substring(0, tab), line.substring(tab + 1));
        }
    }

    void limit(long bytes) {
        limit = bytes;
        trim(0);
    }

    int count() { return saved.size(); }

    long bytes() { return total; }

    boolean has(String id) { return saved.containsKey(id); }

    /** The saved photo when it is at least the size asked for, or at any size when offline. Null when there is none. */
    byte[] read(String id, int width, int height, boolean anySize) {
        Saved entry = saved.get(id);
        if (entry == null || !anySize && (entry.width < width || entry.height < height)) return null;
        try (InputStream in = new FileInputStream(entry.file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream((int) entry.bytes);
            byte[] buffer = new byte[16384];
            for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
            // The order survives a restart.
            entry.file.setLastModified(System.currentTimeMillis());
            return out.toByteArray();
        } catch (IOException gone) {
            remove(id);
            return null;
        }
    }

    /** Saves a photo that has been seen to open. width and height are the size it was asked for in. */
    void write(String id, int width, int height, byte[] image) {
        if (photos == null || limit <= 0 || image.length > limit || !Album.ID.matcher(id).matches()) return;
        remove(id);
        trim(image.length);
        if (photos.getUsableSpace() - image.length < KEEP_FREE) return;
        File file = new File(photos, id + "." + width + "x" + height + ".photo");
        if (replace(file, image)) add(id, new Saved(file, width, height, image.length));
    }

    void remove(String id) {
        Saved entry = saved.remove(id);
        if (entry == null) return;
        total -= entry.bytes;
        entry.file.delete();
    }

    private void add(String id, Saved entry) {
        Saved old = saved.put(id, entry);
        total += entry.bytes;
        if (old != null) {
            total -= old.bytes;
            if (!old.file.equals(entry.file)) old.file.delete();
        }
    }

    /** Removes the photos shown longest ago until there is room for this many more bytes. */
    private void trim(long extra) {
        Iterator<Saved> oldest = saved.values().iterator();
        while (total + extra > limit && oldest.hasNext()) {
            Saved entry = oldest.next();
            oldest.remove();
            total -= entry.bytes;
            entry.file.delete();
        }
    }

    /** The place saved for a photo, empty when it has none, or null when nobody has asked yet. */
    String place(String id) { return places.get(id); }

    void place(String id, String name) {
        String clean = name.replaceAll("[\\p{Cntrl}]", " ").trim();
        if (clean.equals(places.put(id, clean)) || folder == null || !Album.ID.matcher(id).matches()) return;
        try (OutputStream out = new FileOutputStream(new File(folder, "places.txt"), true)) {
            out.write((id + "\t" + clean + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException full) {
            // Asked again after the next restart.
        }
    }

    /** Saves the album list, marked with a fingerprint of the links rather than the links themselves. */
    void saveAlbum(String links, List<Album.Photo> album) {
        if (folder == null) return;
        StringBuilder text = new StringBuilder(fingerprint(links)).append('\n');
        for (Album.Photo p : album) {
            text.append(p.id).append('\t').append(p.url).append('\t').append(p.width).append('\t').append(p.height).append('\t')
                .append(p.taken).append('\t').append(p.offset).append('\t').append(p.key).append('\n');
        }
        replace(new File(folder, "album.txt"), text.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** The saved album list, or empty when there is none for these links. */
    List<Album.Photo> loadAlbum(String links) {
        List<Album.Photo> album = new ArrayList<>();
        List<String> lines = lines("album.txt");
        if (lines.isEmpty() || !lines.get(0).equals(fingerprint(links))) return album;
        for (String line : lines.subList(1, lines.size())) {
            String[] part = line.split("\t", -1);
            if (part.length != 7 || !Album.ID.matcher(part[0]).matches() || !Album.URL.matcher(part[1]).matches()) continue;
            try {
                album.add(new Album.Photo(part[0], part[1], Integer.parseInt(part[2]), Integer.parseInt(part[3]),
                    Long.parseLong(part[4]), Integer.parseInt(part[5]), part[6]));
            } catch (NumberFormatException damaged) {
                // The rest of the list still counts.
            }
        }
        return album;
    }

    /** Drops photos and places that left the album. */
    void keepOnly(java.util.Set<String> ids) {
        for (String id : new ArrayList<>(saved.keySet())) if (!ids.contains(id)) remove(id);
    }

    private List<String> lines(String name) {
        List<String> lines = new ArrayList<>();
        if (folder == null) return lines;
        try (BufferedReader in = new BufferedReader(new InputStreamReader(new FileInputStream(new File(folder, name)), StandardCharsets.UTF_8))) {
            for (String line; (line = in.readLine()) != null; ) lines.add(line);
        } catch (IOException none) {
            // Nothing saved yet.
        }
        return lines;
    }

    /** Writes beside the file and renames, so a cut write never looks complete. */
    private static boolean replace(File file, byte[] bytes) {
        File part = new File(file.getPath() + ".part");
        try (OutputStream out = new FileOutputStream(part)) {
            out.write(bytes);
        } catch (IOException full) {
            part.delete();
            return false;
        }
        if (part.renameTo(file)) return true;
        part.delete();
        return false;
    }

    static String fingerprint(String text) {
        try {
            StringBuilder hex = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}

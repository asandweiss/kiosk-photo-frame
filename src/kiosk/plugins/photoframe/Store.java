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
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToLongFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Photos, their places and the album list, kept in the plugin's private storage so the slideshow carries on without the
 * internet. The photos shown longest ago make way for new ones. Saving is a convenience: when the disk refuses, the
 * slideshow just downloads again. Worker thread only.
 */
final class Store {
    /** The display's own space. Below this much, a new photo or video takes the place of older ones instead of adding to them. */
    static final long KEEP_FREE = 250L * 1024 * 1024;
    /** Nothing is saved, not even for a moment, that leaves less than this. */
    static final long LEAST_FREE = 100L * 1024 * 1024;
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
    private final Map<String, Places> places = new HashMap<>();
    /** When each place was asked for. */
    private final Map<String, Long> asked = new HashMap<>();
    private final ToLongFunction<File> space;
    /** The photos and videos that had their turn this round, so that a restart does not begin again. */
    private final Set<String> shown = new HashSet<>();
    private long total;
    private long limit;

    Store(File folder) { this(folder, File::getUsableSpace); }

    /** folder is null when the kiosk offers no storage, which leaves everything unsaved. */
    Store(File folder, ToLongFunction<File> space) {
        this.folder = folder;
        this.space = space;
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
        for (String line : lines("shown.txt")) {
            if (Album.ID.matcher(line).matches()) shown.add(line);
        }
        List<String> told = lines("places.txt");
        for (String line : told) {
            // Version 1.2 saved only the ID and the place.
            String[] part = line.split("\t", -1);
            if (part.length < 2 || part[0].isEmpty()) continue;
            places.put(part[0], new Places(part[1], part.length > 2 ? part[2] : ""));
            try {
                asked.put(part[0], part.length > 3 ? Long.parseLong(part[3]) : 0L);
            } catch (NumberFormatException damaged) {
                asked.put(part[0], 0L);
            }
        }
        // Each answer is added at the end, so the file is written anew once most of it is out of date.
        if (told.size() > 2 * places.size() + 100) {
            StringBuilder text = new StringBuilder();
            for (Map.Entry<String, Places> entry : places.entrySet()) text.append(line(entry.getKey()));
            replace(new File(folder, "places.txt"), text.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    void limit(long bytes) {
        limit = bytes;
        trim(0);
    }

    int count() { return saved.size(); }

    long bytes() { return total; }

    boolean has(String id) { return saved.containsKey(id); }

    /** Whether the saved photo is at least this large. */
    boolean has(String id, int width, int height) {
        Saved entry = has(id) ? saved.get(id) : null;
        return entry != null && entry.width >= width && entry.height >= height;
    }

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
        long before = total;
        trim(image.length);
        // Short of space, the ones shown longest ago make way for exactly this one.
        while (space.applyAsLong(photos) - image.length < KEEP_FREE && before - total < image.length && !saved.isEmpty()) remove(saved.keySet().iterator().next());
        long left = space.applyAsLong(photos) - image.length;
        if (left < LEAST_FREE || left < KEEP_FREE && before - total < image.length) return;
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

    /** What had its turn this round. */
    Set<String> shown() { return shown; }

    void shown(String id) {
        if (!shown.add(id) || folder == null || !Album.ID.matcher(id).matches()) return;
        try (OutputStream out = new FileOutputStream(new File(folder, "shown.txt"), true)) {
            out.write((id + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException full) {
            // It may come up again after a restart.
        }
    }

    /** A new round began for these. */
    void again(Collection<String> ids) {
        if (!shown.removeAll(ids) || folder == null) return;
        StringBuilder text = new StringBuilder();
        for (String id : shown) text.append(id).append('\n');
        replace(new File(folder, "shown.txt"), text.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** What is known about a photo's place, or null when nobody has asked yet. */
    Places place(String id) { return places.get(id); }

    /** When the place was last asked for, or 0. */
    long asked(String id) {
        Long when = asked.get(id);
        return when == null ? 0 : when;
    }

    private String line(String id) {
        Places at = places.get(id);
        return id + "\t" + at.place + "\t" + at.description + "\t" + asked(id) + "\n";
    }

    void place(String id, Places at, long now) {
        places.put(id, new Places(clean(at.place), clean(at.description)));
        asked.put(id, now);
        if (folder == null || !Album.ID.matcher(id).matches()) return;
        try (OutputStream out = new FileOutputStream(new File(folder, "places.txt"), true)) {
            out.write(line(id).getBytes(StandardCharsets.UTF_8));
        } catch (IOException full) {
            // Asked again after the next restart.
        }
    }

    private static String clean(String text) { return text.replaceAll("[\\p{Cntrl}]", " ").trim(); }

    /** Saves the album list, marked with a fingerprint of the links rather than the links themselves. */
    void saveAlbum(String links, List<Album.Photo> album) {
        if (folder == null) return;
        StringBuilder text = new StringBuilder(fingerprint(links)).append('\n');
        for (Album.Photo p : album) {
            text.append(p.id).append('\t').append(p.url).append('\t').append(p.width).append('\t').append(p.height).append('\t')
                .append(p.taken).append('\t').append(p.offset).append('\t').append(p.key)
                .append(p.video ? "\tvideo" : "").append('\n');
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
            if (part.length < 7 || !Album.ID.matcher(part[0]).matches() || !Album.URL.matcher(part[1]).matches()) continue;
            try {
                album.add(new Album.Photo(part[0], part[1], Integer.parseInt(part[2]), Integer.parseInt(part[3]),
                    Long.parseLong(part[4]), Integer.parseInt(part[5]), part[6], part.length > 7 && part[7].equals("video")));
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

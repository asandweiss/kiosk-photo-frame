// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.BooleanSupplier;
import java.util.function.ToLongFunction;

/**
 * Videos, downloaded shortly before their turn on a thread of their own and kept on the display, the ones shown longest
 * ago making way for new ones. Playing from a file means no stutter and no waiting. Thread safe.
 */
final class Videos {
    /** Google's ready-made copies: 720p, then 360p, which is all that small old videos have. */
    static final String[] SIZES = {"=m22", "=m18"};
    /** A larger 720p copy than this is only taken when there is no 360p one, which is about a quarter of the size. */
    static final long LARGE = 60L * 1024 * 1024;
    static final long MAX_BYTES = 200L * 1024 * 1024;
    private static final String END = ".mp4";
    private static final long RETRY_MS = 10 * 60_000L;

    private final Http http;
    /** False while on a connection that is paid by the megabyte. */
    private final BooleanSupplier free;
    private final Runnable ready;
    private final ExecutorService downloads;
    private final Map<String, File> saved = new LinkedHashMap<>(16, 0.75f, true);
    private final Map<String, Long> failed = new HashMap<>();
    /** The videos needed around the slide on screen, the soonest first. */
    private List<Album.Photo> wanted = new ArrayList<>();
    private boolean busy;
    private boolean stopped;
    private long total;
    private long limit;
    private File folder;
    /** The display's free space. Tests replace it. */
    ToLongFunction<File> space = File::getUsableSpace;
    /** The last video did not fit, although it could be had. */
    private boolean full;

    Videos(Http http, BooleanSupplier free, Runnable ready) {
        this.http = http;
        this.free = free;
        this.ready = ready;
        downloads = Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, PhotoFramePlugin.ID + "-videos");
            thread.setDaemon(true);
            return thread;
        });
    }

    /** Finds the videos saved earlier. */
    synchronized void open(File parent) {
        if (folder != null || parent == null) return;
        folder = new File(parent, "videos");
        folder.mkdirs();
        File[] files = folder.listFiles();
        if (files == null) return;
        Map<File, Long> used = new HashMap<>();
        for (File file : files) used.put(file, file.lastModified());
        Arrays.sort(files, (a, b) -> Long.compare(used.get(a), used.get(b)));
        for (File file : files) {
            String name = file.getName(), id = name.endsWith(END) ? name.substring(0, name.length() - END.length()) : "";
            if (Album.ID.matcher(id).matches() && file.length() > 0) {
                saved.put(id, file);
                total += file.length();
            } else file.delete();
        }
    }

    synchronized void limit(long bytes) {
        limit = bytes;
        trim(0);
    }

    synchronized int count() { return saved.size(); }

    synchronized long bytes() { return total; }

    synchronized boolean has(String id) { return saved.containsKey(id); }

    /** The saved video, or null. */
    synchronized File file(String id) { return saved.get(id); }

    /** Whether it could not be had a moment ago. */
    synchronized boolean failed(String id) {
        Long when = failed.get(id);
        return when != null && System.currentTimeMillis() - when < RETRY_MS;
    }

    /** It is here but would not play. */
    synchronized void unplayable(String id) {
        remove(id);
        failed.put(id, Long.MAX_VALUE / 2);
    }

    /** Has these ready, and keeps them while they are near. */
    synchronized void want(List<Album.Photo> photos) {
        wanted = new ArrayList<>(photos);
        for (Album.Photo photo : photos) {
            File file = saved.get(photo.id);
            if (file != null) file.setLastModified(System.currentTimeMillis());
        }
        if (busy || stopped || folder == null || next() == null) return;
        busy = true;
        try {
            downloads.execute(this::work);
        } catch (RejectedExecutionException stopping) {
            busy = false;
        }
    }

    private Album.Photo next() {
        for (Album.Photo photo : wanted) if (!saved.containsKey(photo.id) && !failed(photo.id)) return photo;
        return null;
    }

    private void work() {
        while (true) {
            Album.Photo photo;
            synchronized (this) {
                photo = stopped || !free.getAsBoolean() ? null : next();
                if (photo == null) {
                    busy = false;
                    return;
                }
            }
            boolean here = false;
            try {
                here = download(photo);
            } catch (RuntimeException | OutOfMemoryError problem) {
                // Counted as failed below.
            }
            if (here) ready.run();
            else synchronized (this) { failed.put(photo.id, System.currentTimeMillis()); }
        }
    }

    private boolean download(Album.Photo photo) {
        if (!Album.ID.matcher(photo.id).matches()) return false;
        File part = new File(folder, photo.id + ".part");
        for (int attempt = 0; attempt <= SIZES.length; attempt++) {
            // The last attempt takes the large copy after all.
            String size = SIZES[attempt % SIZES.length];
            try {
                long max;
                synchronized (this) {
                    long free = space.applyAsLong(folder);
                    // What is here already may be replaced, but the download needs its room before anything is deleted.
                    max = Math.min(Math.min(MAX_BYTES, limit), Math.min(Math.max(0, free - Store.KEEP_FREE) + total, free - Store.LEAST_FREE));
                    full = max <= 0;
                }
                if (max <= 0) return false;
                if (attempt == SIZES.length && max <= LARGE) return false;
                http.save(photo.url + size, part, attempt == 0 ? Math.min(max, LARGE) : max);
                if (!playable(part)) continue;
                synchronized (this) {
                    long bytes = part.length();
                    boolean fits = trim(bytes);
                    full = !fits;
                    if (stopped || !fits) return false;
                    File file = new File(folder, photo.id + END);
                    if (!part.renameTo(file)) return false;
                    saved.put(photo.id, file);
                    total += bytes;
                    failed.remove(photo.id);
                    return true;
                }
            } catch (IOException problem) {
                // The smaller copy may still work.
            } finally {
                part.delete();
            }
        }
        return false;
    }

    /** Every MP4 starts with a box named ftyp. An error page does not. */
    private static boolean playable(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            byte[] start = new byte[8];
            for (int at = 0, n; at < 8; at += n) if ((n = in.read(start, at, 8 - at)) <= 0) return false;
            return start[4] == 'f' && start[5] == 't' && start[6] == 'y' && start[7] == 'p';
        }
    }

    /** Drops videos that left the album. */
    synchronized void keepOnly(Set<String> ids) {
        for (String id : new ArrayList<>(saved.keySet())) if (!ids.contains(id)) remove(id);
    }

    private void remove(String id) {
        File file = saved.remove(id);
        if (file == null) return;
        total -= file.length();
        file.delete();
    }

    /**
     * Makes way for a video of this size that is on the display already but not counted yet, or for none. The ones shown
     * longest ago go first. When the display is short of space, no more go than the new one takes. False when it will not fit.
     */
    private boolean trim(long extra) {
        Set<String> near = new HashSet<>();
        for (Album.Photo photo : wanted) near.add(photo.id);
        Iterator<Map.Entry<String, File>> oldest = saved.entrySet().iterator();
        long before = total;
        while ((total + extra > limit || crowded(before - total, extra)) && oldest.hasNext()) {
            Map.Entry<String, File> entry = oldest.next();
            if (near.contains(entry.getKey())) continue;
            total -= entry.getValue().length();
            entry.getValue().delete();
            oldest.remove();
        }
        return total + extra <= limit && !crowded(before - total, extra);
    }

    private boolean crowded(long freed, long extra) {
        return extra > 0 && freed < extra && space.applyAsLong(folder) < Store.KEEP_FREE;
    }

    /** Whether this display has no room for more videos. */
    synchronized boolean full() { return full; }

    void stop() {
        synchronized (this) { stopped = true; }
        http.abort();
        downloads.shutdownNow();
    }
}

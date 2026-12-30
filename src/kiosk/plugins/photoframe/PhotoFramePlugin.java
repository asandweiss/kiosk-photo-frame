// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

import android.graphics.Typeface;
import java.io.File;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.ToLongFunction;
import java.util.regex.Pattern;
import me.jxl.kiosk.plugins.KioskPlugin;
import me.jxl.kiosk.plugins.PluginHost;

/**
 * A screensaver that shows a shared Google Photos album the way a Nest display does. Callbacks only note what changed
 * and hand the work to a worker thread, which picks, downloads and decodes photos. A second thread reads the album
 * list, so a long album never holds up a swipe.
 */
public class PhotoFramePlugin implements KioskPlugin {
    static final String ID = "kiosk-photo-frame";
    static final String KEY = "photos";
    static final String TITLE = "Photos";
    /** The screensaver.view value while this screensaver is on screen. */
    static final String MODE = "plugin:" + ID + ":" + KEY;
    private static final String UNKNOWN = "?";
    private static final String ENTITY = "ha.entity.";
    private static final Pattern ENTITY_ID = Pattern.compile("[a-z0-9_]+\\.[a-z0-9_]+");
    private static final long MINUTE = 60_000L;
    /** After a failed download, only saved photos show for this long before the internet is tried again. */
    static final long OFFLINE_MS = 2 * MINUTE;
    /** Places and descriptions are asked for again after this long. */
    static final long ASK_AGAIN_MS = 2 * 24 * 60 * MINUTE;
    /** A video shorter than this plays more than once. */
    static final long SHORTEST_MS = 8_000;
    /** Slides chosen and saved ahead of the one on screen. */
    static final int PLANNED = 30;
    /** Slides kept loaded on each side for quick swiping, as far as this much memory goes. */
    private static final int READY = 12, READY_BACK = 3;
    private static final long READY_BYTES = 80L * 1024 * 1024;
    /** Videos kept downloaded for the next free place in line. */
    private static final int VIDEOS_READY = 3;
    private static final int MAX_IMAGE_BYTES = 12 * 1024 * 1024;
    private static final int MAX_SIDE = 2560;
    private static final String PROBLEM = " Problem: ";

    /** What a turn does. The timed ones fade. After a swipe the photo simply appears, since the finger already moved it. */
    private enum Step { NEXT, BACK, TURN, TURN_BACK, REDRAW, VIDEO, LAST_VIDEO, SOUND }

    /** The settings, checked. */
    static final class Config {
        final String links;
        final long refreshMs;
        final long storage;
        final long intervalMs;
        final long fadeMs;
        final double share;
        final int days;
        final boolean pairs;
        final double cropLimit;
        final int focus;
        final int clock;
        final String weather;
        final String house;
        final boolean dates;
        final boolean places;
        final boolean occasions;
        final String notes;
        final boolean videos;
        /** One slide in this many is a video. */
        final int videoEvery;
        final long videoMs;
        final long videoStorage;
        final int volume;
        final String door;
        final String lock;
        final Stage.Night night;
        final boolean music;

        Config(Map<String, Object> s) {
            StringBuilder joined = new StringBuilder();
            for (String link : Album.links(text(s, "albumLinks"))) joined.append(joined.length() == 0 ? "" : " ").append(link);
            links = joined.toString();
            refreshMs = Math.round(number(s, "refreshHours", 3, 1, 48) * 60 * MINUTE);
            storage = storage(text(s, "storage"));
            intervalMs = Math.round(number(s, "interval", 30, 5, 3600) * 1000);
            fadeMs = Math.round(number(s, "fadeSeconds", 1.5, 0, 10) * 1000);
            String around = text(s, "aroundToday");
            share = around.startsWith("Off") ? 0 : around.startsWith("1 in 5") ? 0.2 : around.startsWith("1 in 2") ? 0.5 : 1 / 3.0;
            days = (int) number(s, "aroundDays", 7, 0, 45);
            pairs = !Boolean.FALSE.equals(s.get("pairs"));
            cropLimit = number(s, "cropLimit", 35, 0, 100) / 100;
            String keep = text(s, "cropFocus");
            focus = "Top".equals(keep) ? 0 : "Center".equals(keep) ? 50 : 30;
            clock = "Off".equals(text(s, "clock")) ? 0 : "24 hour".equals(text(s, "clock")) ? 24 : 12;
            weather = entity(s, "weatherEntity");
            house = entity(s, "houseEntity");
            dates = !Boolean.FALSE.equals(s.get("showDate"));
            places = !Boolean.FALSE.equals(s.get("showPlace"));
            occasions = !Boolean.FALSE.equals(s.get("showEvents"));
            notes = entity(s, "notesEntity");
            videos = !Boolean.FALSE.equals(s.get("playVideos"));
            String often = text(s, "videoShare");
            videoEvery = often.equals("1 in 20") ? 20 : often.equals("1 in 12") ? 12 : often.equals("1 in 5") ? 5 : often.equals("1 in 3") ? 3 : 8;
            videoMs = Math.round(number(s, "videoSeconds", 120, 10, 900) * 1000);
            videoStorage = storage(text(s, "videoStorage"));
            volume = (int) number(s, "videoVolume", 20, 5, 100);
            String garage = entity(s, "doorEntity");
            door = garage.startsWith("cover.") ? garage : "";
            night = new Stage.Night(!Boolean.FALSE.equals(s.get("darkClock")), (float) number(s, "darkLux", 3, 1, 50),
                (float) number(s, "darkLevel", 40, 5, 100) / 100);
            music = !Boolean.FALSE.equals(s.get("showMusic"));
            String bolt = entity(s, "lockEntity");
            lock = bolt.startsWith("lock.") ? bolt : "";
        }

        private static long storage(String choice) {
            String[] part = choice.split(" ");
            if (part[0].equals("Off")) return 0;
            try {
                if (part.length == 2) return Long.parseLong(part[0]) * (part[1].equals("GB") ? 1024L : 1L) * 1024 * 1024;
            } catch (NumberFormatException unknown) {
                // The default applies.
            }
            return 1024L * 1024 * 1024;
        }

        private static String text(Map<String, Object> s, String key) { return s.get(key) instanceof String ? (String) s.get(key) : ""; }

        private static String entity(Map<String, Object> s, String key) {
            String id = text(s, key);
            return ENTITY_ID.matcher(id).matches() ? id : "";
        }

        private static double number(Map<String, Object> s, String key, double fallback, double min, double max) {
            double n = s.get(key) instanceof Number ? ((Number) s.get(key)).doubleValue() : fallback;
            return Double.isNaN(n) || Double.isInfinite(n) ? fallback : Math.max(min, Math.min(max, n));
        }
    }

    private final Http http;
    private final Http albumHttp;
    private final Stage.Decoder decoder;
    private final Random random;
    final Stage stage = new Stage();

    // Shared between threads.
    private volatile PluginHost host;
    private volatile Config config;
    private volatile boolean stopped = true;
    private volatile boolean active;
    private volatile boolean screensaverActive;
    private volatile String view = UNKNOWN;
    private volatile boolean screenOn = true;
    private volatile int screenWidth;
    private volatile int screenHeight;
    private volatile Boolean landscape;
    private ScheduledExecutorService worker;
    private ExecutorService loader;
    private ExecutorService fetchers;
    private ScheduledFuture<?> pending;
    private int generation;
    /** A finger is on the photo, or it is dark and none shows, so no timer may start. */
    private volatile boolean held;
    /** Someone is talking to the assistant, which may be about the slide on screen, so it stays. Since when, or 0. */
    private volatile long talking;
    /** A video to be heard once the assistant is quiet. */
    private volatile Deck.Slide soon;
    private static final long TALK_MS = 2 * MINUTE;
    private final Object readingsLock = new Object();
    /** The newest snapshot of each Home Assistant entity being followed, null until one arrives. */
    private final Map<String, Map<String, Object>> followed = new LinkedHashMap<>();

    /** What this display plays, or null. Guarded by readingsLock, as is the count of its changes. */
    private Song song;
    private int musicTurn;
    private static final long SONG_STAYS = 4_000;
    /** Turns a cover into a picture. Tests replace it. */
    java.util.function.Function<String, Object> covers = PhotoFramePlugin::decodeCover;

    private final Videos videos;
    private volatile boolean metered;
    /** The slide whose video is moving, and when its time is up. */
    private volatile Deck.Slide playing;
    private volatile long playingUntil;
    /** When a door was asked to close or lock, or 0, and whether that was refused. */
    private static final class Request {
        volatile long asked;
        volatile boolean refused;

        void clear() {
            asked = 0;
            refused = false;
        }
    }

    private final Request closing = new Request(), locking = new Request();
    private final Object soundLock = new Object();
    /** Counts requests for sound or silence, so a late answer to an old one is ignored. */
    private int soundTurn;
    /** The volume before a video was turned up, or -1 when it was left alone. */
    private double volumeBefore = -1;

    // Worker thread only.
    private final Deck deck;
    private Store store;
    private String albumFor = "";
    private long albumAt;
    private boolean loading;
    private String albumError = "";
    private Set<String> broken = new HashSet<>();
    private long offlineUntil;
    private Stage.Layer shown;
    /** The loaded slides around the one on screen, and the screen size they were loaded for. */
    private final Map<Deck.Slide, Stage.Layer> loaded = new IdentityHashMap<>();
    private String loadedFor = "";
    /** Swipes waiting for the worker, which stops loading ahead to keep up with them. */
    private final AtomicInteger swipes = new AtomicInteger();
    private int failures;
    private final Looks looks = new Looks();
    /** Partners that would not do, and the photo they were tried with. */
    private final Set<String> tried = new HashSet<>();
    private String triedFor = "";
    /** Videos picked but not yet given a place in line, because they show only once they can play. */
    private final List<Album.Photo> upcoming = new ArrayList<>();
    /** Answers on their way, by address, so that a slide's photos and places load side by side. */
    private final Map<String, Future<Http.Response>> images = new HashMap<>();
    private final Map<String, Future<Places>> places = new HashMap<>();
    private volatile boolean filling;
    private boolean readyFirst = true;
    /** How many slides to choose ahead. Tests change it. */
    int planned = PLANNED;
    private volatile Notes notes = Notes.NONE;
    private String lastStatus;

    public PhotoFramePlugin() { this(new Http.Default(), new Http.Default(), new Http.Default(), new PhotoDecoder(), new Random()); }

    PhotoFramePlugin(Http http, Http albumHttp, Http videoHttp, Stage.Decoder decoder, Random random) {
        this.http = http;
        this.albumHttp = albumHttp;
        this.decoder = decoder;
        this.random = random;
        this.deck = new Deck(random);
        videos = new Videos(videoHttp, () -> !metered, () -> {
            stage.refresh();
            onWorker(this::fill);
        });
    }

    @Override
    public void start(PluginHost host, Map<String, Object> settings) {
        this.host = host;
        stopped = false;
        worker = Executors.newSingleThreadScheduledExecutor(task -> thread(task, "photos"));
        loader = Executors.newSingleThreadExecutor(task -> thread(task, "album"));
        loader.execute(() -> Crashes.report(this::note));
        fetchers = Executors.newFixedThreadPool(4, task -> thread(task, "fetch"));
        SlideView.Touch touch = new SlideView.Touch() {
            @Override public void hold() { held = true; cancel(); }
            @Override public void dark(boolean now) {
                PluginHost h = PhotoFramePlugin.this.host;
                if (h != null) h.log((now ? "Dark, only the clock: " : "Light, photos again: ") + stage.lux() + " lx");
                if (now) hold(); else release();
            }
            @Override public void release() { held = false; resume(); }
            @Override public void turned(Stage.Layer to) { held = false; swiped(() -> follow(to)); }
            @Override public void turn(int side) { held = false; swiped(() -> run(side > 0 ? Step.TURN : Step.TURN_BACK, currentGeneration())); }
            @Override public void close() { closeScreensaver(); }
            @Override public void playing(Deck.Slide slide, long leftMs) { videoPlaying(slide, leftMs); }
            @Override public void failed(Deck.Slide slide, String why) {
                PluginHost h = PhotoFramePlugin.this.host;
                if (h != null) h.log("A video did not play: " + why);
                videos.unplayable(slide.first.id);
            }
            @Override public void sound(Deck.Slide slide) { if (slide != null) unmute(slide); else mute(); }
            @Override public void volume(int step) { changeVolume(step); }
            @Override public void closeDoor() { Config c = config; if (c != null) ask(closing, "cover", "close_cover", c.door); }
            @Override public void lockDoor() { Config c = config; if (c != null) ask(locking, "lock", "lock", c.lock); }
            @Override public void metered(boolean now) { metered = now; }
        };
        host.publishScreensaverView(KEY, TITLE, new SlideView.Factory(stage, face(host, "regular.ttf"), face(host, "medium.ttf"), touch),
            true, false, true);
        host.subscribe("screensaver.state");
        host.subscribe("screensaver.view");
        host.subscribe("screen.state");
        host.subscribe("voice.state");
        // Kiosk Satellite's own reading, which also knows sensors that Android hides, or a Home Assistant sensor chosen there.
        host.subscribe("device.light");
        host.executeCommand("getLightLevel", Collections.<String, Object>emptyMap(), (ok, data, error) -> {
            if (ok && data instanceof Map) light(((Map<?, ?>) data).get("lux"));
        });
        // The player that belongs to this display, whatever Kiosk Satellite plays through.
        host.subscribe("player.state");
        host.executeCommand("getNowPlaying", Collections.<String, Object>emptyMap(), (ok, data, error) -> {
            if (ok && data instanceof Map) music((Map<?, ?>) data);
        });
        host.executeCommand("isScreensaverActive", Collections.<String, Object>emptyMap(), (ok, data, error) -> {
            if (ok) { screensaverActive = Boolean.TRUE.equals(data); update(); }
        });
        readScreen();
        stage.onResize(() -> {
            // Turning the display swaps side by side pairs for stacked ones at once.
            boolean wide = stage.width() > stage.height();
            if (landscape == null || landscape != wide) {
                landscape = wide;
                schedule(0, Step.REDRAW);
            }
        });
        configure(settings);
    }

    private static Thread thread(Runnable task, String name) {
        Thread thread = new Thread(task, ID + "-" + name);
        thread.setDaemon(true);
        return thread;
    }

    /** The bundled typeface, or null to use Kiosk Satellite's own. */
    private static Typeface face(PluginHost host, String name) {
        try {
            return Typeface.createFromFile(host.assetPath(name));
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    private void closeScreensaver() {
        PluginHost h = host;
        if (h == null || stopped) return;
        try {
            h.executeCommand("stopScreensaver", Collections.<String, Object>emptyMap(), (ok, data, error) -> {
                if (!ok) h.log("Could not close the screensaver: " + error);
            });
        } catch (RuntimeException unavailable) {
            // Stopping, or tapped too often in a second.
        }
    }

    /** Asks Kiosk Satellite for something. The callback always hears back, with null when it failed. */
    private void ask(String command, Map<String, Object> arguments, Consumer<Object> then) {
        PluginHost h = host;
        try {
            if (h == null) then.accept(null);
            else h.executeCommand(command, arguments, (ok, data, error) -> then.accept(ok ? data == null ? Boolean.TRUE : data : null));
        } catch (RuntimeException unavailable) {
            then.accept(null);
        }
    }

    private static Map<String, Object> none() { return Collections.emptyMap(); }

    private boolean current(int turn) { synchronized (soundLock) { return turn == soundTurn; } }

    /**
     * Lets a video be heard. The display is set to a low volume first, unless music is already playing on it, and gets
     * its old volume back afterwards.
     */
    private void unmute(Deck.Slide slide) {
        Config c = config;
        int turn;
        synchronized (soundLock) { turn = ++soundTurn; }
        ask("getNowPlaying", none(), music -> ask("getVolume", none(), before -> {
            if (!current(turn)) return;
            boolean busy = music instanceof Map && Boolean.TRUE.equals(((Map<?, ?>) music).get("playing"));
            if (busy || !(before instanceof Number)) {
                stage.sound(slide, level(before));
                return;
            }
            synchronized (soundLock) { if (volumeBefore < 0) volumeBefore = ((Number) before).doubleValue(); }
            ask("setVolume", Collections.<String, Object>singletonMap("percent", Integer.toString(c.volume)), done ->
                ask("getVolume", none(), after -> { if (current(turn)) stage.sound(slide, level(after)); }));
        }));
    }

    private static int level(Object volume) { return volume instanceof Number ? (int) Math.round(((Number) volume).doubleValue()) : -1; }

    private void mute() {
        double before;
        synchronized (soundLock) {
            soundTurn++;
            before = volumeBefore;
            volumeBefore = -1;
        }
        stage.sound(null, -1);
        if (before < 0) return;
        // Music that started meanwhile keeps the volume it has now.
        ask("getNowPlaying", none(), music -> {
            if (music instanceof Map && Boolean.TRUE.equals(((Map<?, ?>) music).get("playing"))) return;
            ask("setVolume", Collections.<String, Object>singletonMap("percent", Long.toString(Math.round(before))), done -> { });
        });
    }

    /** Displays often have 15 steps, so 7 percent is about one. */
    private void changeVolume(int step) {
        int turn;
        synchronized (soundLock) { turn = soundTurn; }
        ask("getVolume", none(), now -> {
            if (!(now instanceof Number)) return;
            long next = Math.max(0, Math.min(100, Math.round(((Number) now).doubleValue() + 7 * step)));
            ask("setVolume", Collections.<String, Object>singletonMap("percent", Long.toString(next)), done ->
                ask("getVolume", none(), after -> { if (current(turn)) stage.volume(level(after)); }));
        });
    }

    /**
     * The only things this plugin ever changes in Home Assistant: closing the one garage door and locking the one lock
     * chosen in its settings. Nothing here opens or unlocks.
     */
    private void ask(Request request, String domain, String service, String entity) {
        PluginHost h = host;
        if (h == null || entity.isEmpty()) return;
        long asked = System.currentTimeMillis();
        request.asked = asked;
        request.refused = false;
        showHud();
        Map<String, Object> message = new HashMap<>();
        message.put("type", "call_service");
        message.put("domain", domain);
        message.put("service", service);
        message.put("target", Collections.singletonMap("entity_id", entity));
        try {
            h.haCall(message, (ok, data, error) -> {
                if (ok || request.asked != asked) return;
                h.log((domain.equals("lock") ? "The door could not be locked: " : "The garage door could not be closed: ") + error);
                request.refused = true;
                showHud();
            });
        } catch (RuntimeException | LinkageError unavailable) {
            request.refused = true;
            showHud();
        }
    }

    private void showHud() { synchronized (readingsLock) { publishHud(); } }

    /** A video gets as long as it lasts, up to the limit, and a very short one plays more than once. */
    private void videoPlaying(Deck.Slide slide, long leftMs) {
        Config c = config;
        if (c == null || leftMs <= 0) return;
        long time = leftMs;
        if (playing != slide) {
            while (time < SHORTEST_MS) time += leftMs;
            time = Math.min(time, c.videoMs);
        }
        // The next slide fades in over its last moment.
        time = Math.max(1000, time - (time > 4 * c.fadeMs ? c.fadeMs : 0) - 100);
        playing = slide;
        playingUntil = System.currentTimeMillis() + time;
        if (active && screenOn && !held && talking == 0) schedule(time, Step.NEXT);
    }

    /** How long the slide on screen still has: the rest of its video, or the usual time. */
    private long time(Config c) {
        Stage.Layer now = stage.scene().current;
        return now != null && now.slide == playing ? Math.max(500, playingUntil - System.currentTimeMillis()) : c.intervalMs;
    }

    /** The screen size Kiosk Satellite reports, used until the view has been laid out. */
    private void readScreen() {
        PluginHost h = host;
        if (h == null) return;
        h.executeCommand("getDeviceInfo", Collections.<String, Object>emptyMap(), (ok, data, error) -> {
            if (!ok || !(data instanceof Map)) return;
            Object width = ((Map<?, ?>) data).get("screenWidth"), height = ((Map<?, ?>) data).get("screenHeight");
            if (width instanceof Number && height instanceof Number) {
                screenWidth = ((Number) width).intValue();
                screenHeight = ((Number) height).intValue();
            }
        });
    }

    @Override
    public void configure(Map<String, Object> settings) {
        config = new Config(settings);
        follow();
        schedule(0, Step.REDRAW);
    }

    @Override
    public void execute(String command, Map<String, Object> arguments) {
        switch (command) {
            case "next": schedule(0, Step.NEXT); break;
            case "previous": schedule(0, Step.BACK); break;
            case "video": schedule(0, Step.VIDEO); break;
            case "lastVideo": schedule(0, Step.LAST_VIDEO); break;
            case "soundOn": schedule(0, Step.SOUND); break;
            case "soundOff":
                soon = null;
                mute();
                break;
            case "louder": if (loud()) changeVolume(2); else schedule(0, Step.SOUND); break;
            case "quieter": if (loud()) changeVolume(-2); break;
            case "reload":
                onWorker(() -> {
                    albumAt = 0;
                    offlineUntil = 0;
                    broken.clear();
                    refreshAlbum(config);
                });
                break;
            default: throw new IllegalArgumentException("Unknown command: " + command);
        }
    }

    private boolean loud() {
        Stage.Layer now = stage.scene().current;
        return now != null && stage.loud(now.slide);
    }

    /** Nothing changes by itself while someone talks to the assistant. A video then gets the time it missed. */
    private void talk(boolean now) {
        long since = talking;
        if (now) {
            if (since > 0) return;
            long mine = System.currentTimeMillis();
            talking = mine;
            cancel();
            // In case nobody says that it is over.
            later(TALK_MS, () -> { if (talking == mine) talk(false); });
        } else if (since > 0) {
            talking = 0;
            playingUntil += System.currentTimeMillis() - since;
            Deck.Slide wanted = soon;
            soon = null;
            Stage.Layer shows = stage.scene().current;
            if (wanted != null && shows != null && shows.slide == wanted) unmute(wanted);
            resume();
        }
    }

    @Override
    public void onEvent(String event, Map<String, Object> payload) {
        if (payload == null) return;
        if (event.equals("ks.screensaver.state")) {
            screensaverActive = Boolean.TRUE.equals(payload.get("active"));
            update();
        } else if (event.equals("ks.screensaver.view")) {
            view = payload.get("view") instanceof String ? (String) payload.get("view") : null;
            update();
        } else if (event.equals("ks.voice.state")) {
            Object state = payload.get("state");
            talk(state instanceof String && !state.equals("idle"));
        } else if (event.equals("ks.device.light")) {
            light(payload.get("lux"));
        } else if (event.equals("ks.player.state")) {
            music(payload);
        } else if (event.equals("ks.screen.state")) {
            boolean on = !Boolean.FALSE.equals(payload.get("on"));
            if (on == screenOn) return;
            screenOn = on;
            if (!on) cancel();
            else if (active && talking == 0) schedule(0, Step.NEXT);
        } else if (event.startsWith("ks." + ENTITY)) {
            synchronized (readingsLock) {
                String id = event.substring(("ks." + ENTITY).length());
                if (!followed.containsKey(id)) return;
                followed.put(id, payload);
                publishHud();
            }
            if (isNotes(event.substring(("ks." + ENTITY).length()))) readNotes();
            onWorker(this::publishStatus);
        }
    }

    /** Between two songs the player may say for a moment that nothing plays, so the last one stays a little. */
    private void music(Map<?, ?> state) {
        Song next = Song.from(state);
        synchronized (readingsLock) {
            int turn = ++musicTurn;
            if (next == null) {
                if (song != null) later(SONG_STAYS, () -> {
                    synchronized (readingsLock) {
                        if (turn != musicTurn) return;
                        song = null;
                        publishHud();
                    }
                });
                return;
            }
            if (next.same(song)) {
                if (next.covered && !song.covered) song = next;
                else return;
            } else song = next;
            publishHud();
            // Asked again a little later, because a player may still have the cover of the song before.
            if (next.covered) for (long wait : new long[] {0, 2_500, 8_000}) later(wait, () -> cover(next));
        }
    }

    private void cover(Song of) {
        PluginHost h = host;
        synchronized (readingsLock) { if (h == null || !of.same(song)) return; }
        h.executeCommand("getPlayerArtwork", Collections.<String, Object>emptyMap(), (ok, data, error) -> {
            Object text = ok && data instanceof Map ? ((Map<?, ?>) data).get("data") : null;
            if (text instanceof String) onWorker(() -> {
                Object picture = covers.apply((String) text);
                synchronized (readingsLock) {
                    if (picture == null || !of.same(song)) return;
                    song = song.with(picture);
                    publishHud();
                }
            });
        });
    }

    private void later(long delayMs, Runnable task) {
        ScheduledExecutorService w = worker;
        if (stopped || w == null) return;
        try {
            w.schedule(() -> { if (!stopped) task.run(); }, delayMs, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException stopping) {
            // Nothing left to do.
        }
    }

    /** A cover no larger than it is drawn, or null when it cannot be read. */
    private static Object decodeCover(String base64) {
        try {
            byte[] image = android.util.Base64.decode(base64, android.util.Base64.DEFAULT);
            android.graphics.BitmapFactory.Options options = new android.graphics.BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeByteArray(image, 0, image.length, options);
            int side = Math.min(options.outWidth, options.outHeight);
            if (side <= 0) return null;
            options.inJustDecodeBounds = false;
            options.inSampleSize = 1;
            while (side / (options.inSampleSize * 2) >= 160) options.inSampleSize *= 2;
            return android.graphics.BitmapFactory.decodeByteArray(image, 0, image.length, options);
        } catch (IllegalArgumentException | OutOfMemoryError unreadable) {
            return null;
        }
    }

    private void light(Object lux) { if (lux instanceof Number) stage.light(((Number) lux).floatValue()); }

    /** Listens to the chosen Home Assistant entities. */
    private void follow() {
        Config c = config;
        PluginHost h = host;
        synchronized (readingsLock) {
            Set<String> wanted = new HashSet<>();
            if (!c.weather.isEmpty()) wanted.add(c.weather);
            if (!c.house.isEmpty()) wanted.add(c.house);
            if (!c.door.isEmpty()) wanted.add(c.door);
            if (!c.lock.isEmpty()) wanted.add(c.lock);
            if (!c.notes.isEmpty()) {
                wanted.add(c.notes);
                for (int i = 1; i <= noteParts(followed.get(c.notes)); i++) wanted.add(c.notes + "_" + i);
            }
            for (String id : new ArrayList<>(followed.keySet())) {
                if (wanted.contains(id)) continue;
                followed.remove(id);
                h.unsubscribe(ENTITY + id);
            }
            for (String id : wanted) {
                if (followed.containsKey(id)) continue;
                followed.put(id, null);
                h.subscribe(ENTITY + id);
            }
            publishHud();
        }
    }

    private boolean isNotes(String id) {
        Config c = config;
        return c != null && !c.notes.isEmpty() && (id.equals(c.notes) || id.startsWith(c.notes + "_"));
    }

    private static int noteParts(Map<String, Object> snapshot) {
        Object parts = snapshot != null && snapshot.get("attributes") instanceof Map ? ((Map<?, ?>) snapshot.get("attributes")).get("parts") : null;
        return parts instanceof Number ? Math.max(0, Math.min(Notes.MAX_PARTS, ((Number) parts).intValue())) : 0;
    }

    /** Puts the household's list together once all of its sensors have arrived. The last good one stays meanwhile. */
    private void readNotes() {
        follow();
        Config c = config;
        List<String> data = new ArrayList<>();
        Map<?, ?> main;
        synchronized (readingsLock) {
            Map<String, Object> first = followed.get(c.notes);
            if (first == null || !"available".equals(first.get("status"))) return;
            main = (Map<?, ?>) first.get("attributes");
            for (int i = 1; i <= noteParts(first); i++) {
                Map<String, Object> part = followed.get(c.notes + "_" + i);
                Object text = part != null && part.get("attributes") instanceof Map ? ((Map<?, ?>) part.get("attributes")).get("data") : null;
                // Parts from different versions of the list do not belong together.
                if (!(text instanceof String) || !Notes.salt(main).equals(Notes.salt((Map<?, ?>) part.get("attributes")))) return;
                data.add((String) text);
            }
        }
        if (main == null) return;
        Notes next = new Notes(main, data);
        onWorker(() -> {
            notes = next;
            Config now = config;
            if (shown != null) recaption(now);
            publishStatus();
        });
    }

    /** Caller holds readingsLock. */
    private void publishHud() {
        Config c = config;
        String state = state(c.door), bolt = state(c.lock);
        // Shut, or opened again since: the last request is over.
        if (state.equals("closed") || state.equals("opening")) closing.clear();
        if (bolt.equals("locked") || bolt.equals("unlocking")) locking.clear();
        stage.hud(new Stage.Hud(c.clock, Readings.from(followed.get(c.weather), followed.get(c.house)), new Controls.Door(state, closing.asked, closing.refused),
            new Controls.Door(bolt, locking.asked, locking.refused, true), c.night, c.music ? song : null));
    }

    /** Caller holds readingsLock. An entity's state, or empty when there is none. */
    private String state(String entity) {
        Map<String, Object> snapshot = entity.isEmpty() ? null : followed.get(entity);
        return Readings.usable(snapshot) ? (String) snapshot.get("state") : "";
    }

    /** Photos change only while they are on screen, not while another screensaver runs. */
    private void update() {
        String v = view;
        boolean now = screensaverActive && (UNKNOWN.equals(v) || MODE.equals(v));
        if (now == active) return;
        active = now;
        Config c = config;
        // The photo prepared last time is one nobody has seen, so it gets its full time.
        if (now) schedule(c == null || stage.scene().current == null ? 0 : time(c), Step.NEXT);
        // Get a fresh one ready for next time while nobody is looking.
        else schedule(0, Step.NEXT);
    }

    @Override
    public void stop() throws InterruptedException {
        stopped = true;
        stopped = true;
        held = false;
        cancel();
        http.abort();
        albumHttp.abort();
        videos.stop();
        if (loader != null) loader.shutdownNow();
        if (fetchers != null) fetchers.shutdownNow();
        if (worker != null) {
            worker.shutdownNow();
            worker.awaitTermination(2, TimeUnit.SECONDS);
        }
        host = null;
    }

    private void onWorker(Runnable task) {
        ScheduledExecutorService w = worker;
        if (stopped || w == null) return;
        try {
            w.execute(() -> { if (!stopped) task.run(); });
        } catch (RejectedExecutionException stopping) {
            // Nothing left to do.
        }
    }

    /** Replaces any pending turn. Each turn schedules the next unless something else was scheduled meanwhile. */
    private synchronized void schedule(long delayMs, Step step) {
        if (stopped || worker == null) return;
        if (pending != null) pending.cancel(false);
        int mine = ++generation;
        try {
            pending = worker.schedule(() -> run(step, mine), Math.max(0, delayMs), TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException stopping) {
            pending = null;
        }
    }

    private synchronized void cancel() {
        generation++;
        if (pending != null) pending.cancel(false);
        pending = null;
    }

    private synchronized int currentGeneration() { return generation; }

    /** Starts the time per photo over, or loads the first one. */
    private void resume() {
        Config c = config;
        if (c != null && active && screenOn && !held && talking == 0) schedule(stage.scene().current == null ? 0 : time(c), Step.NEXT);
    }

    private void swiped(Runnable work) {
        swipes.incrementAndGet();
        onWorker(() -> {
            swipes.decrementAndGet();
            work.run();
        });
    }

    /** Worker thread. Catches up with a slide the view already turned to. */
    private void follow(Stage.Layer to) {
        Config c = config;
        if (c == null) return;
        // Quick swipes may be several slides ahead of what this thread has seen.
        int turns = 0;
        for (int i = 0; i <= READY + READY_BACK && turns == 0 && deck.peek(0) != to.slide; i++) {
            turns = deck.peek(i) == to.slide ? i : deck.peek(-i) == to.slide ? -i : 0;
        }
        if (turns != 0) {
            deck.move(turns);
            shown = to;
            loaded.put(to.slide, to);
            seen(to.slide);
        }
        stage.followed();
        // The view ignores this while it is further ahead, and otherwise it is what it shows already.
        if (shown != null) stage.show(Stage.Scene.slide(null, shown, 0, 0, c.focus));
        resume();
        prepare(c);
    }

    /** Starts the time for the next turn, unless something else was asked for since this one began. */
    private synchronized void scheduleAfter(int mine, long delayMs) {
        if (mine == generation) schedule(delayMs, Step.NEXT);
    }

    /** Worker thread. One turn: show a photo, get the one after it ready, and check the album when it is time. */
    private void run(Step step, int mine) {
        Config c = config;
        if (stopped || c == null) return;
        long again = c.intervalMs;
        try {
            prepareStore(c);
            if (c.links.isEmpty()) {
                forget();
                stage.show(Stage.Scene.message("Paste your Google Photos album link in Kiosk Satellite, under Plugin Manager, Kiosk Photo Frame."));
                publishStatus();
                return;
            }
            if (!c.links.equals(albumFor)) {
                forget();
                albumFor = c.links;
                deck.album(store.loadAlbum(c.links));
                deck.shown(store.shown());
                if (deck.photos().isEmpty()) stage.show(Stage.Scene.message("Loading photos..."));
            }
            refreshAlbum(c);
            if (!deck.photos().isEmpty()) {
                show(step, c);
                if (albumError.startsWith(PROBLEM)) albumError = "";
                again = time(c);
            }
            failures = 0;
        } catch (IOException | RuntimeException | OutOfMemoryError | StackOverflowError problem) {
            if (stopped) return;
            albumError = PROBLEM + (problem.getMessage() == null ? problem.toString() : problem.getMessage()) + ".";
            if (shown == null) stage.show(Stage.Scene.message("Could not load photos. Trying again soon."));
            again = Math.min(30 * MINUTE, Math.max(c.intervalMs, (MINUTE / 2) << Math.min(failures++, 6)));
        } finally {
            if (!stopped) {
                publishStatus();
                // A display that is off or showing something else waits, except to get its first photo.
                if (active && screenOn && !held && talking == 0 || shown == null && !c.links.isEmpty() && !deck.photos().isEmpty()) scheduleAfter(mine, again);
            }
        }
    }

    /** Enough to go on with when the display has nothing to spare: a few slides ahead. Tests make them smaller. */
    long leastPhotos = 40L * 1024 * 1024, leastVideos = 80L * 1024 * 1024;

    /** Where this plugin may save, or null. */
    private File folder() {
        try {
            PluginHost h = host;
            return h == null ? null : new File(h.dataDirectory());
        } catch (RuntimeException | LinkageError unavailable) {
            // The slideshow works without saving.
            return null;
        }
    }

    private void prepareStore(Config c) {
        if (store == null) {
            File folder = folder();
            store = new Store(folder, space);
            videos.space = space;
            deck.again(store::again);
            videos.open(folder);
        }
        // Both share what the display can spare. Videos get most of it, because they take longer to download again.
        long spare = folder() == null ? Long.MAX_VALUE / 4 : space.applyAsLong(folder()) + store.bytes() + videos.taken() - Store.KEEP_FREE;
        store.limit(Math.min(c.storage, Math.max(leastPhotos, spare / 3)));
        videos.limit(Math.min(c.videoStorage, Math.max(leastVideos, spare - spare / 3)));
        stage.videos(c.videos ? photo -> videos.file(photo.id) : photo -> null);
    }

    private void forget() {
        deck.clear();
        albumFor = "";
        albumAt = 0;
        albumError = "";
        broken.clear();
        shown = null;
        loaded.clear();
        upcoming.clear();
        images.clear();
        places.clear();
        stage.around(Stage.Around.NONE);
    }

    /** Reads the album list on the other thread when it is due. */
    private void refreshAlbum(Config c) {
        if (loading || c == null || c.links.isEmpty() || now() - albumAt < c.refreshMs && now() >= albumAt) return;
        loading = true;
        String links = c.links;
        try {
            loader.execute(() -> {
                List<Album.Photo> found = new ArrayList<>();
                String problem = null;
                try {
                    Set<String> seen = new HashSet<>();
                    // Every link must load, so one that fails for a moment does not empty half the frame.
                    for (String link : Album.links(links)) {
                        for (Album.Photo photo : new Album(albumHttp).load(link)) if (seen.add(photo.id)) found.add(photo);
                    }
                } catch (IOException | RuntimeException | OutOfMemoryError | StackOverflowError failed) {
                    problem = failed instanceof java.net.UnknownHostException ? "no internet"
                        : failed.getMessage() == null ? failed.toString() : failed.getMessage();
                }
                String error = problem;
                onWorker(() -> albumLoaded(links, found, error));
            });
        } catch (RejectedExecutionException stopping) {
            loading = false;
        }
    }

    private void albumLoaded(String links, List<Album.Photo> found, String problem) {
        loading = false;
        Config c = config;
        if (c == null || !links.equals(c.links) || !links.equals(albumFor)) {
            // The links changed meanwhile.
            schedule(0, Step.REDRAW);
            return;
        }
        if (problem != null) {
            // Try again in ten minutes, or in one while there is nothing to show.
            albumAt = now() - c.refreshMs + (deck.photos().isEmpty() ? MINUTE : 10 * MINUTE);
            albumError = " The album could not be checked: " + problem + ".";
            if (deck.photos().isEmpty()) {
                stage.show(Stage.Scene.message("Could not load the album: " + problem));
                schedule(MINUTE + 1000, Step.NEXT);
            }
            publishStatus();
            return;
        }
        int before = deck.photos().size();
        albumAt = now();
        albumError = "";
        broken.clear();
        boolean first = before == 0;
        deck.album(found);
        if (first) deck.shown(store.shown());
        store.saveAlbum(links, found);
        // Photos taken out of the album leave the display too, unless so many are gone that Google may have slipped.
        if (found.size() * 2 >= before) {
            Set<String> ids = new HashSet<>();
            for (Album.Photo photo : found) ids.add(photo.id);
            store.keepOnly(ids);
            videos.keepOnly(ids);
            for (int turns = 1; deck.peek(turns) != null; ) {
                if (gone(deck.peek(turns), ids)) deck.drop(deck.peek(turns)); else turns++;
            }
            if (shown != null && gone(shown.slide, ids)) {
                deck.drop(shown.slide);
                schedule(0, Step.NEXT);
            }
        }
        if (shown == null) schedule(0, Step.NEXT);
        publishStatus();
    }

    private static boolean gone(Deck.Slide slide, Set<String> ids) {
        return !ids.contains(slide.first.id) || slide.second != null && !ids.contains(slide.second.id);
    }

    private boolean offline() { return now() < offlineUntil; }

    private void show(Step step, Config c) throws IOException {
        boolean turned = shown != null && shown.second != null && (shown.stacked == wideScreen(c) || !c.pairs);
        if (turned) {
            // Pairs made for the other orientation make no sense any more.
            deck.forgetTrail();
            loaded.clear();
            step = Step.TURN;
        } else if (!size().equals(loadedFor)) {
            loaded.clear();
            // Neither do the ones still waiting in line.
            for (int turns = 1; deck.peek(turns) != null; ) {
                Deck.Slide slide = deck.peek(turns);
                if (slide.second != null && slide.first.tall() != wideScreen(c)) deck.drop(slide); else turns++;
            }
        }
        loadedFor = size();
        if (step == Step.REDRAW && shown != null) {
            // Settings that change how it looks apply to the photos already loaded.
            recaption(c);
            prepare(c);
            return;
        }
        boolean hear = step == Step.SOUND;
        if (hear) {
            // Someone who asked a moment too late means the video that just ended. Without one, the next video is heard.
            Deck.Slide now = shown == null ? null : shown.slide, before = deck.peek(-1);
            if (now != null && now.first.video) {
                hear(now);
                return;
            }
            step = before != null && before.first.video ? Step.BACK : Step.VIDEO;
        }
        if (step == Step.LAST_VIDEO) {
            int turns = -1;
            while (deck.peek(turns) != null && !deck.peek(turns).first.video) turns--;
            if (deck.peek(turns) == null) return;
            deck.move(turns + 1);
            step = Step.BACK;
        }
        boolean back = step == Step.BACK || step == Step.TURN_BACK, fade = step == Step.NEXT || step == Step.BACK;
        Stage.Layer next = null;
        if (step == Step.VIDEO) {
            pickVideos(c);
            Album.Photo video = readyVideo();
            if (video == null && !upcoming.isEmpty()) video = upcoming.get(0);
            if (video == null) return;
            upcoming.remove(video);
            next = load(new Deck.Slide(video, null), c);
            deck.insert(1, next.slide);
            loaded.put(next.slide, next);
            fade = true;
        }
        while (next == null) {
            Deck.Slide slide = deck.peek(back ? -1 : 1);
            // Nothing earlier to go back to.
            if (slide == null && back) return;
            next = slide == null ? fresh(c) : layer(slide, c);
        }
        deck.move(back ? -1 : 1);
        stage.show(Stage.Scene.slide(shown, next, now(), fade ? c.fadeMs : 0, c.focus));
        shown = next;
        seen(shown.slide);
        if (hear && shown.slide.first.video) hear(shown.slide);
        prepare(c);
    }

    /** Lets a video be heard, after the assistant has said its piece. */
    private void hear(Deck.Slide slide) {
        if (talking > 0) soon = slide; else unmute(slide);
    }

    /** Remembers what was on screen, also after a restart. */
    private void seen(Deck.Slide slide) {
        store.shown(slide.first.id);
        if (slide.second != null) store.shown(slide.second.id);
    }

    /** Writes the captions of the slides already loaded again. */
    private void recaption(Config c) {
        shown = shown.captions(captions(shown.slide, c));
        for (Map.Entry<Deck.Slide, Stage.Layer> entry : loaded.entrySet()) entry.setValue(entry.getValue().captions(captions(entry.getKey(), c)));
        loaded.put(shown.slide, shown);
        stage.show(Stage.Scene.slide(null, shown, 0, 0, c.focus));
        around();
    }

    /** Lets go of slides far from the one on screen, tells the view what is ready, and gets more ready. */
    private void prepare(Config c) {
        Set<Deck.Slide> near = Collections.newSetFromMap(new IdentityHashMap<Deck.Slide, Boolean>());
        for (int turns = -READY_BACK; turns <= ready(); turns++) if (deck.peek(turns) != null) near.add(deck.peek(turns));
        loaded.keySet().retainAll(near);
        around();
        fill();
    }

    private void note(String line) {
        PluginHost h = host;
        try {
            if (h != null) h.log(line);
        } catch (RuntimeException stopping) {
            // Only a note.
        }
    }

    /** How many slides ahead to keep loaded on a screen of this size. */
    private int ready() {
        int[] box = box();
        return Math.min(planned, (int) Math.max(3, Math.min(READY, READY_BYTES / (4L * box[0] * box[1]))));
    }

    /** Works on what is missing one slide at a time, so swipes and timed turns never wait for more than one. */
    private void fill() {
        if (filling) return;
        filling = true;
        onWorker(this::fillOne);
    }

    /** Nothing is being loaded. For tests. */
    boolean idle() { return !filling && swipes.get() == 0; }

    private void fillOne() {
        Config c = config;
        boolean more = false;
        // A swipe that is waiting comes first, and starts this again when it is done.
        if (c != null && shown != null && !deck.photos().isEmpty() && swipes.get() == 0) {
            try {
                more = fillNext(c);
            } catch (IOException | RuntimeException | OutOfMemoryError later) {
                // The next turn tries again.
            }
            around();
        }
        if (more) onWorker(this::fillOne);
        else {
            filling = false;
            wantVideos(c);
            publishStatus();
        }
    }

    /** Gets the most urgent missing slide ready. False when there is nothing left to do. */
    private boolean fillNext(Config c) throws IOException {
        int ready = ready();
        for (int i = 1; i <= ready; i++) {
            for (int turns : new int[] {i, -i}) {
                Deck.Slide slide = turns < -READY_BACK ? null : deck.peek(turns);
                if (slide == null || loaded.containsKey(slide)) continue;
                layer(slide, c);
                return true;
            }
            // Something to swipe to comes before anything else.
            if (i > deck.ahead()) break;
        }
        if (deck.ahead() >= 2 && placeVideo(c)) return true;
        // Without saving, only what fits in memory is worth choosing now.
        if (deck.ahead() >= (c.storage > 0 ? Math.max(planned, ready) : ready)) return false;
        fresh(c);
        if (deck.ahead() > ready) loaded.remove(deck.peek(deck.ahead()));
        return true;
    }

    /** Gives a downloaded video the first place in line that is far enough from other videos. */
    private boolean placeVideo(Config c) throws IOException {
        pickVideos(c);
        Album.Photo video = readyVideo();
        if (video == null) return false;
        int at = Math.min(3, deck.ahead());
        for (int turns = at + c.videoEvery - 1; turns > at - c.videoEvery; turns--) {
            // Start over beyond the last video in the way.
            if (deck.peek(turns) != null && deck.peek(turns).first.video) {
                at = turns + c.videoEvery;
                turns = at + c.videoEvery;
            }
        }
        if (at > deck.ahead() + 1) return false;
        upcoming.remove(video);
        Stage.Layer layer = load(new Deck.Slide(video, null), c);
        if (looks.repeats(video, layer.first.look)) return true;
        looks.add(video, layer.first.look);
        deck.insert(at, layer.slide);
        if (at <= ready()) loaded.put(layer.slide, layer);
        return true;
    }

    /** Keeps a few videos picked. The first may be one that is here already, so that it need not be waited for. */
    private void pickVideos(Config c) {
        for (Album.Photo video : new ArrayList<>(upcoming)) {
            if (c.videos && !videos.failed(video.id)) continue;
            upcoming.remove(video);
            // It keeps its turn for later this round.
            deck.giveBack(video);
        }
        while (c.videos && upcoming.size() < VIDEOS_READY) {
            boolean only = offline() || metered, first = upcoming.isEmpty() && readyFirst;
            readyFirst = false;
            Predicate<Album.Photo> usable = video -> !broken.contains(video.id) && !videos.failed(video.id) && !waiting(video.id)
                && (!only && !first || videos.has(video.id) && (!only || store.has(video.id)));
            Album.Photo video = first ? deck.unshownVideo(usable) : deck.video(now(), TimeZone.getDefault(), c.share, c.days, usable);
            if (video == null && first) continue;
            if (video == null) break;
            upcoming.add(video);
        }
        wantVideos(c);
    }

    private boolean waiting(String id) {
        for (Album.Photo video : upcoming) if (video.id.equals(id)) return true;
        for (int turns = -1; turns <= deck.ahead(); turns++) if (deck.peek(turns) != null && deck.peek(turns).holds(id)) return true;
        return false;
    }

    private Album.Photo readyVideo() {
        for (Album.Photo video : upcoming) if (videos.has(video.id)) return video;
        return null;
    }

    private void around() {
        if (shown == null) return;
        List<Stage.Layer> before = new ArrayList<>(), after = new ArrayList<>();
        Stage.Layer layer;
        for (int i = 1; (layer = loaded.get(deck.peek(i))) != null; i++) after.add(layer);
        for (int i = 1; (layer = loaded.get(deck.peek(-i))) != null; i++) before.add(layer);
        stage.around(new Stage.Around(shown, before, after));
    }

    /** Gets the videos of the slides in line, the soonest first, and then the ones waiting for a place. */
    private void wantVideos(Config c) {
        List<Album.Photo> near = new ArrayList<>();
        if (c != null && c.videos) {
            for (int turns = 0; turns <= Math.max(1, deck.ahead()); turns++) {
                Deck.Slide slide = deck.peek(turns);
                if (slide != null && slide.first.video) near.add(slide.first);
            }
            near.addAll(upcoming);
            Deck.Slide last = deck.peek(-1);
            if (last != null && last.first.video) near.add(last.first);
        }
        videos.want(near);
    }

    /** The photos that may be picked: without the internet only what is saved here. */
    private Predicate<Album.Photo> usable() {
        return photo -> !broken.contains(photo.id) && (!offline() || store.has(photo.id));
    }

    /** A slide from the line, loaded. Null when it can no longer be shown, which takes it out of the line. */
    private Stage.Layer layer(Deck.Slide slide, Config c) {
        Stage.Layer layer = loaded.get(slide);
        if (layer != null) return layer;
        try {
            layer = load(slide, c);
        } catch (IOException missing) {
            deck.drop(slide);
            return null;
        }
        if (layer.slide != slide) deck.replace(slide, layer.slide);
        loaded.put(layer.slide, layer);
        return layer;
    }

    /** Loads a slide nobody has seen and puts it last in line, skipping photos that will not load. */
    private Stage.Layer fresh(Config c) throws IOException {
        IOException problem = null;
        int repeats = 0;
        for (int attempt = 0; attempt < 6; attempt++) {
            if (stopped) throw new IOException("Stopping");
            Predicate<Album.Photo> usable = usable();
            Deck.Slide slide = deck.draw(now(), TimeZone.getDefault(), c.share, c.days, c.pairs && known() ? wideScreen(c) : null, usable);
            if (slide == null) break;
            try {
                Stage.Layer layer = different(load(slide, c), usable, c);
                // A near copy of a photo already shown is passed over, unless there seems to be nothing else.
                if (layer.second == null && looks.repeats(layer.slide.first, layer.first.look) && repeats++ < 12) {
                    attempt--;
                    continue;
                }
                looks.add(layer.slide.first, layer.first.look);
                if (layer.second != null) looks.add(layer.slide.second, layer.second.look);
                deck.add(layer.slide);
                loaded.put(layer.slide, layer);
                return layer;
            } catch (IOException failed) {
                problem = failed;
            }
        }
        if (offline()) throw new IOException("no internet, and no photos saved on this display yet");
        throw problem != null ? problem : new IOException("no photo could be loaded");
    }

    /** Swaps the partner in a pair of near copies for another, or shows one photo alone when no partner will do. */
    private Stage.Layer different(Stage.Layer layer, Predicate<Album.Photo> usable, Config c) throws IOException {
        for (int attempt = 0; layer.second != null && attempt < 5; attempt++) {
            Album.Photo first = layer.slide.first, second = layer.slide.second;
            boolean firstOld = looks.repeats(first, layer.first.look), secondOld = looks.repeats(second, layer.second.look);
            boolean copy = Looks.copy(first, layer.first.look, second, layer.second.look);
            if (!firstOld && !secondOld && !copy && !Looks.dull(first, layer.first.look, second, layer.second.look)) return layer;
            Album.Photo keep = firstOld ? second : first, leave = firstOld ? first : second;
            // Different enough to be worth showing, only not here.
            if (!copy && !firstOld && !secondOld) deck.giveBack(leave);
            // The one put back is the closest in time, so it would be picked again.
            Set<String> tried = triedWith(keep.id, leave.id);
            Album.Photo other = attempt == 4 ? null : deck.another(keep, !layer.stacked, photo -> !tried.contains(photo.id) && usable.test(photo));
            layer = load(new Deck.Slide(keep, other), c);
        }
        triedFor = "";
        return layer;
    }

    private Set<String> triedWith(String keep, String leave) {
        if (!triedFor.equals(keep)) {
            tried.clear();
            triedFor = keep;
        }
        tried.add(leave);
        return tried;
    }

    /** Loads a slide's photos. If one of a pair fails, the other shows alone. */
    private Stage.Layer load(Deck.Slide slide, Config c) throws IOException {
        int[] box = box();
        if (slide.second != null) {
            boolean upright = !wideScreen(c);
            int[] half = upright ? new int[] {box[0], Math.max(1, box[1] / 2)} : new int[] {Math.max(1, box[0] / 2), box[1]};
            fetch(slide.first, half, true, c);
            fetch(slide.second, half, true, c);
        } else fetch(slide.first, box, cropped(slide.first, box) <= c.cropLimit, c);
        if (slide.second != null) {
            boolean stacked = !wideScreen(c);
            int[] half = stacked ? new int[] {box[0], Math.max(1, box[1] / 2)} : new int[] {Math.max(1, box[0] / 2), box[1]};
            Stage.Picture first = null, second = null;
            IOException problem = null;
            try {
                first = picture(slide.first, half, true);
            } catch (IOException failed) {
                problem = failed;
            }
            try {
                second = picture(slide.second, half, true);
            } catch (IOException failed) {
                problem = failed;
            }
            if (first != null && second != null) return new Stage.Layer(slide, first, second, stacked, captions(slide, c));
            if (first == null && second == null) throw problem;
            slide = new Deck.Slide(first != null ? slide.first : slide.second, null);
        }
        Album.Photo photo = slide.first;
        return new Stage.Layer(slide, picture(photo, box, cropped(photo, box) <= c.cropLimit), null, false, captions(slide, c));
    }

    /** The share of a photo that filling the box would cut away, 0 to 1. */
    static double cropped(Album.Photo photo, int[] box) {
        if (photo.width <= 0 || photo.height <= 0) return 0;
        double shape = (double) photo.width / photo.height, area = (double) box[0] / box[1];
        return 1 - Math.min(shape / area, area / shape);
    }

    /** The size to ask for. */
    private static int[] size(Album.Photo photo, int[] box, boolean fill) {
        if (!fill || photo.width <= 0 || photo.height <= 0) return box;
        // Cover the box: the short side fills it and the rest is cropped.
        double scale = Math.min(1, Math.max((double) box[0] / photo.width, (double) box[1] / photo.height));
        return new int[] {Math.max(1, (int) Math.ceil(photo.width * scale)), Math.max(1, (int) Math.ceil(photo.height * scale))};
    }

    /** Asks for a photo and its place now, to be picked up in a moment. */
    private void fetch(Album.Photo photo, int[] box, boolean fill, Config c) {
        if (offline() || stopped) return;
        try {
            int[] size = size(photo, box, fill);
            String url = Album.sized(photo, size[0], size[1]);
            if (!store.has(photo.id, size[0], size[1]) && !images.containsKey(url)) {
                images.put(url, fetchers.submit(() -> http.request(url, null, MAX_IMAGE_BYTES)));
            }
            if ((c.places || c.occasions) && unknown(photo) && !places.containsKey(photo.id)) {
                places.put(photo.id, fetchers.submit(() -> Places.ask(http, photo)));
            }
        } catch (RejectedExecutionException stopping) {
            // Asked for one by one instead.
        }
    }

    private static <T> T answer(Future<T> coming) throws IOException {
        try {
            return coming.get();
        } catch (InterruptedException stopping) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted");
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof IOException) throw (IOException) failed.getCause();
            throw new IOException(String.valueOf(failed.getCause()));
        }
    }

    /** One photo, from this display if it is saved here, otherwise from Google. */
    private Stage.Picture picture(Album.Photo photo, int[] box, boolean fill) throws IOException {
        int[] size = size(photo, box, fill);
        int width = size[0], height = size[1];
        Stage.Picture saved = saved(photo, width, height, fill, offline());
        if (saved != null) return saved;
        if (offline()) throw new IOException("no internet");
        Http.Response response;
        try {
            String url = Album.sized(photo, width, height);
            Future<Http.Response> coming = images.remove(url);
            try {
                response = coming != null ? answer(coming) : http.request(url, null, MAX_IMAGE_BYTES);
            } catch (SocketTimeoutException stuck) {
                // One slow answer does not mean the internet is gone.
                response = http.request(url, null, MAX_IMAGE_BYTES);
            }
        } catch (IOException unreachable) {
            if (!stopped) offlineUntil = now() + OFFLINE_MS;
            saved = saved(photo, width, height, fill, true);
            if (saved != null) return saved;
            throw unreachable;
        }
        if (response.status != 200) {
            if (response.status == 429 || response.status >= 500) offlineUntil = now() + OFFLINE_MS;
            else {
                broken.add(photo.id);
                // Several in a row mean Google changed the photos' addresses, which the album list renews.
                if (broken.size() % 5 == 0 && now() - albumAt > 10 * MINUTE) albumAt = 0;
            }
            saved = saved(photo, width, height, fill, true);
            if (saved != null) return saved;
            throw new IOException("Google Photos returned HTTP " + response.status + " for a photo");
        }
        Stage.Picture picture;
        try {
            picture = decoder.decode(response.body, width, height, fill);
        } catch (IOException unreadable) {
            broken.add(photo.id);
            throw unreadable;
        }
        store.write(photo.id, width, height, response.body);
        return picture;
    }

    private Stage.Picture saved(Album.Photo photo, int width, int height, boolean fill, boolean anySize) {
        byte[] image = store.read(photo.id, width, height, anySize);
        if (image == null) return null;
        try {
            return decoder.decode(image, width, height, fill);
        } catch (IOException damaged) {
            store.remove(photo.id);
            return null;
        }
    }

    /** What the photos are of, who is in them, and when and where they were taken. */
    private List<String> captions(Deck.Slide slide, Config c) {
        List<String> events = new ArrayList<>(), details = new ArrayList<>();
        Notes n = c.notes.isEmpty() ? Notes.NONE : notes;
        for (Album.Photo photo : slide.second == null ? Collections.singletonList(slide.first)
            : java.util.Arrays.asList(slide.first, slide.second)) {
            Places at = c.places || c.occasions ? about(photo) : new Places("", "");
            String event = "";
            if (c.occasions) {
                event = !at.description.isEmpty() ? at.description : n.event(photo);
                if (event.isEmpty() && n.dated(photo)) event = Holidays.on(photo.day());
            }
            events.add(event);
            details.add(Overlay.caption(n.names(photo),
                Overlay.caption(photo, c.dates && n.dated(photo), c.places ? Places.city(at.place) : "")));
        }
        return Overlay.lines(events, details);
    }

    private boolean unknown(Album.Photo photo) {
        return store.place(photo.id) == null || Math.abs(now() - store.asked(photo.id)) > ASK_AGAIN_MS;
    }

    /** The place and description, asked for again every few days since they can be added or corrected in Google Photos. */
    private Places about(Album.Photo photo) {
        Places known = store.place(photo.id);
        Future<Places> coming = places.remove(photo.id);
        if (coming != null || unknown(photo) && !offline()) {
            try {
                store.place(photo.id, coming != null ? answer(coming) : Places.ask(http, photo), now());
                return store.place(photo.id);
            } catch (IOException | RuntimeException later) {
                // What is known still stands.
            }
        }
        return known == null ? new Places("", "") : known;
    }

    private boolean known() { return stage.width() > 0 || screenWidth > 0 && screenHeight > 0; }

    /** True when the display is wider than tall, which pairs vertical photos side by side. */
    private boolean wideScreen(Config c) {
        int[] size = screen();
        return size[0] >= size[1];
    }

    private int[] screen() {
        if (stage.width() > 0) return new int[] {stage.width(), stage.height()};
        return screenWidth > 0 && screenHeight > 0 ? new int[] {screenWidth, screenHeight} : new int[] {1280, 800};
    }

    private String size() { return screen()[0] + "x" + screen()[1]; }

    private int[] box() {
        int[] size = screen();
        double scale = Math.min(1, (double) MAX_SIDE / Math.max(size[0], size[1]));
        return new int[] {Math.max(1, (int) Math.round(size[0] * scale)), Math.max(1, (int) Math.round(size[1] * scale))};
    }

    /** The display's free space. Tests replace it. */
    ToLongFunction<File> space = File::getUsableSpace;

    /** The current time. Tests replace it. */
    long now() { return System.currentTimeMillis(); }

    /** The line on the plugin's settings page. */
    private void publishStatus() {
        PluginHost h = host;
        Config c = config;
        if (h == null || c == null || stopped) return;
        StringBuilder text = new StringBuilder();
        if (c.links.isEmpty()) text.append("Paste your album link to start.");
        else if (deck.photos().isEmpty()) text.append(loading ? "Reading the album." : "No photos yet.");
        else {
            int moving = 0;
            for (Album.Photo photo : deck.photos()) if (photo.video) moving++;
            text.append(String.format(Locale.getDefault(), moving > 0 ? "%,d photos and %,d videos." : "%,d photos.", deck.photos().size() - moving, moving));
            if (c.share > 0) text.append(String.format(Locale.getDefault(), " %,d from around today.", deck.around(now(), TimeZone.getDefault(), c.days)));
            if (store != null && c.storage > 0) {
                text.append(String.format(Locale.getDefault(), " %,d saved on this display (%,d MB).", store.count(), store.bytes() / (1024 * 1024)));
            }
            text.append(String.format(Locale.getDefault(), " %d slides ready.", Math.max(0, deck.ahead())));
            if (c.videos && videos.count() > 0) {
                text.append(String.format(Locale.getDefault(), videos.count() == 1 ? " %,d video saved (%,d MB)." : " %,d videos saved (%,d MB).", videos.count(), videos.bytes() / (1024 * 1024)));
            }
            if (c.videos && videos.full()) text.append(" No room on this display for new videos.");
            if (!c.notes.isEmpty() && notes.size() > 0) text.append(String.format(Locale.getDefault(), " Names and events for %,d.", notes.size()));
            if (albumAt > 0 && albumError.isEmpty()) {
                text.append(" Album checked at ").append(DateFormat.getTimeInstance(DateFormat.SHORT, Locale.getDefault()).format(new Date(albumAt))).append('.');
            }
            if (offline()) text.append(" No internet, showing saved photos.");
        }
        text.append(albumError);
        synchronized (readingsLock) {
            text.append(Readings.problem("Weather", c.weather, followed.get(c.weather)));
            text.append(Readings.problem("Garage door", c.door, followed.get(c.door)));
            text.append(Readings.problem("Door lock", c.lock, followed.get(c.lock)));
            text.append(Readings.problem("Names and events", c.notes, followed.get(c.notes)));
            // An empty status is the usual, quiet state, so only a missing sensor is worth a word.
            Map<String, Object> house = followed.get(c.house);
            if (house != null && !"available".equals(house.get("status"))) text.append(Readings.problem("House status", c.house, house));
        }
        String line = text.length() > 900 ? text.substring(0, 900) : text.toString();
        if (line.equals(lastStatus)) return;
        lastStatus = line;
        try {
            h.status(line, !albumError.isEmpty() && deck.photos().isEmpty());
        } catch (RuntimeException stopping) {
            // Only a note.
        }
    }
}

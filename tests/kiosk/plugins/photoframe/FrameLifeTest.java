// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import me.jxl.kiosk.plugins.OverlayFactory;
import me.jxl.kiosk.plugins.PluginHost;

/** The plugin from start to stop, with a pretend kiosk, internet and clock. */
final class FrameLifeTest {
    private FrameLifeTest() {}

    static class Net implements Http {
        volatile boolean down;
        volatile int photoStatus = 200;
        volatile String[] items;
        final List<String> photos = new CopyOnWriteArrayList<>();
        final List<String> albums = new CopyOnWriteArrayList<>();
        final List<String> places = new CopyOnWriteArrayList<>();

        final List<String> saves = new CopyOnWriteArrayList<>();

        /** The large copy is missing, as for small old videos. */
        @Override public void save(String url, File file, long max) throws IOException {
            if (down) throw new java.net.UnknownHostException("offline");
            saves.add(url);
            if (url.endsWith("=m22")) throw new IOException("HTTP 404");
            byte[] bytes = new byte[5000];
            System.arraycopy("....ftypmp42".getBytes(StandardCharsets.UTF_8), 0, bytes, 0, 12);
            java.nio.file.Files.write(file.toPath(), bytes);
        }

        @Override public Response request(String url, String form, int max) throws IOException {
            if (down) throw new java.net.UnknownHostException("offline");
            if (url.equals(FrameTest.LINK)) return new Response(200, FrameTest.SHARE, new byte[0]);
            if (url.endsWith("snAcKc")) { albums.add(url); return new Response(200, url, FrameTest.page(null, items)); }
            if (url.endsWith("fDcn4b")) {
                places.add(form);
                String inner = "[[1,2,3,4,5,6,7,8,9,10,11,12,13,[null,null,[[null,[[\"Houston, TX\",null,1]]]]]]]";
                return new Response(200, url, (")]}'\n[[\"wrb.fr\",\"fDcn4b\"," + Json.quote(inner) + "]]").getBytes(StandardCharsets.UTF_8));
            }
            photos.add(url);
            return new Response(photoStatus, url, new byte[1000]);
        }
    }

    static final class Host implements PluginHost {
        final File dir;
        final List<String> commands = new CopyOnWriteArrayList<>();
        final List<String> events = new CopyOnWriteArrayList<>();
        volatile String status = "";
        volatile SlideView.Factory factory;
        volatile boolean touch, closes, music;
        volatile double volume = 60;
        volatile String art = "one";
        final List<Map<String, Object>> calls = new CopyOnWriteArrayList<>();

        Host(File dir) { this.dir = dir; }
        @Override public void publishScreensaverView(String key, String title, OverlayFactory f, boolean touch, boolean alarms, boolean closes) {
            factory = (SlideView.Factory) f; this.touch = touch; this.closes = closes;
        }
        @Override public void subscribe(String event) { events.add(event); }
        @Override public void unsubscribe(String event) { events.remove(event); }
        @Override public void executeCommand(String command, Map<String, Object> arguments, CommandCallback callback) {
            commands.add(command);
            Map<String, Object> info = new HashMap<>();
            if (command.equals("setVolume")) volume = Double.parseDouble((String) arguments.get("percent"));
            if (command.equals("getVolume")) { callback.onResult(true, volume, null); return; }
            if (command.equals("getNowPlaying")) { callback.onResult(true, Collections.singletonMap("playing", music), null); return; }
            if (command.equals("getPlayerArtwork")) { callback.onResult(art != null, art == null ? null : Collections.singletonMap("data", art), null); return; }
            if (command.equals("getLightLevel")) { callback.onResult(true, Collections.singletonMap("lux", 0.7), null); return; }
            info.put("screenWidth", 1280); info.put("screenHeight", 800);
            callback.onResult(true, command.equals("getDeviceInfo") ? info : false, null);
        }
        @Override public void haCall(Map<String, Object> message, CommandCallback callback) { calls.add(message); callback.onResult(false, null, "unreachable: x"); }
        @Override public String assetPath(String name) { return name; }
        @Override public String dataDirectory() { return dir.getPath(); }
        @Override public void status(String message, boolean error) { status = message; }
        @Override public void showWindow(String a, String b, String c) { throw new AssertionError("No window"); }
        @Override public void hideWindow() {}
        @Override public void log(String message) {}
    }

    static final class Screen implements Stage.Display {
        final List<Stage.Scene> scenes = new CopyOnWriteArrayList<>();
        volatile Stage.Hud hud;
        @Override public void show(Stage.Scene scene) { scenes.add(scene); }
        volatile Stage.Around around = Stage.Around.NONE;
        @Override public void hud(Stage.Hud next) { hud = next; }
        @Override public void around(Stage.Around next) { around = next; }
        volatile float lux;
        @Override public void light(float now) { lux = now; }
        boolean ready() { Stage.Around a = around; return last().current != null && a.center != null && a.center.slide == last().current.slide && a.after != null; }
        Stage.Scene last() { return scenes.get(scenes.size() - 1); }
        String ids() { return ids(last()); }
        static String ids(Stage.Scene s) { return s.current == null ? s.message : s.current.slide.first.id + (s.current.second == null ? "" : "+" + s.current.slide.second.id); }
    }

    static final Stage.Decoder DECODER = (image, w, h, fill) -> new Stage.Picture(null, null, w, h, fill, null);

    static PhotoFramePlugin plugin(Net net, AtomicLong skip) {
        PhotoFramePlugin plugin = new PhotoFramePlugin(net, net, net, DECODER, new Random(5)) { @Override long now() { return System.currentTimeMillis() + skip.get(); } };
        plugin.planned = 3;
        return plugin;
    }

    static Map<String, Object> settings() {
        Map<String, Object> s = new HashMap<>();
        s.put("albumLinks", FrameTest.LINK);
        s.put("interval", 600);
        s.put("weatherEntity", "weather.home");
        return s;
    }

    static void next(PhotoFramePlugin plugin, Screen screen, String command) throws Exception {
        Stage.Layer before = screen.last().current;
        plugin.execute(command, Collections.<String, Object>emptyMap());
        FrameTest.await(() -> screen.last().current != null && screen.last().current.slide != before.slide, command + " changes the photo");
    }

    /** Every photo has a twin that looks the same. */
    static void twins() throws Exception {
        File dir = FrameTest.temp();
        Net net = new Net() {
            @Override public Response request(String url, String form, int max) throws IOException {
                Response response = super.request(url, form, max);
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("N(\\d+)x").matcher(url);
                return m.find() ? new Response(200, url, new byte[] {(byte) (Integer.parseInt(m.group(1)) / 2)}) : response;
            }
        };
        String[] items = new String[80];
        for (int i = 0; i < 80; i++) items[i] = FrameTest.item("N" + i + "x", 3000, 4000, FrameTest.date(2020 + i / 20, 3, 1 + i / 2 % 10, 5 + i % 2), "");
        net.items = items;
        Stage.Decoder decoder = (image, w, h, fill) -> new Stage.Picture(null, null, w, h, fill, FrameTest.look(image[0], 0, 0));
        PhotoFramePlugin plugin = new PhotoFramePlugin(net, net, net, decoder, new Random(5));
        Host host = new Host(dir);
        plugin.start(host, settings());
        Screen screen = new Screen();
        plugin.stage.attach(screen);
        plugin.stage.resized(1280, 800);
        FrameTest.await(() -> screen.last().current != null && screen.last().current.second != null, "A pair shows");
        Set<Integer> looks = new HashSet<>();
        for (int i = 0; i < 14; i++) {
            Deck.Slide slide = screen.last().current.slide;
            for (Album.Photo photo : slide.second == null ? Arrays.asList(slide.first) : Arrays.asList(slide.first, slide.second)) {
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("N(\\d+)x").matcher(photo.url);
                FrameTest.check(m.find() && looks.add(Integer.parseInt(m.group(1)) / 2), "A twin came up in turn " + i);
            }
            next(plugin, screen, "next");
        }
        plugin.stop();
    }

    /** A display short of space still goes through every video, replacing old files, and a restart does not begin again. */
    static void littleSpace() throws Exception {
        File dir = FrameTest.temp();
        try {
            Net net = new Net();
            String[] items = new String[80];
            for (int i = 0; i < 80; i++) items[i] = FrameTest.item("N" + i + "x", 4000, 3000, FrameTest.date(2020, 3, 1 + i % 20, 5), i % 4 == 0 ? ",{\"76647426\":[9000]}" : "");
            net.items = items;
            File films = new File(dir, "videos"), stills = new File(dir, "photos");
            // What is saved takes from the space there is, of which 40 KB may be used: 13 KB for photos and 27 KB for videos.
            java.util.function.ToLongFunction<File> space = folder -> {
                long used = 0;
                for (File in : new File[] {films, stills}) {
                    File[] files = in.listFiles();
                    if (files != null) for (File file : files) used += file.length();
                }
                return Store.KEEP_FREE + 40_000 - used;
            };
            Set<String> seen = new HashSet<>();
            for (int start = 0; start < 2; start++) {
                Host host = new Host(dir);
                PhotoFramePlugin plugin = plugin(net, new AtomicLong());
                plugin.space = space;
                plugin.leastPhotos = plugin.leastVideos = 0;
                Map<String, Object> settings = settings();
                settings.put("videoShare", "1 in 3");
                plugin.start(host, settings);
                Screen screen = new Screen();
                plugin.stage.attach(screen);
                plugin.stage.resized(1280, 800);
                FrameTest.await(() -> screen.last().current != null, "A slide shows");
                for (int i = 0; i < 400 && seen.size() < (start == 0 ? 10 : 18); i++) {
                    Album.Photo photo = screen.last().current.slide.first;
                    if (photo.video) FrameTest.check(seen.add(photo.id), "Start " + start + ": a video came back after only " + seen.size() + " of 20");
                    FrameTest.await(plugin::idle, "Settled");
                    Thread.sleep(5);
                    next(plugin, screen, "next");
                }
                FrameTest.check(seen.size() >= (start == 0 ? 10 : 18), "Start " + start + ": only " + seen.size() + " of 20 videos came up. " + host.status);
                FrameTest.await(plugin::idle, "Settled");
                FrameTest.check(films.listFiles().length <= 6 && films.listFiles().length > 1, "Old videos made way: " + films.listFiles().length);
                FrameTest.check(space.applyAsLong(dir) >= Store.KEEP_FREE - 5000, "Room is left for updates: " + (space.applyAsLong(dir) - Store.KEEP_FREE));
                plugin.stop();
            }
        } finally {
            FrameTest.delete(dir);
        }
    }

    /** Which copy is taken: 720p when it is small enough, else 360p, else the large one after all. */
    static void copies() throws Exception {
        String[] cases = {"1/9", "99/9", "99/0", "0/9"}, wanted = {"=m22", "=m18", "=m22", "=m18"};
        for (int i = 0; i < cases.length; i++) {
            File dir = FrameTest.temp();
            long big = Long.parseLong(cases[i].split("/")[0]) * 1024 * 1024, small = Long.parseLong(cases[i].split("/")[1]) * 1024 * 1024;
            List<String> took = new CopyOnWriteArrayList<>();
            Http http = new Http() {
                @Override public Response request(String url, String form, int max) { throw new AssertionError(); }
                @Override public void abort() {}
                @Override public void save(String url, File file, long max) throws IOException {
                    long size = url.endsWith("=m22") ? big : small;
                    if (size == 0 || size > max) throw new IOException("No");
                    java.nio.file.Files.write(file.toPath(), "....ftypmp42".getBytes(StandardCharsets.UTF_8));
                    took.add(url.substring(url.length() - 4));
                }
            };
            Videos videos = new Videos(http, () -> true, () -> { });
            videos.space = folder -> 4L * Store.KEEP_FREE;
            videos.open(dir);
            videos.limit(1L << 30);
            Album.Photo video = new Album.Photo(FrameTest.id("V" + i + "x"), FrameTest.LH3 + "v", 4000, 3000, 5, 0, FrameTest.KEY, true);
            videos.want(Collections.singletonList(video));
            FrameTest.await(() -> videos.has(video.id), "Case " + cases[i]);
            FrameTest.check(took.equals(Collections.singletonList(wanted[i])), "Case " + cases[i] + " took " + took);
            videos.stop();
            FrameTest.delete(dir);
        }
    }

    /** Videos: fetched ahead, given their own time, heard only when asked, and the door window's one command. */
    static void videos() throws Exception {
        File dir = FrameTest.temp();
        try {
            Net net = new Net();
            String[] items = new String[40];
            for (int i = 0; i < 40; i++) items[i] = FrameTest.item("N" + i + "x", 4000, 3000, FrameTest.date(2020, 3, 1 + i % 20, 5), i % 2 == 0 ? ",{\"76647426\":[9000]}" : "");
            net.items = items;
            Host host = new Host(dir);
            PhotoFramePlugin plugin = plugin(net, new AtomicLong());
            Map<String, Object> settings = settings();
            settings.put("doorEntity", "cover.garage");
            plugin.start(host, settings);
            Screen screen = new Screen();
            plugin.stage.attach(screen);
            plugin.stage.resized(1280, 800);
            FrameTest.await(() -> host.status.startsWith("20 photos and 20 videos."), "Status: " + host.status);
            FrameTest.await(() -> screen.last().current != null, "A slide shows");
            plugin.execute("video", Collections.<String, Object>emptyMap());
            FrameTest.await(() -> screen.last().current.slide.first.video, "A video on request");
            Deck.Slide slide = screen.last().current.slide;
            FrameTest.await(() -> plugin.stage.video(slide) != null, "Its file arrives");
            FrameTest.check(net.saves.get(0).endsWith("=m22") && net.saves.get(1).endsWith("=m18"), "The large copy first: " + net.saves);

            // Its time is its own length, not the time per photo of ten minutes.
            plugin.onEvent("ks.screensaver.state", Collections.<String, Object>singletonMap("active", true));
            int scenes = screen.scenes.size();
            Deck.Slide now = screen.last().current.slide;
            host.factory.touch.playing(now, 9000);
            host.factory.touch.sound(now);
            FrameTest.check(plugin.stage.loud(now) && host.volume == 20 && plugin.stage.volume() == 20, "Heard, softly: " + host.volume);
            host.factory.touch.volume(1);
            FrameTest.check(host.volume == 27 && plugin.stage.volume() == 27, "One step louder");
            host.factory.touch.sound(null);
            FrameTest.check(!plugin.stage.loud(now) && host.volume == 60, "Silent, and the old volume is back");
            host.music = true;
            host.factory.touch.sound(now);
            FrameTest.check(plugin.stage.loud(now) && host.volume == 60, "Music keeps its volume");
            host.factory.touch.sound(null);
            FrameTest.check(host.volume == 60, "Still");
            host.factory.touch.playing(now, 1500);
            FrameTest.await(() -> screen.scenes.size() > scenes && screen.last().current.slide != now, "Over when the video is");

            // By voice: the slide waits while someone talks, and the sound comes on once the assistant is quiet.
            host.music = false;
            plugin.execute("video", Collections.<String, Object>emptyMap());
            FrameTest.await(() -> screen.last().current.slide.first.video, "A video again");
            Deck.Slide film = screen.last().current.slide;
            FrameTest.await(() -> plugin.stage.video(film) != null, "Its file");
            FrameTest.await(plugin::idle, "Settled");
            FrameTest.check(host.events.contains("voice.state"), "Hears about the assistant");
            host.factory.touch.playing(film, 9000);
            plugin.onEvent("ks.voice.state", Collections.<String, Object>singletonMap("state", "listening"));
            host.factory.touch.playing(film, 300);
            Thread.sleep(1500);
            FrameTest.check(screen.last().current.slide == film, "It waits while someone talks");
            plugin.execute("soundOn", Collections.<String, Object>emptyMap());
            Thread.sleep(200);
            FrameTest.check(!plugin.stage.loud(film) && host.volume == 60, "Silent while the assistant speaks");
            plugin.onEvent("ks.voice.state", Collections.<String, Object>singletonMap("state", "idle"));
            FrameTest.check(plugin.stage.loud(film) && host.volume == 20, "Then heard");
            plugin.execute("louder", Collections.<String, Object>emptyMap());
            FrameTest.check(host.volume == 34, "Louder: " + host.volume);
            plugin.execute("soundOff", Collections.<String, Object>emptyMap());
            FrameTest.check(!plugin.stage.loud(film) && host.volume == 60, "Silent again");
            host.factory.touch.playing(film, 60_000);
            // Asked too late, with the next photo already on screen: back to the video, and heard.
            next(plugin, screen, "next");
            while (screen.last().current.slide.first.video) next(plugin, screen, "next");
            Deck.Slide photo = screen.last().current.slide;
            plugin.execute("lastVideo", Collections.<String, Object>emptyMap());
            FrameTest.await(() -> screen.last().current.slide.first.video, "Back to the last video");
            next(plugin, screen, "next");
            if (!screen.last().current.slide.first.video) {
                plugin.execute("soundOn", Collections.<String, Object>emptyMap());
                FrameTest.await(() -> screen.last().current.slide.first.video && plugin.stage.loud(screen.last().current.slide), "The one just missed is heard");
            }
            plugin.execute("soundOff", Collections.<String, Object>emptyMap());

            // The garage door: closed on request, and never otherwise.
            plugin.onEvent("ks.ha.entity.cover.garage", FrameTest.snapshot("open"));
            FrameTest.check(screen.hud.door.open() && host.calls.isEmpty(), "Open, and left alone");
            host.factory.touch.closeDoor();
            FrameTest.check(host.calls.size() == 1 && host.calls.get(0).get("service").equals("close_cover")
                && host.calls.get(0).get("target").equals(Collections.singletonMap("entity_id", "cover.garage")), "Asked once: " + host.calls);
            FrameTest.check(screen.hud.door.refused, "Says that it failed");
            plugin.onEvent("ks.ha.entity.cover.garage", FrameTest.snapshot("closed"));
            FrameTest.check(screen.hud.door.shut() && !screen.hud.door.refused, "Closed");
            settings.put("doorEntity", "lock.front");
            plugin.configure(settings);
            host.factory.touch.closeDoor();
            FrameTest.check(host.calls.size() == 1, "Only a door that opens and closes");

            // The lock: a button only while the badge is about it, locked on request, and never unlocked.
            settings.put("houseEntity", "sensor.house");
            settings.put("lockEntity", "lock.kitchen");
            plugin.configure(settings);
            plugin.onEvent("ks.ha.entity.lock.kitchen", FrameTest.snapshot("unlocked"));
            plugin.onEvent("ks.ha.entity.sensor.house", FrameTest.snapshot("warn|Back door open"));
            FrameTest.check(screen.hud.lock.open() && screen.hud.action() == null, "The badge is about something else");
            plugin.onEvent("ks.ha.entity.sensor.house", FrameTest.snapshot("warn|Kitchen door unlocked"));
            FrameTest.check(screen.hud.action() == screen.hud.lock && screen.hud.heading().equals("Kitchen door"), "A button: " + screen.hud.heading());
            FrameTest.check(host.calls.size() == 1, "Left alone");
            host.factory.touch.lockDoor();
            Map<String, Object> call = host.calls.get(host.calls.size() - 1);
            FrameTest.check(host.calls.size() == 2 && call.get("domain").equals("lock") && call.get("service").equals("lock")
                && call.get("target").equals(Collections.singletonMap("entity_id", "lock.kitchen")), "Asked once: " + host.calls);
            FrameTest.check(screen.hud.lock.refused && !screen.hud.door.refused, "Says that it failed");
            plugin.onEvent("ks.ha.entity.lock.kitchen", FrameTest.snapshot("locked"));
            FrameTest.check(screen.hud.lock.shut() && !screen.hud.lock.refused && screen.hud.action() == null, "Locked");
            settings.put("lockEntity", "cover.garage");
            plugin.configure(settings);
            host.factory.touch.lockDoor();
            FrameTest.check(host.calls.size() == 2, "Only a lock");

            // In the dark the view holds the photos, and they go on afterwards.
            FrameTest.check(screen.hud.night.on && screen.hud.night.lux == 3 && Math.abs(screen.hud.night.level - 0.4f) < 0.001f, "Night settings");
            FrameTest.check(host.events.contains("device.light") && Math.abs(plugin.stage.lux() - 0.7f) < 0.001f, "The room's light at the start");
            plugin.onEvent("ks.device.light", Collections.<String, Object>singletonMap("lux", 42.5));
            FrameTest.check(screen.lux == 42.5f && plugin.stage.lux() == 42.5f, "And when it changes");
            settings.put("darkClock", false);
            plugin.configure(settings);
            FrameTest.await(() -> !screen.hud.night.on, "Night off");

            // Without videos none come up.
            settings.put("playVideos", false);
            plugin.configure(settings);
            for (int i = 0; i < 4; i++) next(plugin, screen, "next");
            for (int i = 0; i < 12; i++) { next(plugin, screen, "next"); FrameTest.check(!screen.last().current.slide.first.video, "No videos"); }
            plugin.stop();
        } finally {
            FrameTest.delete(dir);
        }
    }

    /** Many swipes in a row, faster than anything loads, and videos that come up only once they can play. */
    static void quick() throws Exception {
        File dir = FrameTest.temp();
        try {
            Set<String> stuck = java.util.concurrent.ConcurrentHashMap.newKeySet();
            Net net = new Net() {
                @Override public Response request(String url, String form, int max) throws IOException {
                    try { Thread.sleep(30); } catch (InterruptedException e) { throw new IOException("Interrupted"); }
                    // Now and then an answer never comes, the first time it is asked for.
                    if (url.startsWith("https://lh3") && url.hashCode() % 7 == 0 && stuck.add(url)) throw new java.net.SocketTimeoutException("timeout");
                    return super.request(url, form, max);
                }
            };
            String[] items = new String[400];
            for (int i = 0; i < 400; i++) items[i] = FrameTest.item("N" + i + "x", 4000, 3000, FrameTest.date(2020, 3, 1 + i % 20, 5), i % 4 == 0 ? ",{\"76647426\":[9000]}" : "");
            net.items = items;
            Host host = new Host(dir);
            PhotoFramePlugin plugin = plugin(net, new AtomicLong());
            plugin.planned = PhotoFramePlugin.PLANNED;
            plugin.start(host, settings());
            Screen screen = new Screen();
            plugin.stage.attach(screen);
            plugin.stage.resized(1280, 800);
            FrameTest.await(() -> screen.around.ahead() >= 12 && plugin.idle(), "A long line is ready: " + screen.around.ahead() + " " + host.status);
            FrameTest.check(host.status.contains(" slides ready.") && !host.status.contains("No internet") && !stuck.isEmpty(), "Status: " + host.status + stuck.size());
            List<Deck.Slide> line = new ArrayList<>();
            for (int round = 0; round < 2; round++) {
                Stage.Around at = screen.around;
                // The view turns twelve times by itself before the worker has had a chance.
                for (int i = 0; i < 12; i++) {
                    Stage.Layer to = at.after;
                    FrameTest.check(to != null, "Swipe " + i + " has a slide waiting");
                    if (to.slide.first.video) FrameTest.check(plugin.stage.video(to.slide) != null, "A video in line can play");
                    at = at.from(to.slide);
                    line.add(to.slide);
                    host.factory.touch.hold();
                    host.factory.touch.turned(to);
                }
                Deck.Slide last = at.center.slide;
                FrameTest.await(() -> plugin.idle() && screen.last().current.slide == last && screen.around.center.slide == last && screen.around.ahead() >= 12, "Caught up");
                FrameTest.check(screen.around.before.slide == line.get(line.size() - 2), "And the one before is the one before");
            }
            int videos = 0, since = 100;
            for (Deck.Slide slide : line) {
                since++;
                if (!slide.first.video) continue;
                FrameTest.check(since >= 8, "Videos keep their distance: " + since);
                since = 0;
                videos++;
            }
            FrameTest.check(videos >= 2, "Videos in the first 24: " + videos);
            plugin.stop();
        } finally {
            FrameTest.delete(dir);
        }
    }

    static Map<String, Object> playing(boolean playing, String title, String artist) {
        Map<String, Object> state = new HashMap<>();
        state.put("active", true); state.put("playing", playing); state.put("title", title); state.put("artist", artist); state.put("artwork", true);
        return state;
    }

    static void songs(PhotoFramePlugin plugin, Host host, Screen screen) throws Exception {
        plugin.covers = text -> "picture " + text;
        FrameTest.check(host.events.contains("player.state") && screen.hud.song == null, "Quiet at first");
        plugin.onEvent("ks.player.state", playing(true, "First", "Singer"));
        FrameTest.check(screen.hud.song.title.equals("First") && screen.hud.song.artist.equals("Singer"), "A song shows at once");
        FrameTest.await(() -> "picture one".equals(screen.hud.song.cover), "Its cover follows");
        host.art = "two";
        plugin.onEvent("ks.player.state", playing(true, "Second", "Singer"));
        FrameTest.check(screen.hud.song.title.equals("Second") && !"picture one".equals(screen.hud.song.cover), "Never the cover of the song before");
        FrameTest.await(() -> "picture two".equals(screen.hud.song.cover), "The next cover");
        plugin.onEvent("ks.player.state", playing(false, "Second", "Singer"));
        FrameTest.check(screen.hud.song != null, "A short silence keeps it");
        plugin.onEvent("ks.player.state", playing(true, "Second", "Singer"));
        Thread.sleep(4_500);
        FrameTest.check(screen.hud.song != null, "Playing again keeps it");
        plugin.onEvent("ks.player.state", playing(false, "Second", "Singer"));
        FrameTest.await(() -> screen.hud.song == null, "Paused music goes away");
        FrameTest.check(Song.from(Collections.singletonMap("playing", true)) == null && Song.from(playing(true, null, "Station")).title.equals("Station"), "Odd players");
    }

    static void run() throws Exception {
        twins();
        quick();
        videos();
        littleSpace();
        copies();
        File dir = FrameTest.temp();
        try {
            Net net = new Net();
            String[] items = new String[90];
            for (int i = 0; i < 90; i++) {
                boolean tall = i % 3 != 0;
                items[i] = FrameTest.item("N" + i + "x", tall ? 3000 : 4000, tall ? 4000 : 3000, FrameTest.date(2020 + i / 6, 3, 1 + i % 6, i % 20), "");
            }
            net.items = items;
            AtomicLong skip = new AtomicLong();
            Host host = new Host(dir);
            PhotoFramePlugin plugin = plugin(net, skip);
            plugin.start(host, settings());
            FrameTest.check(host.touch && host.closes, "Takes every touch and closes itself");
            FrameTest.check(host.events.containsAll(Arrays.asList("screensaver.state", "screen.state", "ha.entity.weather.home")), "Listens: " + host.events);
            Screen screen = new Screen();
            plugin.stage.attach(screen);
            FrameTest.await(() -> screen.last().current != null, "A photo shows: " + host.status);
            int drawn = screen.scenes.size();
            plugin.stage.resized(1280, 800);
            FrameTest.await(() -> screen.scenes.size() > drawn, "Drawn again for the new size");
            FrameTest.await(() -> host.status.startsWith("90 photos."), "Status: " + host.status);
            FrameTest.check(screen.last().current.captions.get(0).endsWith(", Houston"), "Caption: " + screen.last().current.captions);
            plugin.onEvent("ks.ha.entity.weather.home", FrameTest.snapshot("sunny", "temperature", 64));
            FrameTest.check(screen.hud.clock == 12 && screen.hud.readings.temperature == 64, "Weather arrives");
            songs(plugin, host, screen);

            List<String> seen = new ArrayList<>(Collections.singletonList(screen.ids()));
            boolean pair = false, alone = false;
            for (int i = 0; i < 8; i++) {
                next(plugin, screen, "next");
                seen.add(screen.ids());
                Stage.Layer layer = screen.last().current;
                if (layer.second != null) {
                    pair = true;
                    FrameTest.check(!layer.stacked && layer.first.width < 900 && layer.captions.size() == 2, "Side by side, half size, two captions");
                    FrameTest.check(layer.slide.first.tall() && layer.slide.second.tall(), "Both tall");
                } else alone = true;
            }
            FrameTest.check(pair && alone, "Pairs and single photos: " + seen);
            for (int i = 7; i >= 0; i--) { next(plugin, screen, "previous"); FrameTest.check(screen.ids().equals(seen.get(i)), "Back to the same slide"); }
            for (int i = 1; i <= 8; i++) { next(plugin, screen, "next"); FrameTest.check(screen.ids().equals(seen.get(i)), "And forward again"); }

            // The household's list arrives in two parts, and the captions already on screen follow.
            Map<String, Object> withNotes = settings();
            withNotes.put("notesEntity", "sensor.notes");
            plugin.configure(withNotes);
            FrameTest.await(() -> host.events.contains("ha.entity.sensor.notes"), "Listens for the list");
            Notes salted = new Notes(Collections.singletonMap("salt", 3), Collections.<String>emptyList());
            StringBuilder rows = new StringBuilder();
            for (int i = 0; i < 90; i++) for (int v : new int[] {salted.key(FrameTest.id("N" + i + "x")), 1 << 12 | 1}) for (int shift = 18; shift >= 0; shift -= 6)
                rows.append("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_".charAt(v >> shift & 63));
            Map<String, Object> main = FrameTest.snapshot("90", "salt", 3);
            @SuppressWarnings("unchecked") Map<String, Object> list = (Map<String, Object>) main.get("attributes");
            list.put("parts", 1);
            list.put("people", Arrays.asList("Ann", "Bob"));
            list.put("groups", Arrays.asList(Arrays.asList(0, 1)));
            list.put("events", Arrays.asList("Trip to Mars"));
            plugin.onEvent("ks.ha.entity.sensor.notes", main);
            FrameTest.await(() -> host.events.contains("ha.entity.sensor.notes_1"), "And for its other part");
            FrameTest.check(!host.status.contains("Names and events for"), "Not before all of it is here");
            Map<String, Object> part = FrameTest.snapshot("90", "data", rows.toString());
            @SuppressWarnings("unchecked") Map<String, Object> partList = (Map<String, Object>) part.get("attributes");
            partList.put("salt", 3);
            plugin.onEvent("ks.ha.entity.sensor.notes_1", part);
            FrameTest.await(() -> screen.last().current.captions.get(0).equals(Overlay.EVENT_LINE + "Trip to Mars"), "The event: " + screen.last().current.captions);
            FrameTest.check(screen.last().current.captions.get(1).startsWith("Ann and Bob \u00b7 "), "The names: " + screen.last().current.captions);
            FrameTest.await(() -> host.status.contains("Names and events for 90."), "Status: " + host.status);

            // A finger: the neighbors wait on both sides, and turning to one never fades.
            for (int i = 0; i < 6; i++) {
                FrameTest.await(screen::ready, "The next photo waits");
                Stage.Around around = screen.around;
                int scenes = screen.scenes.size();
                host.factory.touch.hold();
                host.factory.touch.turned(around.after);
                FrameTest.await(() -> screen.scenes.size() > scenes, "Turned");
                FrameTest.check(screen.last().current.slide == around.after.slide && screen.last().fadeMs == 0, "To the photo beside it, without a fade");
                FrameTest.await(() -> screen.ready() && screen.around.before != null, "Neighbors again");
                FrameTest.check(screen.around.before.slide == around.center.slide, "The one before stays at hand");
            }
            Stage.Around here = screen.around;
            int quick = screen.scenes.size();
            host.factory.touch.turned(here.before);
            FrameTest.await(() -> screen.scenes.size() > quick && screen.last().current.slide == here.before.slide, "And back");
            host.factory.touch.turned(here.before);
            Thread.sleep(50);
            FrameTest.check(screen.last().current.slide == here.before.slide, "Told twice, turned once");
            int asked = screen.scenes.size();
            host.factory.touch.turn(1);
            FrameTest.await(() -> screen.scenes.size() > asked && screen.last().fadeMs == 0 && screen.last().current.slide == here.center.slide, "Asked to turn, without a fade");
            next(plugin, screen, "next");
            FrameTest.check(screen.last().fadeMs == 1500, "Other changes fade");
            FrameTest.await(screen::ready, "Settled");

            // Saved photos are not downloaded twice.
            FrameTest.await(plugin::idle, "Nothing left to load");
            int downloads = net.photos.size();
            FrameTest.check(new HashSet<>(net.photos).size() == downloads, "Nothing is downloaded twice");

            // The internet goes away: saved photos carry on, and the status says so.
            net.down = true;
            skip.addAndGet(60_000);
            for (int i = 0; i < 12; i++) {
                next(plugin, screen, "next");
                FrameTest.check(screen.last().current != null, "Saved photos keep showing");
            }
            FrameTest.await(() -> host.status.contains("No internet"), "Status: " + host.status);
            FrameTest.check(net.photos.size() == downloads, "No downloads while offline");
            net.down = false;
            skip.addAndGet(PhotoFramePlugin.OFFLINE_MS + 1);
            for (int i = 0; i < 40; i++) next(plugin, screen, "next");
            FrameTest.check(net.photos.size() > downloads, "Downloads again once it is back");

            // Turned upright: pairs of wide photos, one above the other.
            plugin.stage.resized(800, 1280);
            boolean stacked = false;
            for (int i = 0; i < 12 && !stacked; i++) {
                next(plugin, screen, "next");
                Stage.Layer layer = screen.last().current;
                FrameTest.check(layer.second == null || layer.stacked && layer.slide.first.wide(), "Upright pairs are stacked");
                stacked = layer.second != null;
            }
            FrameTest.check(stacked, "Stacked pairs");

            // Turning off captions and pairs redraws at once.
            Map<String, Object> plain = settings();
            plain.put("showDate", false);
            plain.put("showPlace", false);
            plain.put("pairs", false);
            plain.put("clock", "Off");
            plugin.configure(plain);
            FrameTest.await(() -> screen.last().current.captions.isEmpty() && screen.last().current.second == null && screen.hud.clock == 0, "Settings apply");

            // The album is only checked when due, and photos taken out of it leave the display.
            int checks = net.albums.size();
            FrameTest.check(checks == 1, "Checked once so far: " + checks);
            net.items = Arrays.copyOf(items, 70);
            skip.addAndGet(4 * 3_600_000L);
            next(plugin, screen, "next");
            FrameTest.await(() -> host.status.startsWith("70 photos."), "Status: " + host.status);
            for (String name : new File(dir, "photos").list()) for (int i = 70; i < 90; i++) FrameTest.check(!name.startsWith(FrameTest.id("N" + i + "x")), "Removed photo deleted");
            plugin.stop();
            int scenes = screen.scenes.size();
            Thread.sleep(80);
            FrameTest.check(screen.scenes.size() == scenes, "Quiet after stopping");

            // Restarted without internet: the saved album and photos are enough.
            net.down = true;
            Host again = new Host(dir);
            PhotoFramePlugin second = plugin(net, new AtomicLong());
            Screen later = new Screen();
            second.stage.attach(later);
            second.start(again, settings());
            FrameTest.await(() -> later.last().current != null, "Starts offline: " + again.status);
            FrameTest.await(() -> again.status.contains("could not be checked: no internet"), "Status: " + again.status);

            // While on screen it moves on by itself, and rests while the screen is off.
            Map<String, Object> fast = settings();
            fast.put("interval", 5);
            second.configure(fast);
            second.onEvent("ks.screensaver.view", Collections.<String, Object>singletonMap("view", PhotoFramePlugin.MODE));
            second.onEvent("ks.screensaver.state", Collections.<String, Object>singletonMap("active", true));
            int shown = later.scenes.size();
            long end = System.currentTimeMillis() + 9000;
            while (later.scenes.size() < shown + 1 && System.currentTimeMillis() < end) Thread.sleep(20);
            FrameTest.check(later.scenes.size() > shown, "Advances by itself");
            second.stop();

            // Bad photos are skipped, and a bad link explains itself.
            FrameTest.delete(dir);
            dir.mkdirs();
            Net broken = new Net();
            broken.items = items;
            broken.photoStatus = 404;
            Host third = new Host(dir);
            PhotoFramePlugin fails = plugin(broken, new AtomicLong());
            Screen message = new Screen();
            fails.stage.attach(message);
            fails.start(third, settings());
            FrameTest.await(() -> third.status.contains("HTTP 404"), "Status: " + third.status);
            FrameTest.check(message.last().current == null, "A message, not a crash");
            Map<String, Object> bad = settings();
            bad.put("albumLinks", "https://example.com/album");
            fails.configure(bad);
            FrameTest.await(() -> third.status.contains("Use a Google Photos share link"), "Status: " + third.status);
            bad.put("albumLinks", "");
            fails.configure(bad);
            FrameTest.await(() -> message.last().message != null && message.last().message.contains("Paste your"), "Setup message");
            fails.stop();
            for (Thread t : Thread.getAllStackTraces().keySet()) FrameTest.check(!t.getName().startsWith(PhotoFramePlugin.ID) || !t.isAlive() || waitFor(t), "Threads end");
        } finally {
            FrameTest.delete(dir);
        }
    }

    private static boolean waitFor(Thread t) throws InterruptedException { t.join(2000); return !t.isAlive(); }
}

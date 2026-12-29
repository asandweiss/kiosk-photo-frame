// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.GregorianCalendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TimeZone;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Decides which photos come next. Every photo shows once before any repeats, except that some turns go to photos taken
 * around today's date in any year, each of those at most once a day, or once a round for videos. Remembers what was shown, pairs included, so
 * swiping back shows exactly the same slide. Worker thread only.
 */
final class Deck {
    /** One turn on screen: a photo, or two side by side with the earlier one first. */
    static final class Slide {
        final Album.Photo first;
        final Album.Photo second;

        Slide(Album.Photo first, Album.Photo second) {
            boolean swap = second != null && first.dated() && second.dated() && second.taken < first.taken;
            this.first = swap ? second : first;
            this.second = swap ? first : second;
        }

        boolean holds(String id) { return first.id.equals(id) || second != null && second.id.equals(id); }
    }

    static final int TRAIL = 50;
    /** New photos come up within this many turns of being found, so the household sees them soon. */
    private static final int NEW_WITHIN = 60;
    /** More than this many at once are not news but a change to the album, and are spread out. */
    private static final int NEWS = 40;
    /** How far from the next in line a photo put back may go. */
    private static final int BACK_WITHIN = 400;
    /** Photos of one moment, seconds apart, make a dull pair. */
    private static final long BURST_MS = 2 * 60_000L;
    /** Days before each month in a leap year. */
    private static final int[] BEFORE = {0, 31, 60, 91, 121, 152, 182, 213, 244, 274, 305, 335};

    private final Random random;
    private List<Album.Photo> all = Collections.emptyList();
    /** Not yet shown this round, next one last. */
    private final List<Album.Photo> round = new ArrayList<>();
    /** Taken around today's date and not yet shown today, next one last. */
    private final List<Album.Photo> near = new ArrayList<>();
    private final Set<String> shownToday = new HashSet<>();
    /** The day shownToday is about, and the day and window near was gathered for. */
    private long shownDay = Long.MIN_VALUE;
    private String nearFor = "";
    /** Slides shown, the one on screen and the ones prepared to follow it. */
    private final List<Slide> trail = new ArrayList<>();
    private int at = -1;
    /** Told which photos or videos begin a new round. */
    private Consumer<List<String>> again = ids -> { };

    Deck(Random random) { this.random = random; }

    void again(Consumer<List<String>> told) { again = told; }

    /** Leaves out what had its turn before a restart. */
    void shown(Set<String> ids) { round.removeIf(photo -> ids.contains(photo.id)); }

    List<Album.Photo> photos() { return all; }

    /** Takes a fresh album list. Photos already shown this round stay shown, and new ones are slipped in near the front. */
    void album(List<Album.Photo> photos) {
        Map<String, Album.Photo> next = new HashMap<>();
        for (Album.Photo photo : photos) next.put(photo.id, photo);
        Set<String> known = new HashSet<>();
        for (Album.Photo photo : all) known.add(photo.id);
        boolean first = all.isEmpty();
        all = new ArrayList<>(photos);
        List<Album.Photo> kept = new ArrayList<>();
        for (Album.Photo photo : round) if (next.containsKey(photo.id)) kept.add(next.get(photo.id));
        round.clear();
        round.addAll(kept);
        List<Album.Photo> added = new ArrayList<>();
        for (Album.Photo photo : photos) if (!known.contains(photo.id)) added.add(photo);
        if (first) {
            round.addAll(added);
            Collections.shuffle(round, random);
        } else {
            for (Album.Photo photo : added) {
                int within = added.size() > NEWS ? round.size() : Math.min(NEW_WITHIN, round.size());
                round.add(round.size() - random.nextInt(within + 1), photo);
            }
        }
        nearFor = "";
    }

    void clear() {
        all = Collections.emptyList();
        round.clear();
        near.clear();
        shownToday.clear();
        nearFor = "";
        forgetTrail();
    }

    /**
     * The next slide, or null when no photo is usable. share is how often a turn goes to photos from around today, 0 to
     * 1, and days how far from today's date they may be. pairTall pairs vertical photos, for a landscape screen, FALSE
     * pairs horizontal ones, for a portrait screen, and null pairs nothing.
     */
    Slide draw(long now, TimeZone zone, double share, int days, Boolean pairTall, Predicate<Album.Photo> usable) {
        Album.Photo first = pick(now, zone, share, days, false, usable);
        if (first == null) return null;
        Album.Photo second = pairTall == null ? null : partner(first, pairTall, photo -> !photo.video && usable.test(photo));
        if (second != null) take(second);
        return new Slide(first, second);
    }

    /** The next video, picked the same way, in rounds of its own. */
    Album.Photo video(long now, TimeZone zone, double share, int days, Predicate<Album.Photo> usable) {
        return pick(now, zone, share, days, true, usable);
    }

    /** A usable video that has not had its turn this round, or null. */
    Album.Photo unshownVideo(Predicate<Album.Photo> usable) {
        Album.Photo video = last(round, photo -> photo.video && usable.test(photo));
        if (video != null) take(video);
        return video;
    }

    private Album.Photo pick(long now, TimeZone zone, double share, int days, boolean video, Predicate<Album.Photo> allowed) {
        Predicate<Album.Photo> usable = photo -> photo.video == video && allowed.test(photo);
        prepareNear(now, zone, share > 0 ? days : -1);
        Album.Photo first = null;
        if (!near.isEmpty() && random.nextDouble() < share) {
            // There are far fewer videos, so the ones from around today do not come back every day either.
            Set<String> waiting = new HashSet<>();
            if (video) for (Album.Photo photo : round) if (photo.video) waiting.add(photo.id);
            first = last(near, video ? photo -> waiting.contains(photo.id) && usable.test(photo) : usable);
        }
        if (first == null) first = last(round, usable);
        if (first == null) {
            int left = 0, count = 0;
            for (Album.Photo photo : round) if (photo.video == video) left++;
            for (Album.Photo photo : all) if (photo.video == video) count++;
            if (left * 10 > count) {
                // Many are only out of reach for now, such as without the internet. Repeat one and keep the round.
                List<Album.Photo> here = new ArrayList<>(), others = new ArrayList<>();
                for (Album.Photo photo : all) if (usable.test(photo)) here.add(photo);
                for (Album.Photo photo : here) if (!recent(photo.id, here.size() / 2)) others.add(photo);
                if (others.isEmpty()) others = here;
                return others.isEmpty() ? null : others.get(random.nextInt(others.size()));
            }
            // Everything usable of this kind has been shown: start its next round.
            round.removeIf(photo -> photo.video == video);
            List<Album.Photo> next = new ArrayList<>();
            for (Album.Photo photo : all) if (photo.video == video) next.add(photo);
            Collections.shuffle(next, random);
            round.addAll(next);
            List<String> ids = new ArrayList<>();
            for (Album.Photo photo : next) ids.add(photo.id);
            again.accept(ids);
            Slide before = trail.isEmpty() ? null : trail.get(trail.size() - 1);
            first = last(round, photo -> usable.test(photo) && (before == null || !before.holds(photo.id)));
            if (first == null) first = last(round, usable);
            if (first == null) return null;
        }
        take(first);
        return first;
    }

    /** Whether a photo is on one of the last slides in line. */
    private boolean recent(String id, int slides) {
        for (int i = trail.size() - 1; i >= Math.max(0, trail.size() - Math.max(1, slides)); i--) if (trail.get(i).holds(id)) return true;
        return false;
    }

    /** Another partner for a photo whose first one will not do. Null when it should show alone. */
    Album.Photo another(Album.Photo first, boolean pairTall, Predicate<Album.Photo> usable) {
        Album.Photo second = partner(first, pairTall, usable);
        if (second != null) take(second);
        return second;
    }

    /** Puts back a photo that was drawn but not shown, to come up some other time this round. */
    void giveBack(Album.Photo photo) {
        shownToday.remove(photo.id);
        round.removeIf(other -> other.id.equals(photo.id));
        round.add(round.size() - random.nextInt(Math.min(BACK_WITHIN, round.size()) + 1), photo);
    }

    /**
     * A photo of the same shape to stand beside the first: from the same day if there is one, otherwise the closest in
     * time. Null when the first photo should show alone.
     */
    private Album.Photo partner(Album.Photo first, boolean tall, Predicate<Album.Photo> usable) {
        if (!(tall ? first.tall() : first.wide())) return null;
        Album.Photo best = null;
        int bestRank = Integer.MAX_VALUE;
        long bestGap = Long.MAX_VALUE;
        for (int list = 0; list < 2; list++) {
            List<Album.Photo> from = list == 0 ? near : round;
            for (int i = from.size() - 1; i >= 0; i--) {
                Album.Photo photo = from.get(i);
                if (!(tall ? photo.tall() : photo.wide()) || photo.id.equals(first.id) || !usable.test(photo)) continue;
                // Without a date the next one in line is as good as any.
                if (!first.dated()) return photo;
                if (!photo.dated()) continue;
                long gap = Math.abs(photo.taken - first.taken);
                int rank = photo.day() != first.day() ? 2 : gap < BURST_MS ? 1 : 0;
                if (rank < bestRank || rank == bestRank && gap < bestGap) {
                    best = photo;
                    bestRank = rank;
                    bestGap = gap;
                }
            }
        }
        return best;
    }

    private static Album.Photo last(List<Album.Photo> from, Predicate<Album.Photo> usable) {
        for (int i = from.size() - 1; i >= 0; i--) if (usable.test(from.get(i))) return from.get(i);
        return null;
    }

    private void take(Album.Photo photo) {
        round.removeIf(other -> other.id.equals(photo.id));
        near.removeIf(other -> other.id.equals(photo.id));
        shownToday.add(photo.id);
    }

    /** Gathers the photos from around today, again each midnight and whenever the album or the setting changes. */
    private void prepareNear(long now, TimeZone zone, int days) {
        long today = Math.floorDiv(now + zone.getOffset(now), 86_400_000L);
        String wanted = today + "/" + days;
        if (wanted.equals(nearFor)) return;
        if (shownDay != today) shownToday.clear();
        shownDay = today;
        nearFor = wanted;
        near.clear();
        for (Album.Photo photo : all) {
            if (photo.dated() && !shownToday.contains(photo.id) && apart(photo.day(), today) <= days) near.add(photo);
        }
        Collections.shuffle(near, random);
    }

    /** How many photos were taken within days of today's date, in any year. */
    int around(long now, TimeZone zone, int days) {
        long today = Math.floorDiv(now + zone.getOffset(now), 86_400_000L);
        int count = 0;
        for (Album.Photo photo : all) if (photo.dated() && apart(photo.day(), today) <= days) count++;
        return count;
    }

    /** Days between two dates in the calendar, whatever their years: Dec 30 and Jan 2 are three apart. */
    static int apart(long day, long other) {
        int gap = Math.abs(dayOfYear(day) - dayOfYear(other));
        return Math.min(gap, 366 - gap);
    }

    private static int dayOfYear(long day) {
        Calendar calendar = new GregorianCalendar(TimeZone.getTimeZone("UTC"));
        calendar.setTimeInMillis(day * 86_400_000L);
        return BEFORE[calendar.get(Calendar.MONTH)] + calendar.get(Calendar.DAY_OF_MONTH);
    }

    /** The slide this many turns away: 0 is on screen, -1 the one before and 1 the next. Null when there is none. */
    Slide peek(int turns) {
        int index = at + turns;
        return index >= 0 && index < trail.size() ? trail.get(index) : null;
    }

    /** Puts a new slide this many turns after the one on screen, or last when there are fewer. */
    void insert(int turns, Slide slide) { trail.add(Math.min(trail.size(), at + turns), slide); }

    /** How many slides wait after the one on screen. */
    int ahead() { return trail.size() - 1 - at; }

    /** Puts a new slide in line after the ones already waiting. */
    void add(Slide slide) { trail.add(slide); }

    /** Makes the slide this many turns away the one on screen. Older ones than {@link #TRAIL} are forgotten. */
    void move(int turns) {
        at = Math.max(-1, Math.min(trail.size() - 1, at + turns));
        while (at > TRAIL) {
            trail.remove(0);
            at--;
        }
    }

    /** Swaps in what really loaded, such as one photo of a pair whose other half is gone. */
    void replace(Slide old, Slide now) {
        int index = trail.indexOf(old);
        if (index >= 0) trail.set(index, now);
    }

    /** Leaves out a slide that can no longer be shown. */
    void drop(Slide slide) {
        int index = trail.indexOf(slide);
        if (index < 0) return;
        trail.remove(index);
        if (at >= index) at--;
    }

    void forgetTrail() {
        trail.clear();
        at = -1;
    }
}

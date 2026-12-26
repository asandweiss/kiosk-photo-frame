// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Who is in the photos and what was going on, from a list the household keeps in Home Assistant. Google shows names only
 * to the album's owner, so the list is made there and never leaves the home. Immutable.
 *
 * The chosen sensor has these attributes, and the ones after it, numbered from 1, hold the photos in "data":
 * parts: how many follow. people: names in the order to show them. groups: lists of positions in people. events: names.
 * days: [first day, last day, minutes from UTC or null, event], for photos not in the list. salt: mixed into the keys.
 * A photo takes eight characters, each worth six bits: four of its key, two for its group and two for its event, both
 * counted from 1. An event of 2048 or more means the photo's date is wrong and stays hidden.
 */
final class Notes {
    static final Notes NONE = new Notes(Collections.<String, Object>emptyMap(), Collections.<String>emptyList());
    static final int MAX_PARTS = 12;
    private static final String DIGITS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
    private static final int WRONG_DATE = 2048;

    private static final class Days {
        final long from;
        final long to;
        /** Milliseconds from UTC the photo must have been taken at, or null for any. */
        final Long offset;
        final String event;

        Days(long from, long to, Long offset, String event) {
            this.from = from;
            this.to = to;
            this.offset = offset;
            this.event = event;
        }
    }

    private final List<String> groups = new ArrayList<>();
    private final List<String> events = new ArrayList<>();
    private final List<Days> days = new ArrayList<>();
    private final Map<Integer, Integer> photos = new HashMap<>();
    private final String salt;

    /** From the sensor's attributes and the data of the ones after it. Anything malformed is left out. */
    Notes(Map<?, ?> main, List<String> parts) {
        salt = salt(main);
        List<?> people = list(main.get("people"));
        for (Object group : list(main.get("groups"))) {
            List<String> names = new ArrayList<>();
            for (Object index : list(group)) {
                int at = index instanceof Number ? ((Number) index).intValue() : -1;
                if (at >= 0 && at < people.size()) names.add(String.valueOf(people.get(at)));
            }
            groups.add(join(names));
        }
        for (Object event : list(main.get("events"))) events.add(String.valueOf(event));
        for (Object entry : list(main.get("days"))) {
            List<?> d = list(entry);
            if (d.size() < 4 || !(d.get(0) instanceof Number) || !(d.get(1) instanceof Number)) continue;
            days.add(new Days(((Number) d.get(0)).longValue(), ((Number) d.get(1)).longValue(),
                d.get(2) instanceof Number ? Long.valueOf(((Number) d.get(2)).longValue() * 60_000L) : null, String.valueOf(d.get(3))));
        }
        for (String data : parts) {
            for (int i = 0; i + 8 <= data.length(); i += 8) {
                int key = value(data, i, 4), rest = value(data, i + 4, 4);
                if (key >= 0 && rest >= 0) photos.put(key, rest);
            }
        }
    }

    /** Whole, however the number arrived. */
    static String salt(Map<?, ?> attributes) {
        Object salt = attributes.get("salt");
        return salt == null ? "" : salt instanceof Number ? String.valueOf(((Number) salt).longValue()) : String.valueOf(salt);
    }

    int size() { return photos.size(); }

    /** "Ann and Bob", or empty. */
    String names(Album.Photo photo) {
        Integer rest = photos.get(key(photo.id));
        return rest == null ? "" : at(groups, rest >> 12);
    }

    /** What the photo is of, such as "Ann and Bob's Wedding", or empty. */
    String event(Album.Photo photo) {
        Integer rest = photos.get(key(photo.id));
        if (rest != null) {
            String event = at(events, rest & (WRONG_DATE - 1));
            if (!event.isEmpty()) return event;
        }
        if (!dated(photo)) return "";
        long day = photo.day();
        for (Days d : days) if (rest == null && day >= d.from && day <= d.to && (d.offset == null || d.offset == photo.offset)) return d.event;
        return "";
    }

    /** False when there is no date, or a known wrong one such as the day an old photo was scanned. */
    boolean dated(Album.Photo photo) {
        Integer rest = photos.get(key(photo.id));
        return photo.dated() && (rest == null || (rest & WRONG_DATE) == 0);
    }

    private static String at(List<String> from, int number) { return number >= 1 && number <= from.size() ? from.get(number - 1) : ""; }

    /** The low 24 bits of the salted ID's FNV-1a hash. */
    int key(String id) {
        int hash = 0x811c9dc5;
        String text = salt + id;
        for (int i = 0; i < text.length(); i++) hash = (hash ^ text.charAt(i)) * 0x01000193;
        return hash & 0xffffff;
    }

    private static int value(String text, int from, int length) {
        int value = 0;
        for (int i = from; i < from + length; i++) {
            int digit = DIGITS.indexOf(text.charAt(i));
            if (digit < 0) return -1;
            value = value << 6 | digit;
        }
        return value;
    }

    /** Up to four names in full, and beyond that three and a count. */
    static String join(List<String> names) {
        int count = names.size();
        if (count == 0) return "";
        if (count == 1) return names.get(0);
        int shown = count > 4 ? 3 : count - 1;
        StringBuilder text = new StringBuilder(names.get(0));
        for (int i = 1; i < shown; i++) text.append(", ").append(names.get(i));
        return text.append(" and ").append(count > 4 ? count - 3 + " others" : names.get(count - 1)).toString();
    }

    private static List<?> list(Object value) { return value instanceof List ? (List<?>) value : Collections.emptyList(); }
}

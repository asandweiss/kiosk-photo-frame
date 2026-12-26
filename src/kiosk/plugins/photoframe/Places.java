// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

import java.io.IOException;
import java.util.List;

/** What Google's info panel says about a photo: where it was taken, such as "Paris, France", and its description. */
final class Places {
    private static final String RPC_ID = "fDcn4b";
    private static final int MAX_BYTES = 256 * 1024;

    /** The place, or empty. */
    final String place;
    /** What someone typed under "Add a description", or empty. */
    final String description;

    Places(String place, String description) {
        this.place = place;
        this.description = description;
    }

    static Places ask(Http http, Album.Photo photo) throws IOException {
        if (photo.key.isEmpty()) return new Places("", "");
        return read(Album.call(http, RPC_ID, "[" + Json.quote(photo.id) + ",null," + Json.quote(photo.key) + "]", MAX_BYTES));
    }

    static Places read(String payload) throws IOException {
        Object answer;
        try {
            answer = Json.parse(payload);
        } catch (IllegalArgumentException bad) {
            throw new IOException("Unexpected answer from Google Photos", bad);
        }
        // [item, ...], where item[1] is the description and item[13] is [null, null, [[null, [["name", null, 1]]]]].
        return new Places(text(answer, 0, 13, 2, 0, 1, 0, 0), text(answer, 0, 1));
    }

    private static String text(Object value, int... path) {
        for (int index : path) {
            if (!(value instanceof List) || ((List<?>) value).size() <= index) return "";
            value = ((List<?>) value).get(index);
        }
        return value instanceof String ? ((String) value).replaceAll("\\s+", " ").trim() : "";
    }

    /** Just the city, as the Nest shows it: "Houston" from "Houston, TX". */
    static String city(String place) {
        int comma = place.indexOf(',');
        return (comma < 0 ? place : place.substring(0, comma)).trim();
    }
}

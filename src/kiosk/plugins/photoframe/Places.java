// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

import java.io.IOException;
import java.util.List;

/** Where a photo was taken, as the name Google shows in its info panel, such as "Paris, France". */
final class Places {
    private static final String RPC_ID = "fDcn4b";
    private static final int MAX_BYTES = 256 * 1024;

    private Places() {}

    /** Asks Google for the place. Empty when the photo has none. */
    static String ask(Http http, Album.Photo photo) throws IOException {
        if (photo.key.isEmpty()) return "";
        return parse(Album.call(http, RPC_ID, "[" + Json.quote(photo.id) + ",null," + Json.quote(photo.key) + "]", MAX_BYTES));
    }

    static String parse(String payload) throws IOException {
        Object name;
        try {
            name = Json.parse(payload);
        } catch (IllegalArgumentException bad) {
            throw new IOException("Unexpected answer from Google Photos", bad);
        }
        // [item, ...], where item[13] is [null, null, [[null, [["name", null, 1]]]]].
        for (int index : new int[] {0, 13, 2, 0, 1, 0, 0}) {
            if (!(name instanceof List) || ((List<?>) name).size() <= index) return "";
            name = ((List<?>) name).get(index);
        }
        return name instanceof String ? ((String) name).trim() : "";
    }

    /** Just the city, as the Nest shows it: "Houston" from "Houston, TX". */
    static String city(String place) {
        int comma = place.indexOf(',');
        return (comma < 0 ? place : place.substring(0, comma)).trim();
    }
}

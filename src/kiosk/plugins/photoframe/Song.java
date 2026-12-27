// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

import java.util.Map;

/** What this display is playing: the title, the artist, and the cover once it has loaded. Immutable. */
final class Song {
    final String title;
    final String artist;
    private final String album;
    /** Kiosk Satellite has a cover for it. */
    final boolean covered;
    /** A picture the {@link Pen} can draw, or null. */
    final Object cover;

    Song(String title, String artist, String album, boolean covered, Object cover) {
        this.title = title;
        this.artist = artist;
        this.album = album;
        this.covered = covered;
        this.cover = cover;
    }

    /** The song in a player.state payload, or null while nothing plays. Paused music is not playing. */
    static Song from(Map<?, ?> state) {
        if (state == null || !Boolean.TRUE.equals(state.get("active")) || !Boolean.TRUE.equals(state.get("playing"))) return null;
        String title = text(state, "title"), artist = text(state, "artist");
        // Radio stations and the like may send only one of the two.
        if (title.isEmpty()) { title = artist; artist = ""; }
        return title.isEmpty() ? null : new Song(title, artist, text(state, "album"), Boolean.TRUE.equals(state.get("artwork")), null);
    }

    private static String text(Map<?, ?> state, String key) { return state.get(key) instanceof String ? ((String) state.get(key)).trim() : ""; }

    boolean same(Song other) { return other != null && title.equals(other.title) && artist.equals(other.artist) && album.equals(other.album); }

    Song with(Object picture) { return new Song(title, artist, album, covered, picture); }
}

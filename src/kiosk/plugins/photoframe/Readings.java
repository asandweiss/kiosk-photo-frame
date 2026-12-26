// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

import java.util.Collections;
import java.util.Locale;
import java.util.Map;

/** The outdoor weather and one line about the house, read from two Home Assistant entities. Immutable. */
final class Readings {
    static final String ALERT = "alert", WARN = "warn", GOOD = "good", NOTE = "note";
    private static final int MAX_STATUS = 28;
    static final Readings NONE = new Readings("", null, "", NOTE);

    /** Home Assistant's name for the weather, such as "partlycloudy", or empty. */
    final String condition;
    /** Whole degrees in Home Assistant's own unit, or null. */
    final Integer temperature;
    /** What to say about the house, such as "Garage open", or empty for nothing. */
    final String status;
    /** How much it matters: {@link #ALERT}, {@link #WARN}, {@link #GOOD} or {@link #NOTE}. */
    final String level;

    Readings(String condition, Integer temperature, String status, String level) {
        this.condition = condition;
        this.temperature = temperature;
        this.status = status;
        this.level = level;
    }

    /** From the latest snapshots Kiosk Satellite delivered, either of which may be null. */
    static Readings from(Map<?, ?> weather, Map<?, ?> house) {
        String condition = usable(weather) ? (String) weather.get("state") : "";
        Integer temperature = usable(weather) ? number(attributes(weather).get("temperature")) : null;
        String status = usable(house) ? ((String) house.get("state")).trim() : "", level = NOTE;
        if (usable(house) && attributes(house).get("level") instanceof String) level = (String) attributes(house).get("level");
        // A sensor made in Home Assistant's own settings has no attributes of its own, so "alert|Garage open" works too.
        int bar = status.indexOf('|');
        if (bar >= 0) {
            level = status.substring(0, bar).trim();
            status = status.substring(bar + 1).trim();
        }
        String quiet = status.toLowerCase(Locale.ROOT);
        if (quiet.equals("none") || quiet.equals("ok") || quiet.equals("clear")) status = "";
        if (status.length() > MAX_STATUS) status = status.substring(0, MAX_STATUS - 1).trim() + "\u2026";
        level = level.toLowerCase(Locale.ROOT);
        return new Readings(condition, temperature, status, level.equals(ALERT) || level.equals(WARN) || level.equals(GOOD) ? level : NOTE);
    }

    /** What to say on the settings page when an entity gives nothing, or empty when it is fine or not chosen. */
    static String problem(String name, String entity, Map<?, ?> snapshot) {
        if (entity.isEmpty() || usable(snapshot)) return "";
        if (snapshot == null) return " " + name + ": waiting for Home Assistant.";
        Object status = snapshot.get("status");
        if ("missing".equals(status)) return " " + name + ": " + entity + " is not in Home Assistant.";
        if ("disconnected".equals(status) || "connecting".equals(status) || "not_configured".equals(status)) {
            return " " + name + ": not connected to Home Assistant.";
        }
        return " " + name + ": " + entity + " has no reading.";
    }

    /** A snapshot that holds a reading: not missing, unknown or unavailable. */
    static boolean usable(Map<?, ?> snapshot) {
        if (snapshot == null) return false;
        Object status = snapshot.get("status"), state = snapshot.get("state");
        if (status != null && !"available".equals(status)) return false;
        return state instanceof String && !state.equals("unknown") && !state.equals("unavailable") && !((String) state).isEmpty();
    }

    private static Map<?, ?> attributes(Map<?, ?> snapshot) {
        Object attributes = snapshot.get("attributes");
        return attributes instanceof Map ? (Map<?, ?>) attributes : Collections.emptyMap();
    }

    private static Integer number(Object value) {
        try {
            double parsed = value instanceof Number ? ((Number) value).doubleValue()
                : value instanceof String ? Double.parseDouble(((String) value).trim()) : Double.NaN;
            return Double.isNaN(parsed) || Math.abs(parsed) > 100_000 ? null : (int) Math.round(parsed);
        } catch (NumberFormatException notANumber) {
            return null;
        }
    }

    /** The condition in words, for the settings page. */
    String words() {
        String words = condition.equals("partlycloudy") ? "partly cloudy" : condition.replace('-', ' ').replace('_', ' ');
        return words.isEmpty() ? words : words.substring(0, 1).toUpperCase(Locale.ROOT) + words.substring(1);
    }
}

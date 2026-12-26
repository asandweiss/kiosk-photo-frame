// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

import java.util.Collections;
import java.util.Locale;
import java.util.Map;

/** The outdoor weather and air quality, read from two Home Assistant entities. Immutable. */
final class Readings {
    static final Readings NONE = new Readings("", null, null);

    /** Home Assistant's name for the weather, such as "partlycloudy", or empty. */
    final String condition;
    /** Whole degrees in Home Assistant's own unit, or null. */
    final Integer temperature;
    /** The air quality index, or null. */
    final Integer air;

    Readings(String condition, Integer temperature, Integer air) {
        this.condition = condition;
        this.temperature = temperature;
        this.air = air;
    }

    /** From the latest snapshots Kiosk Satellite delivered, either of which may be null. */
    static Readings from(Map<?, ?> weather, Map<?, ?> air) {
        String condition = usable(weather) ? (String) weather.get("state") : "";
        Integer temperature = usable(weather) ? number(attributes(weather).get("temperature")) : null;
        Integer index = usable(air) ? number(air.get("state")) : null;
        return new Readings(condition, temperature, index != null && index >= 0 && index <= 999 ? index : null);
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

// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

import java.util.ArrayList;
import java.util.List;

/** Breaks a message into lines that fit. */
final class Lines {
    private Lines() {}

    interface Measure {
        float width(String text);
    }

    static List<String> wrap(String text, float room, Measure measure) {
        List<String> lines = new ArrayList<>();
        String line = "";
        for (String word : text.trim().split("\\s+")) {
            String longer = line.isEmpty() ? word : line + " " + word;
            if (!line.isEmpty() && measure.width(longer) > room) {
                lines.add(line);
                line = word;
            } else line = longer;
        }
        lines.add(line);
        return lines;
    }
}

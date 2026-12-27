// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Copies what Android recorded about earlier crashes of this app to the kiosk's log, which does not survive one. */
final class Crashes {
    private Crashes() {}

    static void report(Consumer<String> log) {
        try {
            Process reader = new ProcessBuilder("logcat", "-d", "-b", "crash", "-v", "time", "-t", "400").redirectErrorStream(true).start();
            List<String> lines = new ArrayList<>();
            try (BufferedReader in = new BufferedReader(new InputStreamReader(reader.getInputStream(), StandardCharsets.UTF_8))) {
                for (String line; (line = in.readLine()) != null; ) {
                    if (line.contains("kiosk_satellite") || line.contains("Abort message")) lines.add(line);
                }
            }
            // The latest few are enough to tell what happened.
            for (String line : lines.subList(Math.max(0, lines.size() - 6), lines.size())) log.accept("earlier crash: " + line);
        } catch (IOException | RuntimeException unavailable) {
            // Only a help for finding problems.
        }
    }
}

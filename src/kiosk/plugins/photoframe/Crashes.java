// SPDX-License-Identifier: Apache-2.0
package kiosk.plugins.photoframe;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.function.Consumer;

/** Copies what Android recorded about earlier crashes of this app to the kiosk's log, and how much memory it uses. */
final class Crashes {
    private Crashes() {}

    static void report(Consumer<String> log) {
        try {
            Process reader = new ProcessBuilder("logcat", "-d", "-b", "crash", "-v", "time", "-t", "160").redirectErrorStream(true).start();
            StringBuilder block = new StringBuilder();
            try (BufferedReader in = new BufferedReader(new InputStreamReader(reader.getInputStream(), StandardCharsets.UTF_8))) {
                for (String line; (line = in.readLine()) != null; ) {
                    if (block.length() + line.length() > 1500) {
                        log.accept("crash record: " + block);
                        block.setLength(0);
                    }
                    block.append(line).append('\n');
                }
            }
            log.accept("crash record end: " + block);
        } catch (IOException | RuntimeException unavailable) {
            log.accept("crash record unavailable: " + unavailable);
        }
    }

    /** Address space and memory in use, which a 32-bit app can run out of. */
    static String memory() {
        StringBuilder text = new StringBuilder();
        try {
            for (String line : new String(Files.readAllBytes(new File("/proc/self/status").toPath()), StandardCharsets.UTF_8).split("\n")) {
                if (line.startsWith("VmSize") || line.startsWith("VmRSS") || line.startsWith("Threads")) text.append(line.replaceAll("\\s+", " ")).append(' ');
            }
        } catch (IOException | RuntimeException | LinkageError unavailable) {
            text.append("memory unknown");
        }
        Runtime java = Runtime.getRuntime();
        return text.append("Java ").append((java.totalMemory() - java.freeMemory()) >> 20).append(" MB").toString();
    }
}

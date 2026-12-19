package com.kenshidroid;

import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Meitou writes these records to its own log even without logcat permission. */
final class PerformanceReport {
    private static final String MARKER = "meitou-profile-run";
    private static final String LOG = "dotnet/meitou/log.txt";
    private static final Pattern SIM = Pattern.compile(
            "simprof +[0-9.]+x (\\d+) fps, \\d+ ticks/s, \\d+ characters; ms a frame: in frame [0-9.]+, ahead [0-9.]+; ms a tick [0-9.]+");
    private static final Pattern SPIKE = Pattern.compile(
            "spike +frame \\d+: gpu [0-9.]+ ms \\(median [0-9.]+\\) \\[[a-zA-Z0-9 .,;:-]*\\] cpu [0-9.]+ ms \\(median [0-9.]+\\) \\[[a-zA-Z0-9 .,;:-]*\\]");
    private static final Pattern GPU = Pattern.compile("gpu-run +([a-z-]+)(?: +[0-9.]+){4}");
    private final ArrayDeque<String> samples = new ArrayDeque<>();
    private final StringBuilder gpu = new StringBuilder();
    private int windows, spikes, minFps = Integer.MAX_VALUE, maxFps;
    private String total;
    private boolean tail;

    // The game and launcher are separate processes. log.txt is shared by all instances and
    // appended across launches. Remember its boundary before CoreCLR starts, even on a crash.
    static void begin(File files, String instance, boolean enabled) {
        File marker = new File(files, MARKER);
        if (!enabled && !marker.exists()) return;
        try (DataOutputStream out = new DataOutputStream(new FileOutputStream(marker))) {
            if (enabled) {
                out.writeUTF(instance);
                out.writeLong(new File(files, LOG).length());
            }
        } catch (IOException ignored) { /* Diagnostics must never prevent launch. */ }
    }

    static PerformanceReport read(File files, String instance) {
        File marker = new File(files, MARKER);
        if (marker.length() == 0) return null;
        try (DataInputStream in = new DataInputStream(new FileInputStream(marker))) {
            if (!instance.equals(in.readUTF())) return null;
            long start = in.readLong();
            PerformanceReport report = new PerformanceReport();
            File log = new File(files, LOG);
            if (!log.isFile() || log.lastModified() < marker.lastModified()) return report;
            try (FileInputStream stream = new FileInputStream(log)) {
                long size = stream.getChannel().size();
                // GameLog may trim old runs when opening a large file.
                if (size < start || start > 10L * 1024 * 1024) start = 0;
                report.tail = size - start > 4L * 1024 * 1024;
                if (report.tail) start = size - 4L * 1024 * 1024;
                stream.getChannel().position(start);
                BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
                boolean active = report.tail;
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.startsWith("==== ")) {
                        report = new PerformanceReport();
                        active = (" " + line + " ").contains(" --log-spikes ");
                    } else if (active) report.accept(line);
                }
            }
            return report;
        } catch (IOException ignored) {
            return null;
        }
    }

    // Keep timings only. Free-form spike notes and command lines can contain file names.
    private void accept(String line) {
        if (line.startsWith("gpu-run")) {
            Matcher m = GPU.matcher(line);
            if (m.matches() && gpu.length() < 8192) {
                gpu.append(line).append('\n');
                if ("total".equals(m.group(1))) total = line.substring(line.indexOf("total") + 5).trim();
            }
            return;
        }
        Matcher m;
        if (line.startsWith("simprof")) {
            m = SIM.matcher(line);
            if (!m.lookingAt() || m.group(1).length() > 6) return;
            int fps = Integer.parseInt(m.group(1));
            minFps = Math.min(minFps, fps);
            maxFps = Math.max(maxFps, fps);
            windows++;
        } else if (line.startsWith("spike")) {
            m = SPIKE.matcher(line);
            if (!m.lookingAt()) return;
            spikes++;
        } else return;
        if (samples.size() == 500) samples.removeFirst();
        samples.addLast(m.group());
    }

    String summary() {
        if (windows == 0 && spikes == 0 && gpu.length() == 0) return "enabled, no samples recorded";
        return (tail ? "log tail, " : "") + "simulation windows: " + windows
                + (windows > 0 ? " (" + minFps + (maxFps == minFps ? "" : "-" + maxFps) + " FPS)" : "")
                + ", slow frames: " + spikes
                + (total == null ? ", GPU summary unavailable" : ", GPU ms (trimmed mean/p50/p95/max): " + total);
    }

    String details() {
        return summary() + "\nGPU stages in ms (trimmed mean / p50 / p95 / max)\n" + gpu
                + "\nLast " + samples.size() + " records (simulation every ~5 s of active play, slow frames only for CPU/GPU timings)\n"
                + String.join("\n", samples) + "\n";
    }
}

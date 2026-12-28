package com.kenshidroid;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.os.Build;

import com.kenshidroid.game.GameInstance;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * report.txt, the first file of a bug report zip (2026-12-02, after Zomdroid's): one page with the
 * device, the instance and its settings, a "Diagnosis:" block and the last three exits, so a report
 * can be read at a glance without opening every log.
 *
 * The diagnosis only points. Every rule is a failure once worked out by hand from a report; the logs
 * themselves are still in the zip, and "nothing known found" means nothing known, not nothing wrong.
 */
public final class ReportSummary {
    /** Only the end of each log is read: failures are at the end, and logs can be huge. */
    private static final int TAIL_BYTES = 2 * 1024 * 1024;

    /** SHA-256 of the release signing certificate (projects_keys/udarmolota_release.p12). */
    private static final String RELEASE_CERT_SHA256 =
            "F85A437A5090FB84B9EB2A4CBFF5ABC07E4D3BA2D5C4BE0259636F3A624ED2C6";

    /** MeitouClient's error when the Vulkan driver of a run offers no GPU at all. */
    private static final String NO_GPU = "No Vulkan physical devices";
    private static final String NO_GPU_FINDING =
            "The game found no GPU through the Vulkan driver of that run (\"No Vulkan physical devices\") and closed: the driver"
            + " does not fit this phone's GPU. Choose the phone's own driver (settings, Vulkan driver).";

    private ReportSummary() {}

    private static final class Rule {
        final Pattern pattern;
        final String finding;
        Rule(String regex, String finding) { pattern = Pattern.compile(regex); this.finding = finding; }
    }

    /** Signatures in the logs and what each means. Add a rule whenever a report is worked out by hand. */
    private static final Rule[] LOG_RULES = {
            new Rule("VK_ERROR_DEVICE_LOST|DEVICE LOST|DeviceLost",
                    "The Vulkan driver crashed (device lost): try another driver or renderer in the instance settings."),
            new Rule("OutOfMemoryException|OutOfMemoryError|Out of memory",
                    "The game ran out of memory: lower Texture quality in the instance settings, fewer texture-heavy mods."),
            new Rule("ReflectionTypeLoadException|Could not load file or assembly|TypeLoadException|MissingMethodException",
                    "A mod's code does not fit this game version (assembly load / missing method): check the mod versions."),
            new Rule("the game needs 1\\.3|No Vulkan 1\\.3 device",
                    "The phone's GPU driver offers an older Vulkan than 1.3, which MeitouClient needs: the phone is most likely"
                    + " below the minimum (Snapdragon 865 or Dimensity 1000, Vulkan 1.3). Another driver may start Kenshi"
                    + " (Adreno 6xx: the built-in Turnip; Mali: a PanVK build from the web), but at a low frame rate."),
            new Rule("lacks Vulkan features Meitou requires",
                    "The phone's GPU driver offers Vulkan 1.3 but lacks features MeitouClient needs (named in game_log.txt"
                    + " after \"lacks Vulkan features\"): Kenshi cannot run on this driver. Another driver (settings,"
                    + " Vulkan driver) may have them."),
            new Rule(NO_GPU, NO_GPU_FINDING),
    };

    /** The whole report.txt. Never throws: a part that fails says so and the rest goes on. */
    static String build(Context ctx, GameInstance gi, PerformanceReport profile) {
        StringBuilder sb = new StringBuilder(2048);
        sb.append("=== KenshiDroid Bug Report ===\n");
        File gamePath = gi != null ? new File(gi.getGamePath()) : null;
        List<ApplicationExitInfo> exits = exits(ctx);
        try {
            sb.append(diagnosis(gi, gamePath, exits));
        } catch (Throwable t) {
            sb.append("Diagnosis: failed (").append(t).append(")\n");
        }
        sb.append("Device   : ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n');
        sb.append("Android  : ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
        sb.append("Processor: ").append(processor()).append('\n');
        sb.append("Phone GPU: ").append(phoneGpu(ctx)).append('\n');
        sb.append("KenshiDroid: ").append(BuildConfig.VERSION_NAME).append(" (").append(BuildConfig.VERSION_CODE)
                .append(BuildConfig.DEBUG ? ", debug build" : "").append(")\n");
        sb.append("Signed   : ").append(signature(ctx)).append('\n');
        if (gi != null) {
            try { sb.append(instanceLines(gi, gamePath)); }
            catch (Throwable t) { sb.append("Instance : ").append(gi.getName()).append(" (settings unreadable: ").append(t).append(")\n"); }
            if (profile != null) sb.append("Profile  : ").append(profile.summary()).append(" (performance.txt)\n");
        } else {
            sb.append("Instance : (none)\n");
        }
        sb.append("RAM      : ").append(ram(ctx)).append('\n');
        sb.append("Last exits:\n");
        if (exits.isEmpty()) sb.append("           (none recorded)\n");
        SimpleDateFormat fmt = new SimpleDateFormat("dd.MM HH:mm:ss", Locale.US);
        for (int i = 0; i < Math.min(3, exits.size()); i++) {
            ApplicationExitInfo e = exits.get(i);
            sb.append("           ").append(fmt.format(new Date(e.getTimestamp()))).append(' ')
              .append(e.getProcessName()).append(": ").append(exitLine(e))
              .append(e.getRss() > 0 ? ", rss " + e.getRss() / 1024 + " MB" : "").append('\n');
        }
        sb.append("===========================\n");
        return sb.toString();
    }

    /**
     * The short summary in the bug report email's text, so a report can be answered without opening the zip: the main facts of
     * {@link #build}, taken from its own lines so the two never disagree. Reads logs: not for the UI thread.
     */
    public static String forEmail(Context ctx, GameInstance gi) {
        String[] report = build(ctx, gi, null).split("\n");
        StringBuilder sb = new StringBuilder();
        sb.append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
          .append(", Android ").append(Build.VERSION.RELEASE).append('\n');
        for (String label : new String[] { "Processor", "Phone GPU", "RAM", "KenshiDroid" })
            emailLine(sb, label, reportValue(report, label));
        String driver = reportValue(report, "Driver");
        // "built-in: Turnip v26 b10, Mesa 26.3 (built-in) (libvulkan_freedreno.so)": the name alone.
        if (driver != null) emailLine(sb, "Driver", driver.replaceAll(" \\([^()]*\\.so\\)$", "").replace(" (built-in)", ""));
        if (gi != null) emailLine(sb, "Settings", emailSettings(gi.settings(), new File(gi.getGamePath())));
        for (ApplicationExitInfo e : exits(ctx)) {
            if (!isGameExit(e)) continue;
            emailLine(sb, "Last exit", exitLine(e));
            break;
        }
        String atEnd = reportValue(report, "At end");
        if (atEnd != null) emailLine(sb, "At end", atEnd.replace("heat none, ", ""));
        emailDiagnosis(sb, report);
        return sb.toString().trim();
    }

    private static void emailLine(StringBuilder sb, String label, String value) {
        if (value != null) sb.append(label).append(": ").append(value).append('\n');
    }

    /** The preset (or that args.txt replaces it), texture quality, 3D resolution and mod count, in one line. */
    private static String emailSettings(InstanceSettings s, File gamePath) {
        com.kenshidroid.game.KenshiGraphics g = new com.kenshidroid.game.KenshiGraphics(s, gamePath);
        return (new File(gamePath, "args.txt").isFile() ? "args.txt" : presetInForce(s, g))
                + ", textures " + texturesInForce(g).replaceAll(" \\(\\d+\\)$", "")
                + ", 3D " + g.scalePercent() + " %, " + com.kenshidroid.game.KenshiEngine.activeMods(gamePath).size() + " mods";
    }

    /** The preset, and whether its values were changed in the game since. */
    private static String presetInForce(InstanceSettings s, com.kenshidroid.game.KenshiGraphics g) {
        return com.kenshidroid.game.KenshiEngine.presetLabel(s.getKenshiPreset()) + (g.preset() < 0 ? " changed in the game" : "");
    }

    private static String texturesInForce(com.kenshidroid.game.KenshiGraphics g) {
        return g.textures() < 0 ? "mixed" : com.kenshidroid.game.KenshiEngine.textureQualityLabel(g.textures());
    }

    /** The diagnosis, each finding without the advice after its colon (that is in report.txt). */
    private static void emailDiagnosis(StringBuilder sb, String[] report) {
        for (String line : report) {
            if (line.startsWith("Device ")) break;   // the diagnosis stands above it
            if (line.startsWith("Diagnosis: ")) sb.append(line).append('\n');
            if (!line.startsWith("  - ")) continue;
            int advice = line.indexOf(": ");
            emailLine(sb, "Diagnosis", line.substring(4, advice < 0 ? line.length() : advice));
        }
    }

    /** The value of report.txt's line with this label ("RAM      : ..."), or null without one. */
    private static String reportValue(String[] report, String label) {
        for (String line : report) {
            int colon = line.indexOf(':');
            if (colon > 0 && line.substring(0, colon).trim().equals(label)) return line.substring(colon + 1).trim();
        }
        return null;
    }

    // ---- instance ----

    private static String instanceLines(GameInstance gi, File gamePath) {
        InstanceSettings s = gi.settings();
        StringBuilder sb = new StringBuilder();
        String version = com.kenshidroid.game.KenshiEngine.versionOf(gamePath);
        if (version == null) version = "";
        sb.append("Instance : ").append(gi.getName()).append(" (")
          .append(version.isEmpty() ? "version unknown" : version)
          .append(gi.isComplete() ? "" : ", INCOMPLETE game files").append(")\n");
        currentKenshi = gi;
        return sb.append(kenshiLines(s, gamePath)).toString();
    }

    /** The engine, video settings, language and mods of a Kenshi instance (MeitouClient). */
    /** The Kenshi instance build() is reporting on, for the helpers below. */
    private static com.kenshidroid.game.GameInstance currentKenshi;

    private static String kenshiLines(InstanceSettings s, File gamePath) {
        StringBuilder sb = new StringBuilder();
        sb.append("Engine   : MeitouClient on .NET\n");
        sb.append("GPU      : ").append(kenshiGpu()).append('\n');
        com.kenshidroid.game.KenshiDrivers.Driver driver = currentKenshi == null ? null
                : com.kenshidroid.game.KenshiDrivers.find(RimDroidApplication.APP, s.getKenshiVkDriver());
        sb.append("Memory   : ").append(kenshiMemory()).append('\n');
        sb.append("FPS      : ").append(kenshiFps()).append('\n');
        sb.append("Heat     : ").append(kenshiHeat()).append('\n');
        sb.append("At end   : ").append(kenshiAtEnd()).append('\n');
        sb.append("Changed  : ").append(kenshiSettingChanges()).append('\n');
        String origin = driver != null && com.kenshidroid.game.KenshiDrivers.BUILTIN_ID.equals(driver.id) ? "built-in: " : "imported: ";
        sb.append("Driver   : ").append(driver != null ? origin + driver.name + " (" + driver.library.getName() + ")"
                : "the phone's own").append('\n');
        com.kenshidroid.game.KenshiGraphics g = new com.kenshidroid.game.KenshiGraphics(s, gamePath);
        sb.append("Video    : render scale ").append(s.getRenderScalePercent()).append(" %")
          .append(", textures ").append(texturesInForce(g))
          .append(", FPS cap ").append(g.fps() > 0 ? String.valueOf(g.fps()) : g.fps() == 0 ? "off" : "set in the game").append('\n');
        if (GpuInfo.query().isMali())   // the card "Problem settings for Mali"; "allowed": the game's own switches decide
            sb.append("Mali     : Ground blend and rain drops ").append(g.groundRain() ? "on" : "off")
              .append(", Christmas ").append(s.getKenshiChristmas() ? "allowed" : "off").append('\n');
        File args = new File(gamePath, "args.txt");
        sb.append("3D       : ").append(g.scalePercent()).append(" % of the screen (")
          .append(g.scale() > 0 ? "chosen" : g.scale() == 0 ? "preset" : "set in the game").append(")\n");
        sb.append("Options  : ").append(args.isFile() ? "args.txt: " + readFirstLines(args)
                : "preset " + presetInForce(s, g) + ": "
                  + String.join(" ", com.kenshidroid.game.KenshiEngine.presetArgs(s.getKenshiPreset()))).append('\n');
        sb.append("Language : ").append(com.kenshidroid.game.KenshiLanguage.current(gamePath)).append('\n');
        List<String> mods = com.kenshidroid.game.KenshiEngine.activeMods(gamePath);
        sb.append("Mods     : ").append(mods.size()).append(" active\n");
        int shown = Math.min(20, mods.size());
        for (int i = 0; i < shown; i++) sb.append("           ").append(mods.get(i)).append('\n');
        if (mods.size() > shown) sb.append("           ... and ").append(mods.size() - shown).append(" more (data/mods.cfg)\n");
        return sb.toString();
    }

    /** MeitouClient's log of the latest runs (LogExporter.kenshiLatestRuns), or "" without one. */
    private static String kenshiLog() {
        File log = new File(RimDroidApplication.APP.getFilesDir(), "dotnet/meitou/log.txt");
        if (!log.isFile()) return "";
        try { return LogExporter.kenshiLatestRuns(log); } catch (IOException e) { return ""; }
    }

    /**
     * The GPU as MeitouClient's latest run saw it: its "vulkan    <GPU>, driver <driver>" line and the Vulkan version
     * there or on the next lines (Adreno puts its driver branch and the version three lines below).
     */
    private static String kenshiGpu() {
        String text = kenshiLog();
        int at = text.lastIndexOf("\nvulkan    ");
        if (at < 0) return gpuFromGameLogcat();
        int end = text.indexOf('\n', at + 1);
        String line = text.substring(at + 1, end < 0 ? text.length() : end).substring("vulkan    ".length()).trim();
        // The driver's own lines follow (Adreno: date, compiler, then "Driver Branch: (...), Vulkan x.y.z").
        int next = end;
        for (int i = 0; i < 4 && next >= 0; i++) next = text.indexOf('\n', next + 1);
        String both = text.substring(at, next < 0 ? text.length() : next);
        String gpu = line.contains(", driver ") ? line.substring(0, line.indexOf(", driver ")) : line;
        java.util.regex.Matcher v = Pattern.compile("Vulkan (\\d+\\.\\d+(\\.\\d+)?)").matcher(both);
        java.util.regex.Matcher d = Pattern.compile("Driver Branch: \\(([^)]*)\\)|, driver ([^,\\n]{1,60})").matcher(both);
        String driver = null;
        while (d.find()) driver = d.group(1) != null ? d.group(1) : d.group(2);
        return gpu + (v.find() ? ", Vulkan " + v.group(1) : "") + (driver != null ? ", driver " + driver.trim() : "");
    }

    /**
     * The GPU from the game's logcat (native_engine.log, libvulkan.so's "device '<name>' api <x.y.z>" line), for a
     * run that ended before MeitouClient logged its own vulkan line: a driver below Vulkan 1.3 stops it there.
     */
    private static String gpuFromGameLogcat() {
        com.kenshidroid.game.GameInstance gi = currentKenshi;
        if (gi == null) return "unknown (no game run yet)";
        File log = new File(gi.getGamePath(), com.kenshidroid.game.NativeLog.FILE);
        if (!log.isFile()) return "unknown (no game run yet)";
        String text;
        try { text = tail(log); } catch (IOException e) { return "unknown (no game run yet)"; }
        java.util.regex.Matcher m = Pattern.compile("device '([^']+)' api (\\d+\\.\\d+(\\.\\d+)?)").matcher(text);
        String found = null;
        while (m.find()) found = m.group(1) + ", Vulkan " + m.group(2);
        return found != null ? found : "unknown (no game run yet)";
    }

    /**
     * The game's memory: the whole :clr process at its last exit (Android's exit record: .NET, the game's data, the
     * GPU's share of the phone's memory and the rest) and the GPU's memory alone in the latest run (libvulkan.so's
     * RimDroid/vkmem lines in native_engine.log: what MeitouClient allocated through Vulkan, live and peak).
     */
    private static String kenshiMemory() {
        String process = "unknown";
        try {
            for (ApplicationExitInfo e : exits(RimDroidApplication.APP)) {
                String p = e.getProcessName();
                if (p != null && p.endsWith(":clr") && e.getRss() > 0) {
                    process = String.format(Locale.US, "%.1f GB", e.getRss() / (1024.0 * 1024.0));
                    break;
                }
            }
        } catch (RuntimeException ignored) { }
        String gpu = "unknown";
        if (currentKenshi != null) {
            File log = new File(currentKenshi.getGamePath(), com.kenshidroid.game.NativeLog.FILE);
            try {
                java.util.regex.Matcher m = Pattern.compile("device memory live (\\d+) MB [^\\n]*?\\(peak (\\d+) MB")
                        .matcher(log.isFile() ? tail(log) : "");
                while (m.find()) gpu = String.format(Locale.US, "%.1f GB (peak %.1f GB)",
                        Integer.parseInt(m.group(1)) / 1024.0, Integer.parseInt(m.group(2)) / 1024.0);
            } catch (IOException ignored) { }
        }
        String heap = null;
        java.util.regex.Matcher net = Pattern.compile("memory {4}\\.NET heap (\\d+) MB, (\\d+) MB committed").matcher(kenshiNativeTail());
        while (net.find()) heap = String.format(Locale.US, "%.1f GB (%.1f GB committed)",
                Integer.parseInt(net.group(1)) / 1024.0, Integer.parseInt(net.group(2)) / 1024.0);
        return "game process " + process + " at the last exit, GPU " + gpu + (heap != null ? ", .NET " + heap : "") + " in the latest run";
    }

    /** native_engine.log of the latest run's end (the last TAIL_BYTES), "" without one. */
    private static String kenshiNativeTail() {
        if (currentKenshi == null) return "";
        File log = new File(currentKenshi.getGamePath(), com.kenshidroid.game.NativeLog.FILE);
        try { return log.isFile() ? tail(log) : ""; } catch (IOException e) { return ""; }
    }

    private static final Pattern STATE = Pattern.compile(
            "state at (\\d+(?:\\.\\d+)?) min: heat (\\w+) \\(headroom ([^)]+)\\), battery ([^,]+), game ([\\d.]+) GB(?: \\(([\\d.]+) in swap\\))?, system free ([\\d.]+) of ([\\d.]+) GB");

    /** Android's heat levels in order (game.StateLog's names), for the worst of a run. */
    private static final List<String> HEAT_LEVELS =
            java.util.Arrays.asList("none", "light", "moderate", "severe", "critical", "emergency", "shutdown");

    /**
     * The phone's heat in the latest run (game.StateLog's lines, one per 30 s): the last, the worst and when, the
     * battery's highest temperature, and the system's lowest free memory.
     */
    private static String kenshiHeat() {
        java.util.regex.Matcher m = STATE.matcher(kenshiNativeTail());
        String last = null, worst = null, worstAt = null, battery = null;
        double hottest = -1, lowestFree = Double.MAX_VALUE, total = 0;
        while (m.find()) {
            last = m.group(2);
            if (worst == null || HEAT_LEVELS.indexOf(last) > HEAT_LEVELS.indexOf(worst)) { worst = last; worstAt = m.group(1); }
            String b = m.group(4).replace(" C", "");
            try { double c = Double.parseDouble(b); if (c > hottest) { hottest = c; battery = m.group(4); } } catch (NumberFormatException ignored) { }
            lowestFree = Math.min(lowestFree, Double.parseDouble(m.group(7)));
            total = Double.parseDouble(m.group(8));
        }
        if (last == null) return "no measure (under 30 s of play, or a build before 0.1.2)";
        String heat = "none".equals(worst) ? "none during the run" : "last " + last + ", worst " + worst + " at " + worstAt + " min";
        return heat
                + (battery != null ? ", battery up to " + battery : "")
                + String.format(Locale.US, ", system memory free at least %.1f of %.1f GB", lowestFree, total);
    }

    /**
     * The graphics settings changed in the latest run (MeitouClient's "setting" lines, Android only): the last 8, newest
     * last, with the clock time of each, so the ones changed just before a crash stand at the end.
     */
    private static String kenshiSettingChanges() {
        java.util.regex.Matcher m = Pattern.compile("(?m)^\\d+-\\d+ (\\d+:\\d+:\\d+)\\.\\d+[^\\n]*?setting {3}([^\\n]+)")
                .matcher(kenshiNativeTail());
        java.util.ArrayDeque<String> last = new java.util.ArrayDeque<>();
        int n = 0;
        while (m.find()) {
            n++;
            last.addLast(m.group(1) + " " + m.group(2).trim());
            if (last.size() > 8) last.removeFirst();
        }
        if (n == 0) return "none in the latest run (or a build before 0.1.2)";
        StringBuilder sb = new StringBuilder().append(n).append(n == 1 ? " change" : " changes")
                .append(n > last.size() ? ", the last " + last.size() : "").append(':');
        for (String line : last) sb.append("\n           ").append(line);
        return sb.toString();
    }

    /**
     * The latest run's last 30 s: how long it ran, its frame rate, heat and memory (the last "fps" and "state" lines)
     * and where the camera was (MeitouClient's last "place" line).
     */
    private static String kenshiAtEnd() {
        String text = kenshiNativeTail();
        String state = null, minutes = null, fps = null, place = null;
        java.util.regex.Matcher m = STATE.matcher(text);
        while (m.find()) {
            minutes = m.group(1);
            state = "heat " + m.group(2) + ", game " + m.group(5) + " GB" + (m.group(6) != null ? " (" + m.group(6) + " in swap)" : "")
                    + ", system free " + m.group(7) + " GB";
        }
        m = Pattern.compile("fps (\\d+(?:\\.\\d+)?) over \\d+ s").matcher(text);
        while (m.find()) fps = m.group(1);
        m = Pattern.compile("place {5}([^\\n]+)").matcher(text);
        while (m.find()) place = m.group(1).trim();
        if (state == null && fps == null && place == null) return "unknown (a build before 0.1.2, or under 30 s of play)";
        StringBuilder sb = new StringBuilder();
        if (minutes != null) sb.append("after ").append(minutes).append(" min");
        if (fps != null) sb.append(sb.length() > 0 ? ", " : "").append(fps).append(" fps");
        if (state != null) sb.append(sb.length() > 0 ? ", " : "").append(state);
        if (place != null) sb.append(sb.length() > 0 ? ", " : "").append(place);
        return sb.toString();
    }

    /**
     * The frame rate of the latest run: libvulkan.so's "KenshiDroid/fps" lines in native_engine.log (one per 30 s of
     * play): their average, the lowest, and the last line's frame times.
     */
    private static String kenshiFps() {
        if (currentKenshi == null) return "unknown";
        File log = new File(currentKenshi.getGamePath(), com.kenshidroid.game.NativeLog.FILE);
        String text;
        try { text = log.isFile() ? tail(log) : ""; } catch (IOException e) { return "unknown"; }
        java.util.regex.Matcher m = Pattern.compile(
                "fps (\\d+(?:\\.\\d+)?) over \\d+ s, frame (\\d+(?:\\.\\d+)?) ms median, (\\d+(?:\\.\\d+)?) ms worst").matcher(text);
        int n = 0;
        double sum = 0, min = Double.MAX_VALUE;
        String median = null, worst = null;
        while (m.find()) {
            double fps = Double.parseDouble(m.group(1));
            n++;
            sum += fps;
            min = Math.min(min, fps);
            median = m.group(2);
            worst = m.group(3);
        }
        if (n == 0) return "no measure (under 30 s of play, or a build before 0.1.1)";
        return String.format(Locale.US, "%.1f average, %.1f lowest over %d min; last: frame %s ms median, %s ms worst 5 %%",
                sum / n, min, (n + 1) / 2, median, worst);
    }

    /** Marks a mod written for MeitouClient, whose code it does run (the engine's ModList.CodeManifestFile). */
    private static final String MEITOU_MANIFEST = "meitou.json";

    /**
     * Active Kenshi mods with a .dll in their folder and no Meitou manifest: RE_Kenshi plugins, whose code
     * MeitouClient does not run.
     */
    private static List<String> kenshiDllMods(File gamePath) {
        List<String> out = new java.util.ArrayList<>();
        for (String mod : com.kenshidroid.game.KenshiEngine.activeMods(gamePath)) {
            File dir = new File(new File(gamePath, "mods"), mod);
            if (!new File(dir, MEITOU_MANIFEST).isFile() && hasDll(dir, 3)) out.add(mod);
        }
        return out;
    }

    private static boolean hasDll(File dir, int depth) {
        File[] kids = dir.listFiles();
        if (kids == null) return false;
        for (File k : kids) {
            if (k.isFile() && k.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".dll")) return true;
            if (k.isDirectory() && depth > 0 && hasDll(k, depth - 1)) return true;
        }
        return false;
    }

    private static String readFirstLines(File f) {
        try {
            List<String> lines = java.nio.file.Files.readAllLines(f.toPath());
            return String.join(" ", lines).trim();
        } catch (java.io.IOException e) {
            return "unreadable";
        }
    }

    // ---- diagnosis ----

    private static String diagnosis(GameInstance gi, File gamePath, List<ApplicationExitInfo> exits) {
        Set<String> findings = new LinkedHashSet<>();
        if (!exits.isEmpty()) {
            ApplicationExitInfo last = exits.get(0);
            switch (last.getReason()) {
                case ApplicationExitInfo.REASON_LOW_MEMORY:
                    findings.add("Android closed the app for memory at the last exit (low-memory kill): "
                            + memoryAdvice(gi));
                    break;
                case ApplicationExitInfo.REASON_CRASH_NATIVE:
                    findings.add("The last exit was a native crash (" + exitLine(last) + "): the game logs stop without an error.");
                    break;
                case ApplicationExitInfo.REASON_ANR:
                    findings.add("The game hung and Android closed it (ANR): the stuck thread's stack is in exit_info.txt.");
                    break;
                case ApplicationExitInfo.REASON_CRASH:
                    findings.add("The last exit was a Java crash in the launcher: the stack is in logcat.txt / crash log.");
                    break;
                default:
                    break;
            }
            // Memory kills of the game a few exits back, not only the last one: a player who kept retrying
            // ends on some other exit (a swipe, an abort), and the kills during loading are the cause
            // (Vehicle Framework + 50 mods on 8 GB, 2026-12-03: five kills in half an hour, then a SIGABRT).
            int kills = 0;
            for (ApplicationExitInfo e : exits)
                if (e.getReason() == ApplicationExitInfo.REASON_LOW_MEMORY && isGameExit(e)) kills++;
            if (kills >= 2 && last.getReason() != ApplicationExitInfo.REASON_LOW_MEMORY)
                findings.add("Android closed the game for memory " + kills + " times in the last " + exits.size()
                        + " exits: " + memoryAdvice(gi));
            else if (kills >= 2)
                findings.add("It was not the first memory kill: " + kills + " in the last " + exits.size() + " exits.");
        }
        if (gi != null && gamePath != null) {
            if (com.kenshidroid.game.KenshiEngine.isKenshi(gi))
                for (String mod : kenshiDllMods(gamePath))
                    findings.add("Mod " + mod + " is an RE_Kenshi plugin (it has a .dll): MeitouClient does not run its"
                            + " code. Look for its \"[Meitou Client]\" port on the Workshop.");
            String text = logText(gamePath);
            if (com.kenshidroid.game.KenshiEngine.isKenshi(gi)) text += kenshiLog();
            for (Rule rule : LOG_RULES) if (rule.pattern.matcher(text).find()) findings.add(rule.finding);
            addDriverFindings(gi, findings);
            // A driver below Vulkan 1.3 is the whole story: the abort after it is MeitouClient giving up, not a crash.
            if (findings.stream().anyMatch(f -> f.startsWith("The phone's GPU driver offers")))
                findings.removeIf(f -> f.startsWith("The last exit was a native crash"));
        }
        if (findings.isEmpty()) return "Diagnosis: nothing known found\n";
        StringBuilder sb = new StringBuilder("Diagnosis:\n");
        for (String f : findings) sb.append("  - ").append(f).append('\n');
        return sb.toString();
    }

    /** What helps against Android closing the game for memory, with only the settings that can still go lower. */
    private static String memoryAdvice(GameInstance gi) {
        boolean lowest = gi != null && new com.kenshidroid.game.KenshiGraphics(gi).textures() >= com.kenshidroid.game.KenshiEngine.LOWEST_TEXTURES;
        return "restart the phone and close other apps, fewer texture-heavy mods, "
                + (lowest ? "Texture quality is already the lowest (the phone has too little free memory)."
                          : "lower Texture quality in the instance settings.");
    }

    /** What the chosen driver and the phone's own Vulkan version say, also when no log does. */
    private static void addDriverFindings(GameInstance gi, Set<String> findings) {
        Context ctx = RimDroidApplication.APP;
        com.kenshidroid.game.KenshiDrivers.Driver driver =
                com.kenshidroid.game.KenshiDrivers.find(ctx, gi.settings().getKenshiVkDriver());
        boolean wrongTurnip = com.kenshidroid.game.KenshiDrivers.isTurnipOnOtherGpu(driver);
        if (wrongTurnip) {
            findings.remove(NO_GPU_FINDING);   // the same failure, with its cause
            findings.add("The chosen Vulkan driver (" + driver.name + ") is Turnip, which works only on Adreno, and this phone has "
                    + GpuInfo.query().displayName() + ": the game closes at the start. Choose the phone's own driver (settings,"
                    + " Vulkan driver).");
        }
        // An imported or built-in driver that fits the GPU brings its own Vulkan version.
        if ((driver == null || wrongTurnip) && com.kenshidroid.game.KenshiDrivers.systemTooOld(ctx)
                && findings.stream().noneMatch(f -> f.startsWith("The phone's GPU driver offers")))
            findings.add("The phone's own driver has Vulkan " + GpuInfo.vulkanName(GpuInfo.systemVulkan(ctx)) + " and Kenshi needs"
                    + " 1.3: the phone is most likely below the minimum (Snapdragon 865 or Dimensity 1000, Vulkan 1.3).");
    }

    /** The end of the logs of the latest run. */
    private static String logText(File gamePath) {
        File[] logs = {
                new File(gamePath, "dotnet.log"),
                new File(gamePath, com.kenshidroid.game.NativeLog.FILE),
        };
        StringBuilder sb = new StringBuilder();
        for (File f : logs) {
            if (!f.isFile()) continue;
            try { sb.append(tail(f)).append('\n'); } catch (IOException ignored) { }
        }
        return sb.toString();
    }

    private static String tail(File file) throws IOException {
        try (RandomAccessFile f = new RandomAccessFile(file, "r")) {
            long len = f.length(), start = Math.max(0, len - TAIL_BYTES);
            byte[] buf = new byte[(int) (len - start)];
            f.seek(start);
            f.readFully(buf);
            return new String(buf, StandardCharsets.UTF_8);
        }
    }

    // ---- system ----

    private static List<ApplicationExitInfo> exits(Context ctx) {
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            return am.getHistoricalProcessExitReasons(ctx.getPackageName(), 0, 12);   // 3 shown, 12 for the memory-kill count
        } catch (Throwable t) {
            return new ArrayList<>();
        }
    }

    /** The game's process (:clr). A launcher idling in the background is killed for memory all the time. */
    private static boolean isGameExit(ApplicationExitInfo e) {
        String p = e.getProcessName();
        return p != null && p.endsWith(":clr");
    }

    private static String exitLine(ApplicationExitInfo e) {
        switch (e.getReason()) {
            case ApplicationExitInfo.REASON_EXIT_SELF: return "exit " + e.getStatus() + " (normal)";
            case ApplicationExitInfo.REASON_LOW_MEMORY: return "LOW MEMORY kill";
            case ApplicationExitInfo.REASON_ANR: return "ANR (hang)";
            case ApplicationExitInfo.REASON_CRASH: return "Java crash";
            case ApplicationExitInfo.REASON_CRASH_NATIVE: return "native crash" + signal(e.getStatus());
            case ApplicationExitInfo.REASON_SIGNALED: return "killed by signal" + signal(e.getStatus());
            case ApplicationExitInfo.REASON_USER_REQUESTED: return "closed by the user (swipe / force stop)";
            case ApplicationExitInfo.REASON_USER_STOPPED: return "stopped by the user";
            case ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE: return "killed for excessive resource use";
            case ApplicationExitInfo.REASON_FREEZER: return "killed while frozen in the background";
            case ApplicationExitInfo.REASON_DEPENDENCY_DIED: return "a process it depended on died";
            case ApplicationExitInfo.REASON_PACKAGE_UPDATED: return "the app was updated";
            case ApplicationExitInfo.REASON_PERMISSION_CHANGE: return "a permission was changed";
            default: return "reason " + e.getReason();
        }
    }

    private static String signal(int status) {
        switch (status) {
            case 3: return " SIGQUIT (3)";
            case 6: return " SIGABRT (6)";
            case 7: return " SIGBUS (7)";
            case 9: return " SIGKILL (9)";
            case 11: return " SIGSEGV (11)";
            default: return status != 0 ? " (" + status + ")" : "";
        }
    }

    /** The processor's maker and model as Android names them (from Android 12), else the board's name. */
    private static String processor() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !Build.UNKNOWN.equals(Build.SOC_MODEL))
            return Build.SOC_MANUFACTURER + " " + Build.SOC_MODEL;
        return Build.HARDWARE;
    }

    /** The phone's GPU and its own driver's Vulkan version, read by the launcher: known without a run of the game. */
    private static String phoneGpu(Context ctx) {
        try {
            GpuInfo gpu = GpuInfo.query();
            int vulkan = GpuInfo.systemVulkan(ctx);
            return (gpu.isKnownGpu() ? gpu.displayName() : "unknown") + ", own driver: "
                    + (vulkan > 0 ? "Vulkan " + GpuInfo.vulkanName(vulkan) : "Vulkan version unknown");
        } catch (Throwable t) {
            return "unknown (" + t + ")";
        }
    }

    private static String ram(Context ctx) {
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            return String.format(Locale.US, "%.1f GB total, %.1f GB available%s",
                    mi.totalMem / 1073741824.0, mi.availMem / 1073741824.0, mi.lowMemory ? " (LOW now)" : "");
        } catch (Throwable t) {
            return "unknown";
        }
    }

    /**
     * True when the installed APK is not signed with the release key: a copy repacked by someone else. Debug builds
     * (the developer's own test builds, debug-signed) never count.
     */
    public static boolean isRepacked(Context ctx) {
        if (com.kenshidroid.BuildConfig.DEBUG) return false;
        String s = signature(ctx);
        return !"release key".equals(s) && !"unknown".equals(s);
    }

    /** "release key", "debug key" (Android Studio), or "other key (first 8 hex)": a repacked copy. */
    private static String signature(Context ctx) {
        try {
            android.content.pm.PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(),
                    android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES);
            android.content.pm.Signature[] sigs = pi.signingInfo.getApkContentsSigners();
            if (sigs == null || sigs.length == 0) return "unknown";
            byte[] cert = sigs[0].toByteArray();
            byte[] d = java.security.MessageDigest.getInstance("SHA-256").digest(cert);
            StringBuilder hex = new StringBuilder();
            for (byte b : d) hex.append(String.format(Locale.US, "%02X", b));
            if (RELEASE_CERT_SHA256.contentEquals(hex)) return "release key";
            java.security.cert.X509Certificate x = (java.security.cert.X509Certificate)
                    java.security.cert.CertificateFactory.getInstance("X.509")
                            .generateCertificate(new java.io.ByteArrayInputStream(cert));
            if (x.getSubjectX500Principal().getName().contains("CN=Android Debug")) return "debug key";
            return "other key (" + hex.substring(0, 8) + ")";
        } catch (Throwable t) {
            return "unknown";
        }
    }
}

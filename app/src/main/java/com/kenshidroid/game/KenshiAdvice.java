package com.kenshidroid.game;

import android.app.ActivityManager;
import android.content.Context;

import com.kenshidroid.GpuInfo;
import com.kenshidroid.R;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What each graphics preset sets, for its description in the instance settings, and what suits this phone, for the light below the
 * buttons. The light is advice only: nothing is changed or refused because of it. Measured so far: an Adreno 840 and an Adreno 750 hold
 * ~30 FPS on High and ~20 on Ultra, a Mali-G615 MC2 has ~17 on Minimal; the other GPUs are placed by their class.
 */
public final class KenshiAdvice {
    public static final int MINIMAL = 0, MEDIUM = 1, HIGH = 2;

    /** The light: green, yellow, red, or none for a phone that can't be judged. */
    public static final int FINE = 0, LOWER_A_LITTLE = 1, LOWER = 2, UNKNOWN = -1;

    private static final double GB = 1073741824.0;
    /** No value: the option has no meaning in this preset. */
    private static final double NONE = Double.NaN;

    private enum Format { PERCENT, NUMBER, SWITCH, ANTI_ALIASING, ANISOTROPY, PARTICLES }

    /** An option of the presets: MeitouClient's saved row, its values from Minimal to Ultra, and whether it costs a lot of GPU time. */
    private static final class Option {
        final String row;
        final Format format;
        final boolean heavy;
        final double[] values;

        Option(String row, Format format, boolean heavy, double... values) {
            this.row = row;
            this.format = format;
            this.heavy = heavy;
            this.values = values;
        }
    }

    /** As KenshiEngine.presetArgs gives them (launcher-graphics.json after each preset). In the order of R.array.kp_option_names. */
    private static final Option[] OPTIONS = {
        new Option(KenshiGraphics.SCALE_ROW, Format.PERCENT, true, 0.67, 0.67, 0.83, 0.83),
        new Option("Object draw distance", Format.NUMBER, true, 3000, 4000, 5000, 8000),
        new Option("Distant towns (zones)", Format.NUMBER, false, 2, 4, 10, 10),
        new Option("Terrain material distance", Format.NUMBER, true, 6000, 10000, 15000, 30000),
        new Option("Large foliage range (F6 Meitou)", Format.NUMBER, false, 5050, 5050, 5050, 10000),
        new Option("Medium foliage range", Format.NUMBER, false, 1200, 1200, 2250, 3000),
        new Option("Small foliage range", Format.NUMBER, false, 350, 350, 1200, 1500),
        new Option("Grass density x", Format.PERCENT, false, 0.1, 0.1, 0.4, 0.4),
        new Option("Meitou: Shadows", Format.SWITCH, true, 0, 0, 1, 1),
        new Option("Shadow map size (game quality 0-2)", Format.NUMBER, false, NONE, NONE, 0, 1),
        new Option("Meitou: Ambient occlusion", Format.SWITCH, false, 0, 0, 1, 1),
        new Option("Meitou: Light shafts", Format.SWITCH, false, 0, 0, 1, 1),
        new Option("Anti-aliasing: 0 off 1 FXAA 2 SMAA 3 TAA 4 FSR 5 DLSS", Format.ANTI_ALIASING, false, 0, 0, 0, 5),
        new Option("Anisotropic filtering (texture filtering)", Format.ANISOTROPY, false, 0, 0, 0, 3),
        new Option("Weather particles: 0 off 1 quarter 2 half 3 auto 4 full", Format.PARTICLES, false, 0, 1, 1, 3),
        new Option("Meitou: Water", Format.SWITCH, false, 0, 0, 0, 1),
    };

    private KenshiAdvice() {}

    // ---- what a preset sets ----

    /** One line per option: "• Object draw distance: 5000". */
    public static String describe(Context context, int preset) {
        String[] names = context.getResources().getStringArray(R.array.kp_option_names);
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < OPTIONS.length; i++) {
            double value = OPTIONS[i].values[preset];
            if (!Double.isNaN(value)) line(text, names[i]).append(show(context, OPTIONS[i], value));
        }
        return text.toString();
    }

    /** The value {@code preset} gives a saved row; NaN when it is not among the options listed. */
    static double presetValue(String row, int preset) {
        for (Option o : OPTIONS) if (o.row.equals(row)) return o.values[preset];
        return NONE;
    }

    private static StringBuilder line(StringBuilder text, String name) {
        if (text.length() > 0) text.append('\n');
        return text.append("\u2022 ").append(name).append(": ");
    }

    private static String show(Context context, Option option, double value) {
        switch (option.format) {
            case PERCENT: return Math.round(value * 100) + " %";
            case NUMBER: return String.format(Locale.ROOT, "%d", Math.round(value));
            case ANISOTROPY: return value < 1 ? context.getString(R.string.kp_off) : (1 << Math.min(4, Math.round(value))) + "x";
            case PARTICLES:
                switch ((int) Math.round(value)) {
                    case 0: return context.getString(R.string.kp_off);
                    case 1: return "25 %";
                    case 2: return "50 %";
                    case 3: return context.getString(R.string.kp_auto);
                    default: return "100 %";
                }
            default: return context.getString(cost(option, value) > 0 ? R.string.kp_on : R.string.kp_off);
        }
    }

    /** What a value costs, comparable within one option. FXAA and SMAA cost next to nothing. */
    private static double cost(Option option, double value) {
        if (option.format == Format.SWITCH) return value > 0 ? 1 : 0;
        if (option.format == Format.ANTI_ALIASING) return value >= 3 ? 1 : 0;
        return value;
    }

    // ---- what suits this phone ----

    /** The highest preset this phone should run smoothly, never above HIGH; UNKNOWN for a GPU that can't be judged. */
    public static int preset(Context context) {
        int byGpu = byGpu(GpuInfo.query());
        double ram = ramGb(context);
        if (byGpu == UNKNOWN) return UNKNOWN;
        return ram < 6.5 ? MINIMAL : ram < 9 ? Math.min(byGpu, MEDIUM) : byGpu;   // sold as 6 and 8 GB
    }

    /** The finest texture level for this phone's memory: 1 High, 2 Medium, 3 Low. */
    public static int textures(Context context) {
        double ram = ramGb(context);
        return ram < 9 ? 3 : ram < 14 ? 2 : 1;
    }

    /** Below what the game needs: no settings make it smooth, so the light must not say they are fine. */
    private static boolean isWeak(GpuInfo gpu) {
        if (gpu.isAdreno()) return gpu.adrenoModel < 650;
        int model = maliModel(gpu.renderer);
        return model > 0 && (model < 77 || model == 310 || model == 510
                || (model == 610 || model == 615) && maliCores(gpu.renderer) < 4);
    }

    private static int byGpu(GpuInfo gpu) {
        if (!gpu.isKnownGpu()) return UNKNOWN;
        if (gpu.isAdreno()) {
            int a = gpu.adrenoModel;
            if (a >= 830 || a == 750) return HIGH;
            return a >= 825 || a >= 730 && a < 750 && a != 732 ? MEDIUM : MINIMAL;
        }
        String name = gpu.renderer.toLowerCase(Locale.ROOT);
        if (gpu.isMali()) {
            int model = maliModel(gpu.renderer);
            if (name.contains("g1-ultra") || name.contains("g1 ultra")) return HIGH;
            if (model == 0) return UNKNOWN;
            if (name.contains("immortalis") && (model == 720 || model >= 925)) return HIGH;
            return model == 710 || model == 715 || model >= 720 ? MEDIUM : MINIMAL;
        }
        Matcher xclipse = Pattern.compile("xclipse\\s*(\\d{3})").matcher(name);
        if (xclipse.find()) return Integer.parseInt(xclipse.group(1)) >= 940 ? MEDIUM : MINIMAL;
        return UNKNOWN;
    }

    /** 615 for "Mali-G615 MC2"; 0 when there is none. */
    private static int maliModel(String renderer) {
        Matcher m = Pattern.compile("(?i)(?:mali|immortalis)-g(\\d{2,3})").matcher(renderer == null ? "" : renderer);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    /** 2 for "Mali-G615 MC2"; many when the driver does not say. */
    private static int maliCores(String renderer) {
        Matcher m = Pattern.compile("(?i)\\bmc(\\d+)").matcher(renderer == null ? "" : renderer);
        return m.find() ? Integer.parseInt(m.group(1)) : Integer.MAX_VALUE;
    }

    private static double ramGb(Context context) {
        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        context.getSystemService(ActivityManager.class).getMemoryInfo(memory);
        return memory.totalMem / GB;
    }

    /** The light for the settings in force, and what to lower. */
    public static final class Verdict {
        public final int light;
        /** "• Object draw distance: 8000 → 5000", a line each; empty when all is fine. */
        public final String excess;

        Verdict(int light, String excess) {
            this.light = light;
            this.excess = excess;
        }
    }

    /**
     * Compares the graphics in force with the preset that suits this phone. Lower is fine: the player gave up looks for speed. Yellow is up
     * to the next preset, red is an option that costs much set beyond that.
     */
    public static Verdict judge(Context context, KenshiGraphics now) {
        int suits = preset(context);
        if (suits == UNKNOWN || now.hasOwnArgs()) return new Verdict(UNKNOWN, "");
        String[] names = context.getResources().getStringArray(R.array.kp_option_names);
        StringBuilder text = new StringBuilder();
        int light = FINE;
        for (int i = 0; i < OPTIONS.length; i++) {
            Option o = OPTIONS[i];
            double value = now.value(o.row), good = o.values[suits];
            if (Double.isNaN(value) || Double.isNaN(good) || cost(o, value) <= cost(o, good) * 1.02 + 0.001) continue;
            line(text, names[i]).append(show(context, o, value)).append(" \u2192 ").append(show(context, o, good));
            double next = Math.max(cost(o, o.values[suits + 1]), cost(o, good) * 1.25);
            light = Math.max(light, o.heavy && cost(o, value) > next * 1.02 + 0.001 ? LOWER : LOWER_A_LITTLE);
        }
        if (light == FINE && isWeak(GpuInfo.query())) light = UNKNOWN;
        return new Verdict(light, text.toString());
    }

    /** The light for the textures in force, by the phone's memory; {@code finest} is the lowest number of the three levels. */
    public static int judgeTextures(Context context, KenshiGraphics now, int finest) {
        if (now.hasOwnArgs()) return UNKNOWN;
        int above = textures(context) - finest;
        return above <= 0 ? FINE : above == 1 ? LOWER_A_LITTLE : LOWER;
    }
}

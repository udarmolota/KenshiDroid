package com.kenshidroid.game;

import android.util.Log;

import com.kenshidroid.GpuInfo;
import com.kenshidroid.InstanceSettings;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/**
 * An instance's graphics as chosen in the launcher: the preset, the texture level, the 3D resolution and the frame-rate cap. A choice is
 * written into the game's own settings (Meitou/meitou.user.json) once, by the game's next start, and its work ends there: later starts
 * pass no graphics options, so whatever the player changes in the game stays. MeitouClient does the writing (--save-graphics) and leaves
 * launcher-graphics.json beside its settings with the choice's id and all graphics settings as they were then: a start that dies before
 * that repeats the choice, and any setting that differs later was changed in the game (no preset is in force then, but the player's own).
 * An instance with args.txt is left out of this: its options act on every start, as before.
 */
public final class KenshiGraphics {
    private static final String TAG = "KenshiDroid/graphics";

    /** What a choice covers, as bits (InstanceSettings.getKenshiGraphicsPending). */
    private static final int PRESET = 1, TEXTURES = 2, SCALE = 4, FPS = 8, GROUND_RAIN = 16;

    /** The answer of preset(), textures(), scale() and fps() when the game's settings hold something the launcher does not offer. */
    public static final int CUSTOM = -1;

    /** The id of an instance's first start, before any choice. */
    private static final String FIRST = "first";

    /** MeitouClient's own frame limit, for "No limit". */
    private static final int GAME_FPS_LIMIT = 150;

    /** Rows of MeitouClient's saved graphics (WorldFrame's slider labels). */
    static final String SCALE_ROW = "Render scale (upscaler)";
    private static final String DISTANCE_ROW = "Object draw distance";
    private static final String[] TEXTURE_ROWS =
            { "Character texture quality", "Terrain texture quality", "Object & foliage texture quality" };

    /**
     * The two effects that fault on Mali GPUs, as MeitouClient saves them. There the launcher switches them off once, with the next start,
     * and offers one switch for both; from then on the game's settings decide, as for the rest.
     */
    private static final String GROUND_ROW = "Meitou: Ground blend", RAIN_ROW = "Meitou: Rain drops and puddles";

    /** Ends the id of every choice written on a Mali: the two rows are among what is written. */
    private static final String MALI_ID = "-mali";

    private final InstanceSettings settings;
    private final boolean ownArgs;
    private final boolean mali = GpuInfo.query().isMali();
    /** The game's settings, its saved graphics, and those as the launcher's last choices left them; null without them. */
    private final JSONObject config, graphics, written;
    /** The id of the last choice the game has written into its settings; null for none. */
    private final String writtenId;
    /** Whether the game has written GROUND_ROW and RAIN_ROW from the launcher (MALI_ID). */
    private final boolean groundRainWritten;

    public KenshiGraphics(GameInstance gi) {
        this(gi.settings(), new File(gi.getGamePath()));
    }

    public KenshiGraphics(InstanceSettings settings, File game) {
        this.settings = settings;
        ownArgs = new File(game, "args.txt").isFile();
        File data = new File(game, "Meitou");
        config = read(new File(data, "meitou.user.json"));
        graphics = config == null ? null : config.optJSONObject("graphics");
        JSONObject done = read(new File(data, "launcher-graphics.json"));
        written = done == null ? null : done.optJSONObject("graphics");
        // A settings file that lost the values (deleted, or reset by the game) needs them written again.
        String id = written == null || !holds(graphics, written) ? null : done.optString("id", null);
        groundRainWritten = id != null && id.endsWith(MALI_ID);
        writtenId = groundRainWritten ? id.substring(0, id.length() - MALI_ID.length()) : id;
    }

    // ---- choices ----

    /** A preset: also takes the 3D resolution back to the preset's. Minimal, the way out after a crash, lowers the textures too. */
    public void choosePreset(int preset) {
        settings.setKenshiPreset(preset);
        settings.setKenshi3dScale(0);
        int bits = PRESET;
        if (preset == 0 && (textures() < InstanceSettings.KENSHI_DEFAULT_TEXTURES)) {
            settings.setKenshiTexQuality(InstanceSettings.KENSHI_DEFAULT_TEXTURES);
            bits |= TEXTURES;
        }
        request(bits);
    }

    public void chooseTextures(int level) {
        settings.setKenshiTexQuality(level);
        request(TEXTURES);
    }

    /** One of InstanceSettings.KENSHI_3D_SCALES; 0 is the preset's own. */
    public void chooseScale(int percent) {
        settings.setKenshi3dScale(percent);
        request(SCALE);
    }

    /** 30, 60 or 0 for no limit. */
    public void chooseFps(int cap) {
        settings.setFpsCap(cap);
        request(FPS);
    }

    /** On a Mali: Ground blend and the rain's drops and puddles, both on or both off. */
    public void chooseGroundRain(boolean on) {
        settings.setKenshiGroundRain(on);
        request(GROUND_RAIN);
    }

    private void request(int bits) {
        settings.setKenshiGraphicsRequest(pending() | bits, Long.toString(System.currentTimeMillis()));
    }

    // ---- what the next start passes ----

    /** The bits of the choices the game has not written into its settings yet. */
    private int pending() {
        int bits;
        if (writtenId == null) {   // never yet: all of them, but a 3D resolution or a cap only if chosen
            bits = PRESET | TEXTURES | (settings.getKenshi3dScale() > 0 ? SCALE : 0)
                    | (settings.getFpsCap() > 0 ? FPS : 0) | settings.getKenshiGraphicsPending();
        } else {
            bits = writtenId.equals(requestId()) ? 0 : settings.getKenshiGraphicsPending();
        }
        if (!mali) return bits & ~GROUND_RAIN;
        return groundRainWritten ? bits : bits | GROUND_RAIN;
    }

    /**
     * MeitouClient's graphics options for the next start: the choices still to be written, with --save-graphics, or none. Without ray-traced
     * light in any case: no phone runs it, and the device is then made without it.
     */
    public List<String> args() {
        List<String> a = new ArrayList<>();
        a.add("--no-gi");
        int bits = pending();
        if (bits == 0) return a;

        int preset = settings.getKenshiPreset(), scale = settings.getKenshi3dScale();
        if ((bits & PRESET) != 0) a.addAll(KenshiEngine.presetArgs(preset));
        if ((bits & SCALE) != 0 || ((bits & PRESET) != 0 && scale > 0)) {   // after the preset's own, so it wins
            int percent = scale > 0 ? scale : KenshiEngine.presetRenderScale(preset);
            Collections.addAll(a, "--render-scale", String.format(Locale.ROOT, "%.2f", percent / 100f));
        }
        if ((bits & TEXTURES) != 0) Collections.addAll(a, "--texture-quality", String.valueOf(settings.getKenshiTexQuality()));
        if ((bits & FPS) != 0) {
            int cap = settings.getFpsCap();
            Collections.addAll(a, "--fps-limit", String.valueOf(cap > 0 ? cap : GAME_FPS_LIMIT));
        }
        if (mali && (bits & (PRESET | GROUND_RAIN)) != 0) {   // a preset does not turn them on again, nor off
            Collections.addAll(a, wanted(GROUND_ROW) ? "--meitou" : "--faithful", "groundblend");
            Collections.addAll(a, "--wet-world", wanted(RAIN_ROW) ? "on" : "off");
        }

        // Until 0.1.5 the game already kept what was changed in it on Ultra: the first start after the update keeps that too, and takes only
        // what the options override.
        boolean keepUltra = writtenId == null && preset >= 3 && settings.getKenshiGraphicsRequest().isEmpty()
                && graphics != null && graphics.has(DISTANCE_ROW);
        Collections.addAll(a, "--save-graphics", (bits & PRESET) != 0 && !keepUltra ? "preset" : "options",
                mali ? requestId() + MALI_ID : requestId());
        return a;
    }

    /** The id of the last choice; FIRST while the player has chosen nothing (not stored: this may be the game's process). */
    private String requestId() {
        String id = settings.getKenshiGraphicsRequest();
        return id.isEmpty() ? FIRST : id;
    }

    // ---- what is in force: a choice still to be written, or what the game's settings hold ----

    /**
     * 0 Minimal .. 3 Ultra, or CUSTOM when any graphics setting was changed in the game. The textures and the 3D resolution chosen in the
     * launcher don't count: they are choices beside the preset.
     */
    public int preset() {
        int bits = pending();
        if (ownArgs || (bits & PRESET) != 0 || written == null) return settings.getKenshiPreset();
        for (Iterator<String> it = written.keys(); it.hasNext(); ) {
            String row = it.next();
            boolean rewritten = ((bits & TEXTURES) != 0 && isTexture(row)) || ((bits & SCALE) != 0 && SCALE_ROW.equals(row));
            if (!rewritten && differs(graphics.optDouble(row), written.optDouble(row))) return CUSTOM;
        }
        return settings.getKenshiPreset();
    }

    /** 0 Maximum .. 4 Lowest, or CUSTOM when the game's three texture settings differ from each other. */
    public int textures() {
        if (ownArgs || (pending() & TEXTURES) != 0) return settings.getKenshiTexQuality();
        int level = CUSTOM;
        for (String row : TEXTURE_ROWS) {
            double v = graphics.optDouble(row);
            if (Double.isNaN(v) || (level != CUSTOM && Math.round(v) != level)) return CUSTOM;
            level = (int) Math.round(v);
        }
        return level;
    }

    /** The game's levels for characters, terrain and objects while textures() is CUSTOM; null when they can't be read. */
    public int[] mixedTextures() {
        if (graphics == null) return null;
        int[] levels = new int[TEXTURE_ROWS.length];
        for (int i = 0; i < levels.length; i++) {
            double v = graphics.optDouble(TEXTURE_ROWS[i]);
            if (Double.isNaN(v) || Math.round(v) < 0 || Math.round(v) > 4) return null;
            levels[i] = (int) Math.round(v);
        }
        return levels;
    }

    /** One of InstanceSettings.KENSHI_3D_SCALES (0: the preset's), or CUSTOM for another scale set in the game. */
    public int scale() {
        if (ownArgs || (pending() & (SCALE | PRESET)) != 0) return settings.getKenshi3dScale();
        double v = graphics.optDouble(SCALE_ROW);
        if (Double.isNaN(v) || !differs(v, written.optDouble(SCALE_ROW))) return settings.getKenshi3dScale();
        for (int s : InstanceSettings.KENSHI_3D_SCALES) if (s > 0 && Math.round(v * 100) == s) return s;
        return CUSTOM;
    }

    /** The 3D resolution in percent of the screen, whatever set it. */
    public int scalePercent() {
        if (!ownArgs && (pending() & (SCALE | PRESET)) == 0) {
            double v = graphics.optDouble(SCALE_ROW);
            if (!Double.isNaN(v)) return (int) Math.round(v * 100);
        }
        int s = settings.getKenshi3dScale();
        return s > 0 ? s : KenshiEngine.presetRenderScale(settings.getKenshiPreset());
    }

    /** On a Mali: whether Ground blend or the rain's drops and puddles are on, chosen here or in the game. */
    public boolean groundRain() { return wanted(GROUND_ROW) || wanted(RAIN_ROW); }

    private boolean wanted(String row) {
        if (ownArgs || (pending() & GROUND_RAIN) != 0 || graphics == null) return settings.getKenshiGroundRain();
        return graphics.optDouble(row, 0) > 0;
    }

    /** Whether the instance's args.txt sets the graphics instead of the launcher and the game. */
    public boolean hasOwnArgs() { return ownArgs; }

    /** A graphics setting in force, by the game's name for it: the chosen preset's until the game has written it. NaN when unknown. */
    double value(String row) {
        if (SCALE_ROW.equals(row)) return scalePercent() / 100.0;
        if ((pending() & PRESET) != 0 || graphics == null) return KenshiAdvice.presetValue(row, settings.getKenshiPreset());
        return graphics.optDouble(row);
    }

    /** 30, 60, 0 for no limit (the game's own, 120 and more), or CUSTOM for another limit set in the game. */
    public int fps() {
        if (ownArgs || (pending() & FPS) != 0 || config == null) return settings.getFpsCap();
        int limit = config.optInt("fpsLimit", GAME_FPS_LIMIT);
        return limit == 30 || limit == 60 ? limit : limit <= 0 || limit >= 120 ? 0 : CUSTOM;
    }

    // ---- files ----

    private static boolean isTexture(String row) {
        for (String t : TEXTURE_ROWS) if (t.equals(row)) return true;
        return false;
    }

    /** Whether the game's settings still have the values a choice wrote (most of them: an engine update may rename a row). */
    private static boolean holds(JSONObject graphics, JSONObject written) {
        if (graphics == null) return false;
        int found = 0;
        for (Iterator<String> it = written.keys(); it.hasNext(); ) if (graphics.has(it.next())) found++;
        return found * 2 > written.length();
    }

    /** More than what a slider's own rounding does between two starts. */
    private static boolean differs(double now, double then) {
        return Math.abs(now - then) > Math.max(0.011, Math.abs(then) * 0.01);
    }

    private static JSONObject read(File file) {
        if (!file.isFile()) return null;
        try {
            return new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
        } catch (IOException | JSONException e) {
            Log.w(TAG, "cannot read " + file + ": " + e.getMessage());
            return null;
        }
    }
}

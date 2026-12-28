package com.kenshidroid;

import android.content.SharedPreferences;

import com.kenshidroid.LauncherPreferences.Renderer;
import com.kenshidroid.LauncherPreferences.VulkanDriverOption;

import java.util.List;

/**
 * Per-instance launch settings: renderer, Vulkan driver, debug, interpreter mode. Each instance
 * keeps its own (e.g. one instance on the System driver, another on Turnip; debug only on a test
 * instance). Stored in the shared prefs under an {@code inst:<name>:} prefix.
 *
 * Defaults fall back to the corresponding GLOBAL {@link LauncherPreferences} value, so existing
 * single-instance users keep their current setup on first run after the per-instance migration, and
 * brand-new instances start from the same sane defaults (ZINK_ZFA + System driver + debug off).
 *
 * Render scale and the on-screen controls layout remain GLOBAL (read by GameActivity / the controls
 * editor, which aren't instance-scoped) — by design.
 */
public class InstanceSettings {

    private final SharedPreferences p;
    private final String pfx;
    private final LauncherPreferences global;

    private final String instanceName;

    public InstanceSettings(String instanceName) {
        this.instanceName = instanceName;
        global = LauncherPreferences.requireSingleton();
        p = global.getSharedPrefs();
        pfx = "inst:" + instanceName + ":";
    }

    // --- Renderer ---
    public Renderer getRenderer() {
        String def = global.getRenderer().name();
        try { return Renderer.valueOf(p.getString(pfx + "renderer", def)); }
        catch (Exception e) { return Renderer.ZINK_ZFA; }
    }

    public void setRenderer(Renderer r) {
        p.edit().putString(pfx + "renderer", r.name()).apply();
    }

    // --- Vulkan driver (.so file name; "" = System / phone driver) ---
    public String getVulkanDriverSo() {
        return p.getString(pfx + "driver_so", global.getVulkanDriverSo());
    }

    public void setVulkanDriverSo(String soName) {
        p.edit().putString(pfx + "driver_so", soName).apply();
    }

    /** True if this instance has its OWN driver choice stored (vs. inheriting the global default). */
    public boolean hasExplicitDriver() {
        return p.contains(pfx + "driver_so");
    }

    /** Index of the selected driver in {@link LauncherPreferences#VULKAN_DRIVERS} (0 if unknown). */
    public int getVulkanDriverIndex() {
        String so = getVulkanDriverSo();
        List<VulkanDriverOption> drivers = LauncherPreferences.VULKAN_DRIVERS;
        for (int i = 0; i < drivers.size(); i++) {
            if (drivers.get(i).soName.equals(so)) return i;
        }
        return 0;
    }

    // --- Debug ---
    // Debug is a throwaway diagnostic (extra box64 logging), NOT something to inherit: new
    // instances always start with it OFF, regardless of the (now-vestigial) global debug flag.
    // Inheriting global.isDebug() used to turn debug ON for every new instance when the global
    // flag was left enabled from the old global-settings design — which slowed launches.
    public boolean isDebug() {
        return p.getBoolean(pfx + "debug", false);
    }

    public void setDebug(boolean v) {
        p.edit().putBoolean(pfx + "debug", v).apply();
    }

    // --- Drag-to-pan (move the camera by dragging the map with a finger). Default OFF (changed
    // 2026-07-23): with it on, a stray drag on the bare map moves the camera when the user meant to
    // tap; opt-in for those who want it. ---
    public boolean isDragPan() {
        return p.getBoolean(pfx + "drag_pan", false);
    }

    public void setDragPan(boolean v) {
        p.edit().putBoolean(pfx + "drag_pan", v).apply();
    }

    // --- Mirrored (180°-rotated) landscape. Still a FIXED orientation, just the opposite one:
    // a USB-C gamepad cradle holds the phone in one physical pose, which may be the reverse of ours,
    // making the game unplayable for those users. Deliberately NOT sensor-based — free rotation
    // re-exposes the flip-induced resolution drift (each flip fires surfaceChanged and could leave
    // the game stuck in a stretched menu), which is why GameActivity pins a single landscape. ---
    public boolean isReverseLandscape() {
        return p.getBoolean(pfx + "reverse_landscape", false);
    }

    public void setReverseLandscape(boolean v) {
        p.edit().putBoolean(pfx + "reverse_landscape", v).apply();
    }

    // --- A fixed monitor resolution instead of filling the screen, letterboxed with black margins.
    // Asked for by players coming from PC emulators, who wanted 720p specifically. Both modes keep
    // 720 lines (our readability floor) and differ only in shape: 16:9 suits ordinary phones, 4:3
    // suits near-square foldables, where 16:9 would waste a third of the screen. Fewer pixels than
    // any device-relative preset, and the margins give the on-screen buttons somewhere to sit that
    // isn't on top of the map. Overrides the render-scale setting while on. Default OFF. ---
    // The "720" in the names is historical: the black-margin presets render 768 lines since
    // 2026-10-13 (1366x768 and 1024x768, RimWorld's own minimum height). Stored values unchanged.
    public static final int FIXED_NONE = 0, FIXED_720_16_9 = 1, FIXED_720_4_3 = 2;

    public int getFixedResMode() {
        return p.getInt(pfx + "fixed_res", FIXED_NONE);
    }

    public void setFixedResMode(int mode) {
        p.edit().putInt(pfx + "fixed_res", mode).apply();
    }

    // --- Frame-rate cap (0 = uncapped, else 30/60…). RimWorld is CPU-bound under emulation, so
    // capping the render rate evens out the FPS swings AND frees CPU for the simulation → steadier,
    // often higher TPS. Default 0 (uncapped). ---
    // RimWorld 1.7: the phone-sized UI scale is written into the game's Prefs.xml once; after that
    // the player's own choice in the game's options stays.
    public boolean isUiScaleDefaulted() {
        return p.getBoolean(pfx + "ui_scale_defaulted", false);
    }

    public void setUiScaleDefaulted() {
        p.edit().putBoolean(pfx + "ui_scale_defaulted", true).apply();
    }

    public int getFpsCap() {
        return p.getInt(pfx + "fps_cap", 0);
    }

    public void setFpsCap(int fps) {
        p.edit().putInt(pfx + "fps_cap", fps).apply();
    }

    // --- Texture compression tier. The box64 GL shim drops top mip level(s) of big mipped 2D
    // textures — no recompression, the game already ships every smaller mip. Measured on a 5-DLC
    // 1.6 colony (peak of simultaneously live textures, ~500 MB unshrunk):
    //   NONE  — every big texture halved. The baseline everyone gets; visually indistinguishable.
    //   LOW   — plus quarter for >=4096 (the transient bake giants): ~349 MB saved with only 6
    //           textures deep-shifted; item/plant atlases stay at half.
    //   ULTRA — quarter from >=2048 too (36 textures, ~398 MB): the last ~50 MB and slightly more
    //           FPS (those atlases are sampled every frame), at the cost of blurry vegetation.
    // Pawn/animal atlases are FBO render targets — never touched at any tier. New pref key: the
    // old "tex_shrink" was a boolean, reading it as an int would throw.
    // RimWorld 1.7: NONE halves textures from 2048 on a side, LOW from 1024, ULTRA from 512. ---
    public static final int TEX_NONE = 0, TEX_LOW = 1, TEX_ULTRA = 2;

    /**
     * Low for a new instance: on the native engine it is the difference between loading and the
     * low-memory killer on an 8 GB phone with a big mod list (TECNO, 86 mods, 2026-10-11), and it
     * costs nothing visible. An instance played before the default changed keeps what it had (No),
     * stored the first time it is asked, so it never changes behind the player's back.
     */
    public int getTexTier() {
        if (p.contains(pfx + "tex_tier")) return p.getInt(pfx + "tex_tier", TEX_LOW);
        int tier = hasBeenPlayed() ? TEX_NONE : TEX_LOW;
        setTexTier(tier);
        return tier;
    }

    public void setTexTier(int tier) {
        p.edit().putInt(pfx + "tex_tier", tier).apply();
    }

    /** Whether the instance was launched before: each launch leaves its log in the instance folder. */
    private boolean hasBeenPlayed() {
        AppStorage st = AppStorage.getSingleton();
        if (st == null) return true;   // cannot tell: keep the old default rather than change it
        java.io.File dir = st.getInstanceDir(instanceName);
        return new java.io.File(dir, "rimdroid.log").exists() || new java.io.File(dir, "box64.log").exists()
                || new java.io.File(dir, "native_engine").exists();
    }

    /**
     * Kenshi: MeitouClient's texture level, 0 Maximum .. 4 Fugly (--texture-quality). 3 (Low) by default: what the
     * --low-end preset the instance starts with chose before this setting existed.
     */
    public int getKenshiTexQuality() {
        return Math.max(0, Math.min(4, p.getInt(pfx + "kenshi_tex_quality", KENSHI_DEFAULT_TEXTURES)));
    }

    public static final int KENSHI_DEFAULT_TEXTURES = 3;

    public void setKenshiTexQuality(int level) {
        p.edit().putInt(pfx + "kenshi_tex_quality", Math.max(0, Math.min(4, level))).apply();
    }

    // --- Kenshi's graphics preset for a phone (KenshiEngine.presetArgs): 0 Minimal (default), 1 Medium, 2 High, 3 Ultra ---
    public int getKenshiPreset() {
        return Math.max(0, Math.min(3, p.getInt(pfx + "kenshi_preset", 0)));
    }

    public void setKenshiPreset(int level) {
        p.edit().putInt(pfx + "kenshi_preset", Math.max(0, Math.min(3, level))).apply();
    }

    // --- The last graphics choice (preset, textures, 3D, FPS) the game is to write into its own settings: what it covers and its id,
    // "" before the first (game.KenshiGraphics) ---
    public int getKenshiGraphicsPending() {
        return p.getInt(pfx + "kenshi_graphics_pending", 0);
    }

    public String getKenshiGraphicsRequest() {
        return p.getString(pfx + "kenshi_graphics_request", "");
    }

    public void setKenshiGraphicsRequest(int pending, String id) {
        p.edit().putInt(pfx + "kenshi_graphics_pending", pending).putString(pfx + "kenshi_graphics_request", id).apply();
    }

    public boolean getKenshiPerformanceDiagnostics() {
        return p.getBoolean(pfx + "kenshi_performance_diagnostics", false);
    }

    public void setKenshiPerformanceDiagnostics(boolean enabled) {
        p.edit().putBoolean(pfx + "kenshi_performance_diagnostics", enabled).apply();
    }

    /** Kenshi: MeitouClient's phone layout of its HUD (--mobile-hud). Off by default while it is being built. */
    public boolean getKenshiMobileHud() {
        return p.getBoolean(pfx + "kenshi_mobile_hud", false);
    }

    public void setKenshiMobileHud(boolean enabled) {
        p.edit().putBoolean(pfx + "kenshi_mobile_hud", enabled).apply();
    }

    // --- Kenshi: what faults on Mali GPUs (the card "Problem settings for Mali"), off there until the player switches it on. On any other GPU
    // the card is not shown and the game's own settings decide. ---

    /**
     * MeitouClient's Ground blend (sand and soil drawn up the foot of buildings and rocks) and its rain drops and puddles, as last chosen in the
     * launcher; game.KenshiGraphics writes them into the game's settings and says what is in force. On a Mali-G720 the first made the GPU
     * drop frames and ended the game (2775 faults in report 28122026_2259, none in _2349 with it off), the second froze it in the rain
     * (29122026_0028; four rains without a fault in _0107 with it off).
     */
    public boolean getKenshiGroundRain() {
        return p.getBoolean(pfx + "kenshi_ground_rain", false);
    }

    public void setKenshiGroundRain(boolean enabled) {
        p.edit().putBoolean(pfx + "kenshi_ground_rain", enabled).apply();
    }

    /**
     * MeitouClient's Christmas event (23 to 31 December: a scene on the main menu, hats and beards, lights, trees, snow). Off, the game runs
     * without it whatever its own switches say (MEITOU_CHRISTMAS=0): on Mali the menu scene ended the game at every start, before the
     * player could reach those (reports 28122026_1207 and _1007).
     */
    public boolean getKenshiChristmas() {
        return !GpuInfo.query().isMali() || p.getBoolean(pfx + "kenshi_christmas", false);
    }

    public void setKenshiChristmas(boolean enabled) {
        p.edit().putBoolean(pfx + "kenshi_christmas", enabled).apply();
    }

    /** Whether MeitouClient's Christmas event runs today: 23 to 31 December by the phone's clock, as the engine counts it. */
    public static boolean kenshiChristmasDays() {
        java.util.Calendar now = java.util.Calendar.getInstance();
        return now.get(java.util.Calendar.MONTH) == java.util.Calendar.DECEMBER && now.get(java.util.Calendar.DAY_OF_MONTH) >= 23;
    }

    // --- Kenshi's 3D resolution: MeitouClient's --render-scale in percent of the screen, 0 = as the preset has it.
    // 67 % is the floor: below it the world turns to mush (and a stored 50 from 0.1.1's first builds reads as 0). ---
    public static final int[] KENSHI_3D_SCALES = { 0, 100, 83, 67 };

    public int getKenshi3dScale() {
        int v = p.getInt(pfx + "kenshi_3d_scale", 0);
        for (int s : KENSHI_3D_SCALES) if (s == v) return v;
        return 0;
    }

    public void setKenshi3dScale(int percent) {
        p.edit().putInt(pfx + "kenshi_3d_scale", percent).apply();
    }

    // --- Kenshi's Vulkan driver: an imported one's id (game.KenshiDrivers), "" for the phone's own ---
    public String getKenshiVkDriver() {
        // Never chosen: KenshiDrivers.defaultId (the built-in Turnip or the phone's, by the GPU). "" chosen is the phone's.
        if (!p.contains(pfx + "kenshi_vk_driver")) return com.kenshidroid.game.KenshiDrivers.defaultId();
        return p.getString(pfx + "kenshi_vk_driver", "");
    }

    public void setKenshiVkDriver(String id) {
        p.edit().putString(pfx + "kenshi_vk_driver", id == null ? "" : id).apply();
    }

    /** Whether the player asked not to see the warning about this phone's own driver and the presets with light again. */
    public boolean isOwnDriverWarningOff() {
        return p.getBoolean(pfx + "kenshi_own_driver_warning_off", false);
    }

    public void setOwnDriverWarningOff() {
        p.edit().putBoolean(pfx + "kenshi_own_driver_warning_off", true).apply();
    }

    // --- Haptic feedback: light vibration tick on on-screen button presses. Default OFF. ---
    public boolean isHapticFeedback() {
        return p.getBoolean(pfx + "haptic", global.isHapticFeedback());
    }

    public void setHapticFeedback(boolean v) {
        p.edit().putBoolean(pfx + "haptic", v).apply();
    }

    // --- Compatibility mode: box64 dynarec tuning that dodges the deep "won't launch past the loading
    // dots / black screen" bug on affected devices (Adreno 610/725, weak-Vulkan Mali). Discovered via a
    // tester: sets BOX64_DYNAREC_WEAKBARRIER=2 + BOX64_DYNAREC_X87DOUBLE=1 in GameLauncher (reshapes the
    // FP/barrier codegen so the bad pattern is avoided). Default OFF — devices that already launch keep the
    // safer/faster defaults; turn ON only if the game won't start. (A workaround, not the root fix.)
    public boolean isCompatibilityMode() {
        return p.getBoolean(pfx + "compat_mode", false);
    }

    public void setCompatibilityMode(boolean v) {
        p.edit().putBoolean(pfx + "compat_mode", v).apply();
    }

    // --- Extra env vars (KEY=VALUE, space-separated). Per-instance, falls back to the global value. ---
    // Power-user / diagnostic knob applied last in GameLauncher, so it can OVERRIDE the box64 defaults.
    // E.g. "BOX64_DYNAREC_ALIGNED_ATOMICS=1" (Mali/Cortex save-corruption test) or
    // "BOX64_DYNAREC_STRONGMEM=2" (FPS A/B). Lets us test box64 knobs without a rebuild per variant.
    public String getEnvVars() {
        return p.getString(pfx + "env_vars", global.getEnvVars());
    }

    public void setEnvVars(String v) {
        if (v == null || v.trim().isEmpty()) p.edit().remove(pfx + "env_vars").apply();
        else p.edit().putString(pfx + "env_vars", v.trim()).apply();
    }

    // --- Render scale (per-instance; the device floor stays a global static) ---
    public int getRenderScalePercent() {
        int v = p.getInt(pfx + "render_scale_pct", global.getRenderScalePercent());
        return Math.max(LauncherPreferences.RENDER_SCALE_ABS_MIN, Math.min(100, v));
    }

    public void setRenderScalePercent(int pct) {
        p.edit().putInt(pfx + "render_scale_pct",
                Math.max(LauncherPreferences.RENDER_SCALE_ABS_MIN, Math.min(100, pct))).apply();
    }

    /** Stored scale raised to the per-device floor (>=1280x768), as a 0..1 fraction. */
    public float getEffectiveRenderScale(int surfaceW, int surfaceH) {
        int eff = Math.max(getRenderScalePercent(), LauncherPreferences.minRenderScalePercent(surfaceW, surfaceH));
        return Math.min(100, eff) / 100f;
    }

    // --- On-screen controls layout (per-instance JSON) ---
    public String getControlsJson() {
        String json = p.getString(pfx + "controls", global.getControlsJson());
        if (json == null || p.getBoolean(pfx + "meitou_icons", false)) return json;
        String renewed = com.kenshidroid.input.IconPacks.withMeitouIcons(json);
        if (!renewed.equals(json)) setControlsJson(renewed);
        return renewed;
    }

    public void setControlsJson(String json) {
        // A layout saved from now on keeps the icon pack chosen for it (see getControlsJson).
        p.edit().putString(pfx + "controls", json).putBoolean(pfx + "meitou_icons", true).apply();
    }

    public void clearControlsJson() {
        p.edit().remove(pfx + "controls").apply();
    }

    /**
     * Remove all stored keys for an instance (call when the instance is deleted, and before one is
     * installed under that name). Every key under its prefix: a fixed list missed the newer ones
     * (engine, texture tier, text and UI scale...), and a new instance with the same name inherited
     * them; a 1.6 instance made where a deleted 1.7 "RimWorld" had been started on box64 + native
     * Mono with the 1.7 instance's settings and got the driver notice meant for box64 (2026-12-02).
     */
    public static void delete(String instanceName) {
        SharedPreferences p = LauncherPreferences.requireSingleton().getSharedPrefs();
        String pfx = "inst:" + instanceName + ":";
        SharedPreferences.Editor e = p.edit();
        for (String key : p.getAll().keySet()) if (key.startsWith(pfx)) e.remove(key);
        e.apply();
    }
}


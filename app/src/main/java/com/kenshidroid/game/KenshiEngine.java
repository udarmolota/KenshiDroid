package com.kenshidroid.game;

import android.content.Context;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Kenshi on .NET: MeitouClient, the open reimplementation of Kenshi's engine, run by ClrActivity on the
 * stock .NET runtime for Android (see {@link DotnetEngine} for the runtime itself). Unlike RimWorld, the
 * game's assemblies are not the player's: MeitouClient is built from source (tools/kenshi/build-meitou.ps1)
 * and rides in the APK; the instance folder holds only the player's Kenshi files, which MeitouClient
 * reads (data/, locale/, kenshi_x64.exe, resources.cfg, mods/).
 */
public final class KenshiEngine {
    private static final String TAG = "KenshiDroid/engine";

    /** Where the build put MeitouClient's assemblies inside the APK (flat: assemblies only). */
    static final String MEITOU_ASSETS = "dotnet/meitou";
    /** Where the build put the startup hook (tools/kenshi/clrhooks). */
    static final String HOOKS_ASSETS = "dotnet/kenshihooks";
    static final String HOOKS_DLL = "KenshiDroidClrHooks.dll";
    /** The assembly ClrActivity executes. */
    static final String MAIN_ASSEMBLY = "MeitouClient.dll";

    private KenshiEngine() {}

    /** The instance holds Kenshi's files: MeitouClient's own test for an install (data/gamedata.base). */
    public static boolean isKenshi(GameInstance gi) {
        return new File(gi.getGamePath(), "data/gamedata.base").isFile();
    }

    /** The game's executable names, as MeitouClient's GameInstall looks for them: Steam's, then GOG's. */
    private static final String STEAM_EXE = "kenshi_x64.exe", GOG_EXE = "kenshi_GOG_x64.exe";

    /** The Kenshi executable in a folder (Steam's or GOG's), or null when it has neither. */
    public static File executable(File dir) {
        for (String name : new String[] { STEAM_EXE, GOG_EXE }) {
            File f = new File(dir, name);
            if (f.isFile()) return f;
        }
        return null;
    }

    /** The size of kenshi_x64.exe in Kenshi 1.0.68 (Steam), the build MeitouClient is written against. */
    private static final long EXE_SIZE_1_0_68 = 36_718_592L;

    /**
     * The version of the Kenshi copy in a folder, for the instance card: "1.0.68" when the executable is that
     * build's (by size: hashing 36 MB for every card is not worth it), "" for a build this app does not know,
     * null when the folder is not Kenshi.
     */
    public static String versionOf(File dir) {
        if (!new File(dir, "data/gamedata.base").isFile()) return null;
        if (new File(dir, STEAM_EXE).length() == EXE_SIZE_1_0_68) return "1.0.68";
        // GOG's build: its executable's size for 1.0.68 is not known yet, so the card names the store instead.
        return new File(dir, GOG_EXE).isFile() ? "GOG" : "";
    }

    /** The graphics presets' names, for a report: InstanceSettings.getKenshiPreset() 0..3. */
    private static final String[] PRESETS = { "Minimal", "Medium", "High", "Ultra" };

    public static String presetLabel(int preset) {
        return PRESETS[Math.max(0, Math.min(PRESETS.length - 1, preset))];
    }

    /**
     * MeitouClient's options for a graphics preset, one argument per element, which the game writes into its own settings once
     * (KenshiGraphics). Minimal to High start from --low-end
     * (MeitouClient's potato-PC settings: no shadows, reflections, AO or anti-aliasing, sparse grass) with the 3D at 0.83
     * of the screen and its earlier draw distances; the options after it override its values, as MeitouClient reads its
     * command line in order.
     * High: --low-end with Ultra's light given back, the cheap part of Ultra's look (on an Adreno 750 Ultra's terrain,
     * objects and water reflections cost ~55 ms a frame, its shadows, SSAO and light shafts far less): shadows to the
     * same range as on Ultra, but on a 1024 map with the cheapest filter (objects took ~14 ms of ~24 on the Adreno 750
     * in a small town, a big one has more), SSAO, light shafts. Medium: the 3D at 0.67 of the screen, shorter object
     * and distant-town ranges, lighter water, the land's detailed texturing to 10000 (--low-end's 15000). Minimal: the
     * 3D at 0.67 too (lower turns the world to mush), shorter ranges still, no weather particles, the lightest water,
     * the land's detailed texturing to 6000 and a coarser far terrain mesh (terrain error 20): on a Mali-G615 MC2 the
     * terrain took ~28 of ~40 ms a frame.
     * Ultra, for the strongest phones: no --low-end, but MeitouClient's own look without ray-traced light, the 3D at
     * 0.83 as on High, no ground parallax or tessellated ground (on an Adreno 750 Ultra's terrain cost ~27 ms a frame,
     * and an Adreno 840's own driver lost the device in Ultra's first seconds), shadows (2048, range 5000, a softer
     * filter), SSAO, temporal anti-aliasing, waves without water reflections (~11 ms on the Adreno 750), objects to
     * 8000 and large foliage to 10000, 0.4 of the grass, 8x anisotropic filtering.
     * High and Ultra draw the small and medium foliage further than --low-end (350 and 1200) and than what follows Ultra's large range
     * (700 and 2400): with the camera zoomed out, stones and plants appeared right by the character.
     * Only Ultra blends the ground into buildings and rocks (15 % of the GPU frame in a town and 4 % in a valley, on an RTX 3050 at
     * MeitouClient's Low, and hard to see on a phone). Minimal and Medium leave out the rain's drops and puddles (4 % while it rains) and the
     * blood on walls and objects too, as MeitouClient's own Low and Medium do.
     * The instance settings describe the presets from KenshiAdvice.OPTIONS: change the values there too.
     */
    public static java.util.List<String> presetArgs(int preset) {
        java.util.List<String> a = new java.util.ArrayList<>();
        if (preset >= 3) {
            java.util.Collections.addAll(a, "--render-scale", "0.83");
        } else {
            // MeitouClient 0.45 to 0.53 made --low-end coarser (its Potato tier: 3D at 0.75, objects to 4000, grass and
            // plants at a quarter of their distance): these are its values as the presets were measured with.
            java.util.Collections.addAll(a, "--low-end", "--render-scale", "0.83", "--object-distance", "5000",
                    "--distant-range", "10", "--material-distance", "15000", "--terrain-error", "16",
                    "--foliage-range", "4", "--grass-range", "8", "--foliage-lod", "1");
        }
        if (preset >= 3) {
            java.util.Collections.addAll(a, "--meitou", "ao,aa,water", "--faithful", "parallax,displace",
                    "--shadow-range", "5000", "--shadow-quality", "1", "--shadow-filter", "1", "--water-reflection", "0",
                    "--object-distance", "8000", "--range-large", "10000", "--range-medium", "3000",
                    "--range-small", "1500", "--grass-density", "0.4", "--anisotropy", "8");
        } else if (preset == 2) {
            java.util.Collections.addAll(a, "--meitou", "ao,shadows,shafts", "--shadow-range", "5000",
                    "--shadow-quality", "0", "--shadow-filter", "0", "--range-medium", "2250",
                    "--range-small", "1200", "--grass-density", "0.4", "--faithful", "groundblend");
        } else if (preset == 1) {
            java.util.Collections.addAll(a, "--render-scale", "0.67", "--object-distance", "4000",
                    "--distant-range", "4", "--water-ocean", "128", "--material-distance", "10000",
                    "--faithful", "groundblend,bloodsurfaces", "--wet-world", "off");
        } else if (preset <= 0) {
            java.util.Collections.addAll(a, "--render-scale", "0.67", "--object-distance", "3000",
                    "--distant-range", "2", "--weather-particles", "0", "--water-grid", "256", "--water-ocean", "64",
                    "--material-distance", "6000", "--terrain-error", "20",
                    "--faithful", "groundblend,bloodsurfaces", "--wet-world", "off");
        }
        return a;
    }

    /** Whether a preset draws shadows, SSAO and the like (presetArgs): High and Ultra. */
    public static boolean presetHasLight(int preset) {
        return preset >= 2;
    }

    /** The 3D resolution a preset gives, in percent of the screen (presetArgs' --render-scale; --low-end's 0.83). */
    public static int presetRenderScale(int preset) {
        return preset <= 1 ? 67 : 83;   // High keeps --low-end's 0.83, Ultra sets the same
    }

    /** MeitouClient's names of its texture levels (--texture-quality 0..4), for a report. */
    private static final String[] TEXTURE_LEVELS = { "Maximum", "High", "Medium", "Low", "Lowest" };

    /** The lowest texture level (MeitouClient calls it Fugly). */
    public static final int LOWEST_TEXTURES = TEXTURE_LEVELS.length - 1;

    /** The texture level for a report, named as in the instance settings. */
    public static String textureQualityLabel(int level) {
        return level >= 0 && level < TEXTURE_LEVELS.length ? TEXTURE_LEVELS[level] + " (" + level + ")" : String.valueOf(level);
    }

    /** Where mods go in an instance: Kenshi's "mods", RimWorld's "Mods". */
    public static File modsFolder(GameInstance gi) {
        return new File(gi.getGamePath(), isKenshi(gi) ? "mods" : "Mods");
    }

    /** The mods data/mods.cfg enables, in load order (KenshiMods.enabled). */
    public static java.util.List<String> activeMods(File game) {
        return KenshiMods.enabled(game);
    }

    /** MeitouClient's assemblies, copied out of the APK once per APK install. */
    public static File meitouDir(Context context) throws IOException {
        return DotnetEngine.extracted(context, MEITOU_ASSETS).getCanonicalFile();
    }

    /** The assembly to execute; the host makes its folder the working directory. */
    public static File mainAssembly(Context context) throws IOException {
        return new File(meitouDir(context), MAIN_ASSEMBLY);
    }

    /** MeitouClient's own data (saves, caches, settings, log) inside the instance, next to the game's files. */
    public static File dataDir(GameInstance gi) {
        return new File(gi.getGamePath(), "Meitou");
    }

    /**
     * Runtime properties for coreclr_initialize: the stock framework plus MeitouClient's assemblies as the
     * trusted platform assemblies, native libraries from the app's library folder, the startup hook, and
     * the runtime settings MeitouClient's own runtimeconfig.json asks for (that file is read by the
     * desktop host, not by coreclr_initialize): no tiered compilation, so that methods are compiled once.
     */
    static List<String[]> propertiesFor(Context context, GameInstance gi) throws IOException {
        File framework = DotnetEngine.frameworkDir(context).getCanonicalFile();
        File meitou = meitouDir(context);
        File hook = new File(DotnetEngine.extracted(context, HOOKS_ASSETS).getCanonicalFile(), HOOKS_DLL);

        Set<String> names = new HashSet<>();
        StringBuilder tpa = new StringBuilder();
        int game = append(tpa, names, framework);
        int own = append(tpa, names, meitou);
        if (hook.isFile()) tpa.append(':').append(hook.getAbsolutePath());
        Log.i(TAG, "TPA: " + game + " framework + " + own + " MeitouClient assemblies, hook " + hook.isFile());

        String nativeLibs = context.getApplicationInfo().nativeLibraryDir;
        linkDesktopNames(meitou, nativeLibs);

        List<String[]> props = new ArrayList<>();
        props.add(new String[] { "TRUSTED_PLATFORM_ASSEMBLIES", tpa.toString() });
        props.add(new String[] { "APP_PATHS", meitou.getAbsolutePath() });
        props.add(new String[] { "APP_CONTEXT_BASE_DIRECTORY", meitou.getAbsolutePath() + "/" });
        props.add(new String[] { "NATIVE_DLL_SEARCH_DIRECTORIES", nativeLibs + ":" + meitou.getAbsolutePath() });
        props.add(new String[] { "RUNTIME_IDENTIFIER", "android-arm64" });
        if (hook.isFile()) props.add(new String[] { "STARTUP_HOOKS", hook.getAbsolutePath() });
        props.add(new String[] { "System.Runtime.TieredCompilation", "false" });
        props.add(new String[] { "System.Runtime.TieredPGO", "false" });
        return props;
    }

    /** Appends the .dll files of a folder whose names are not in the list yet; returns how many. */
    private static int append(StringBuilder tpa, Set<String> names, File dir) {
        int count = 0;
        File[] files = dir.listFiles();
        if (files == null) return 0;
        for (File f : files) {
            String n = f.getName();
            if (!n.endsWith(".dll") || !names.add(n.toLowerCase(Locale.ROOT))) continue;
            if (tpa.length() > 0) tpa.append(':');
            tpa.append(f.getAbsolutePath());
            count++;
        }
        return count;
    }

    /**
     * Silk.NET loads its native libraries itself, looking next to the assemblies first, under the names of the
     * platform it takes this for (Linux: libglfw.so.3, libvulkan.so.1; Android: libvulkan.so): links under
     * those names to the app's libraries. libglfw.so is our GLFW (glfw_android.c), libvulkan.so our wrapper
     * around the system loader (vulkan_wrapper.c: the FPS counter, BC re-encoding for GPUs without BC).
     * Without a file named libvulkan.so here, Silk.NET's Android name went to the linker, which answers with
     * the system's libvulkan.so, a public library: the wrapper was never loaded.
     * libzstd.so is for ZstdNet, which unpacks what a multiplayer server sends: the zstd of the Steam download
     * (zstd-jni in app/build.gradle, its version is in the file name) exports the plain ZSTD_ functions as well.
     */
    private static final String[][] DESKTOP_NAMES = {
            { "libglfw.so.3", "libglfw.so" },
            { "libvulkan.so.1", "libvulkan.so" },
            { "libvulkan.so", "libvulkan.so" },
            { "libopenal.so.1", "libopenal.so" },
            { "libzstd.so", "libzstd-jni-1.5.7-6.so" },
    };

    private static void linkDesktopNames(File meitou, String nativeLibs) {
        for (String[] pair : DESKTOP_NAMES) {
            File link = new File(meitou, pair[0]), target = new File(nativeLibs, pair[1]);
            try {
                if (link.exists() || isLink(link)) Os.remove(link.getAbsolutePath());
                Os.symlink(target.getAbsolutePath(), link.getAbsolutePath());
            } catch (ErrnoException e) {
                Log.w(TAG, "cannot link " + link + " to " + target + ": " + e.getMessage());
            }
        }
    }

    private static boolean isLink(File f) {
        try {
            return OsConstants.S_ISLNK(Os.lstat(f.getAbsolutePath()).st_mode);
        } catch (ErrnoException e) {
            return false;
        }
    }
}

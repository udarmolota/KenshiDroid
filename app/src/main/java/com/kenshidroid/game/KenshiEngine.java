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

    /** The size of kenshi_x64.exe in Kenshi 1.0.68 (Steam), the build MeitouClient is written against. */
    private static final long EXE_SIZE_1_0_68 = 36_718_592L;

    /**
     * The version of the Kenshi copy in a folder, for the instance card: "1.0.68" when the executable is that
     * build's (by size: hashing 36 MB for every card is not worth it), "" for a build this app does not know,
     * null when the folder is not Kenshi.
     */
    public static String versionOf(File dir) {
        if (!new File(dir, "data/gamedata.base").isFile()) return null;
        return new File(dir, "kenshi_x64.exe").length() == EXE_SIZE_1_0_68 ? "1.0.68" : "";
    }

    /**
     * The instance's texture setting (InstanceSettings' tiers, shown as Settings > Video's texture choice) as
     * MeitouClient's own texture quality (--texture-quality: how many top mip levels every compressed texture drops
     * as it loads, 0 = full resolution): no compression = full, low = half the side (a quarter of the memory),
     * ultra low = a quarter of the side. MeitouClient lowers the resolution itself, so libvulkan.so's own shrink is
     * off for Kenshi (ClrActivity).
     */
    public static int textureQuality(int texTier) {
        switch (texTier) {
            case com.kenshidroid.InstanceSettings.TEX_NONE: return 0;
            case com.kenshidroid.InstanceSettings.TEX_ULTRA: return 2;
            default: return 1;
        }
    }

    /** The texture setting for a report: the resolution MeitouClient loads textures at. */
    public static String textureQualityLabel(int texTier) {
        switch (textureQuality(texTier)) {
            case 0: return "full resolution";
            case 1: return "half resolution";
            default: return "quarter resolution";
        }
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
     */
    private static final String[][] DESKTOP_NAMES = {
            { "libglfw.so.3", "libglfw.so" },
            { "libvulkan.so.1", "libvulkan.so" },
            { "libvulkan.so", "libvulkan.so" },
            { "libopenal.so.1", "libopenal.so" },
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

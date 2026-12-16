package com.kenshidroid.game;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.res.AssetManager;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;
import java.util.Locale;

/**
 * The stock .NET runtime for Android (CoreCLR, the android-arm64 runtime pack fetched at build time,
 * build flag dotnetEngine=true) that ClrActivity starts in its own process to run MeitouClient
 * ({@link KenshiEngine}).
 */
public final class DotnetEngine {
    private static final String TAG = "RimDroid/dotnet";
    /** Where the build put the framework assemblies inside the APK (fetchDotnetRuntime). */
    static final String ASSETS = "dotnet/framework";

    private DotnetEngine() {}

    /**
     * The textures go through BC -> ETC2/EAC re-encoding (libvulkan.so, "BC on GPUs without it"): on
     * GPUs without BC textures, or for a test on any phone with the file rd_no_bc in the game folder.
     * Decided by the GPU's name (Mali, Immortalis, PowerVR).
     */
    public static boolean bcConversion(GameInstance gi) {
        if (new File(gi.getGamePath(), "rd_no_bc").isFile()) return true;
        String renderer = com.kenshidroid.GpuInfo.query().renderer;
        if (renderer == null) return false;
        String r = renderer.toLowerCase(Locale.ROOT);
        return r.contains("mali") || r.contains("immortalis") || r.contains("powervr");
    }

    /** This APK carries the .NET runtime (built with dotnetEngine=true). */
    public static boolean isAvailable(Context context) {
        if (!new File(context.getApplicationInfo().nativeLibraryDir, "libcoreclr.so").isFile()) return false;
        try {
            String[] list = context.getAssets().list(ASSETS);
            return list != null && list.length > 0;
        } catch (IOException e) {
            return false;
        }
    }

    /** The runtime's libraries that must sit next to System.Private.CoreLib.dll (see {@link #coreclrPath}). */
    private static final String[] RUNTIME_LIBS = { "libcoreclr.so", "libclrjit.so" };

    /**
     * The libcoreclr.so to start. The runtime looks for System.Private.CoreLib.dll in its own folder only
     * (.NET 11; .NET 10 also found it in the trusted platform assemblies), and Android puts libraries and
     * assemblies in different folders: copies of the runtime's libraries go into the framework folder, once
     * per APK install, and the runtime is started from there. Loading a library from the app's own data
     * folder is allowed; only executing files from it is not.
     */
    public static String coreclrPath(Context context) throws IOException {
        File framework = frameworkDir(context);
        File nativeDir = new File(context.getApplicationInfo().nativeLibraryDir);
        for (String name : RUNTIME_LIBS) {
            File from = new File(nativeDir, name), to = new File(framework, name);
            if (to.isFile() && to.length() == from.length() && to.lastModified() >= from.lastModified()) continue;
            java.nio.file.Files.copy(from.toPath(), to.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            Log.i(TAG, name + " copied next to System.Private.CoreLib.dll");
        }
        return new File(framework, "libcoreclr.so").getCanonicalPath();
    }

    /** The framework assemblies, copied out of the APK once per APK install (they must be files). */
    static File frameworkDir(Context context) throws IOException {
        return extracted(context, ASSETS);
    }

    /** An assets folder, copied out of the APK into files/ under the same path once per APK install. */
    static File extracted(Context context, String assets) throws IOException {
        File dir = new File(context.getFilesDir(), assets);
        File stamp = new File(dir, ".stamp");
        long apk = apkStamp(context);
        if (stamp.isFile() && readLong(stamp) == apk && apk != 0) return dir;
        AssetManager am = context.getAssets();
        String[] names = am.list(assets);
        if (names == null) throw new IOException("no " + assets + " in this APK");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
        byte[] buf = new byte[1 << 16];
        for (String name : names) {
            try (InputStream in = am.open(assets + "/" + name);
                 OutputStream out = new FileOutputStream(new File(dir, name))) {
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
        }
        try (FileOutputStream out = new FileOutputStream(stamp)) {
            out.write(Long.toString(apk).getBytes());
        }
        Log.i(TAG, assets + ": " + names.length + " files extracted to " + dir);
        return dir;
    }

    /** Runtime properties for coreclr_initialize: MeitouClient's (KenshiEngine.propertiesFor). */
    public static List<String[]> propertiesFor(Context context, GameInstance gi) throws IOException {
        return KenshiEngine.propertiesFor(context, gi);
    }

    public static Intent launchIntent(Context context, GameInstance gi) {
        Intent i = new Intent(context, com.kenshidroid.ClrActivity.class);
        i.putExtra(com.kenshidroid.ClrActivity.EXTRA_INSTANCE, gi.getName());
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return i;
    }

    private static long apkStamp(Context context) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return info.lastUpdateTime;
        } catch (Exception e) {
            return 0;
        }
    }

    private static long readLong(File f) {
        try {
            return Long.parseLong(new String(java.nio.file.Files.readAllBytes(f.toPath())).trim());
        } catch (Exception e) {
            return -1;
        }
    }
}

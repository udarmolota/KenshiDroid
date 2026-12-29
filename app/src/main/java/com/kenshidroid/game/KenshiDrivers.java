package com.kenshidroid.game;

import android.content.Context;
import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Imported Vulkan drivers for Kenshi: Turnip builds for Adreno, PanVK for Mali, as AdrenoTools packages (a .zip with
 * meta.json and the driver .so) or a bare .so. Several can be kept side by side, to compare them with the phone's
 * own; each instance picks one (InstanceSettings.getKenshiVkDriver) or the phone's. The game opens the chosen one
 * through libvulkan.so's private loader (vulkan_private_loader.c), which falls back to the phone's driver when it
 * cannot load it. Each driver is a folder of files/vk_drivers: the .so under its own name, and name.txt.
 */
public final class KenshiDrivers {
    private KenshiDrivers() {}

    /** One imported driver. */
    public static final class Driver {
        public final String id;
        public final String name;
        public final File library;

        Driver(String id, String name, File library) {
            this.id = id;
            this.name = name;
            this.library = library;
        }
    }

    private static File root(Context context) {
        return new File(context.getFilesDir(), "vk_drivers");
    }

    /**
     * The Turnip build the app carries (assets/vk_drivers, Mesa 26.3 for Adreno 6xx and 7xx), copied to files/vk_drivers
     * before a launch (ready). The default on Adreno 7xx (defaultId): an Adreno 750 with its own August 2024 driver fails to
     * build some of MeitouClient's compute kernels, and runs with this one.
     */
    public static final String BUILTIN_ID = "builtin-turnip";
    private static final String BUILTIN_ASSET = "vk_drivers/libvulkan_freedreno.so";

    /** The built-in Turnip; its library exists only after ready(). */
    @NonNull
    public static Driver builtin(@NonNull Context context) {
        File library = new File(new File(root(context), BUILTIN_ID), "libvulkan_freedreno.so");
        return new Driver(BUILTIN_ID, context.getString(com.kenshidroid.R.string.kd_builtin), library);
    }

    /**
     * Whether the built-in Turnip does not know this Adreno: 710 to 720. On an Adreno 720 it refused the chip ("gpu_id = 6720 is
     * unsupported"). Another Turnip build may know it, so imported ones are not judged by this.
     */
    public static boolean builtinLacksAdreno() {
        int model = com.kenshidroid.GpuInfo.query().adrenoModel;
        return model >= 710 && model <= 720;
    }

    /**
     * Whether the driver is a Turnip that cannot drive this phone's GPU: any Turnip (the built-in one, or an imported one by its
     * library's or its own name) on a GPU that is not an Adreno, or the built-in one on an Adreno it does not know
     * (builtinLacksAdreno). It finds no GPU there and the game closes with "No Vulkan physical devices".
     */
    public static boolean isTurnipOnOtherGpu(@Nullable Driver driver) {
        if (driver == null) return false;
        if (BUILTIN_ID.equals(driver.id) && builtinLacksAdreno()) return true;
        String names = (driver.library.getName() + " " + driver.name).toLowerCase(java.util.Locale.ROOT);
        boolean turnip = BUILTIN_ID.equals(driver.id) || names.contains("freedreno") || names.contains("turnip");
        return turnip && com.kenshidroid.GpuInfo.query().isKnownNotAdreno();
    }

    /** The Vulkan version MeitouClient needs, 1.3, packed as Android declares it. */
    private static final int NEEDED_VULKAN = 1 << 22 | 3 << 12;

    /** The weakest Adreno 6xx that meets Kenshi's minimum: the Snapdragon 865's. */
    private static final int MIN_ADRENO_6XX = 650;

    /** Whether the phone's own driver is too old for Kenshi. False when Android does not say: the game finds out itself. */
    public static boolean systemTooOld(@NonNull Context context) {
        int version = com.kenshidroid.GpuInfo.systemVulkan(context);
        return version > 0 && version < NEEDED_VULKAN;
    }

    /**
     * The driver an instance uses until the player picks one: the built-in Turnip on Adreno 7xx (not 710 to 720), and on an Adreno 650 or newer 6xx
     * (Snapdragon 865, 870, 888) whose own driver is older than Vulkan 1.3; else the phone's ("").
     */
    @NonNull
    public static String defaultId() {
        com.kenshidroid.GpuInfo gpu = com.kenshidroid.GpuInfo.query();
        boolean strong6xx = gpu.adrenoSeries == 6 && gpu.adrenoModel >= MIN_ADRENO_6XX;
        return gpu.adrenoSeries == 7 && !builtinLacksAdreno() || strong6xx && systemTooOld(com.kenshidroid.RimDroidApplication.APP) ? BUILTIN_ID : "";
    }

    /**
     * Makes the driver's library ready to load: the built-in one is copied out of the APK when missing or when the app was
     * updated since. Runs on the caller's thread (a 15 MB copy). Imported drivers are ready as they are.
     */
    public static void ready(@NonNull Context context, @NonNull Driver driver) throws IOException {
        if (!BUILTIN_ID.equals(driver.id)) return;
        File dir = driver.library.getParentFile();
        File stamp = new File(dir, "stamp.txt");
        String want;
        try {
            want = String.valueOf(context.getPackageManager().getPackageInfo(context.getPackageName(), 0).lastUpdateTime);
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            want = "";
        }
        if (driver.library.isFile() && stamp.isFile()
                && want.equals(new String(java.nio.file.Files.readAllBytes(stamp.toPath()), StandardCharsets.UTF_8))) return;
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
        File part = new File(dir, driver.library.getName() + ".part");
        try (InputStream in = context.getAssets().open(BUILTIN_ASSET); OutputStream out = new FileOutputStream(part)) {
            byte[] buf = new byte[256 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
        if (!part.renameTo(driver.library)) throw new IOException("cannot write " + driver.library);
        try (OutputStream out = new FileOutputStream(stamp)) {
            out.write(want.getBytes(StandardCharsets.UTF_8));
        }
    }

    /** The imported drivers, oldest first (not the built-in one). */
    @NonNull
    public static List<Driver> list(@NonNull Context context) {
        List<Driver> out = new ArrayList<>();
        File[] dirs = root(context).listFiles(File::isDirectory);
        if (dirs == null) return out;
        java.util.Arrays.sort(dirs, (a, b) -> a.getName().compareTo(b.getName()));
        for (File dir : dirs) {
            if (dir.getName().equals(BUILTIN_ID)) continue;
            Driver d = read(dir);
            if (d != null) out.add(d);
        }
        return out;
    }

    /** The driver with this id, or null when it is gone (removed, or never imported). */
    @Nullable
    public static Driver find(@NonNull Context context, @Nullable String id) {
        if (id == null || id.isEmpty() || id.contains("/") || id.contains("..")) return null;
        if (id.equals(BUILTIN_ID)) return builtin(context);
        return read(new File(root(context), id));
    }

    @Nullable
    private static Driver read(File dir) {
        File[] libs = dir.listFiles((d, n) -> n.endsWith(".so"));
        if (libs == null || libs.length == 0) return null;
        String name = dir.getName();
        File nameFile = new File(dir, "name.txt");
        if (nameFile.isFile()) {
            try {
                name = new String(java.nio.file.Files.readAllBytes(nameFile.toPath()), StandardCharsets.UTF_8).trim();
            } catch (IOException ignored) { }
        }
        return new Driver(dir.getName(), name, libs[0]);
    }

    public static boolean remove(@NonNull Context context, @NonNull Driver driver) {
        File dir = new File(root(context), driver.id);
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) //noinspection ResultOfMethodCallIgnored
            f.delete();
        return dir.delete();
    }

    /**
     * Imports a driver: an AdrenoTools .zip (meta.json names the library and the driver) or a bare .so. Runs on the
     * caller's thread. Returns the new driver; throws when the file holds no driver library.
     */
    @NonNull
    public static Driver importFrom(@NonNull Context context, @NonNull Uri uri, @Nullable String displayName)
            throws IOException {
        String libraryName = null, metaName = null;
        byte[] chosen = null, first = null;
        String firstName = null;
        boolean zip = displayName != null && displayName.toLowerCase(java.util.Locale.ROOT).endsWith(".zip");
        try (InputStream raw = context.getContentResolver().openInputStream(uri)) {
            if (raw == null) throw new IOException("cannot open the file");
            InputStream in = new BufferedInputStream(raw);
            if (!zip) {
                first = readAll(in);
                firstName = displayName != null && displayName.endsWith(".so") ? displayName : "vulkan_driver.so";
            } else {
                java.util.Map<String, byte[]> libs = new java.util.LinkedHashMap<>();
                try (ZipInputStream zis = new ZipInputStream(in)) {
                    ZipEntry e;
                    while ((e = zis.getNextEntry()) != null) {
                        if (e.isDirectory()) continue;
                        String base = e.getName().substring(e.getName().lastIndexOf('/') + 1);
                        if (base.equalsIgnoreCase("meta.json")) {
                            try {
                                JSONObject meta = new JSONObject(new String(readAll(zis), StandardCharsets.UTF_8));
                                libraryName = meta.optString("libraryName", null);
                                metaName = meta.optString("name", null);
                            } catch (org.json.JSONException ignored) { }
                        } else if (base.endsWith(".so")) {
                            libs.put(base, readAll(zis));
                        }
                    }
                }
                if (libraryName != null) chosen = libs.get(libraryName);
                if (!libs.isEmpty()) {
                    firstName = libs.keySet().iterator().next();
                    first = libs.get(firstName);
                }
            }
        }
        if (chosen == null) {
            chosen = first;
            libraryName = firstName;
        }
        if (chosen == null || chosen.length < 4 || chosen[0] != 0x7f || chosen[1] != 'E' || chosen[2] != 'L')
            throw new IOException("no Vulkan driver library (.so) in this file");

        String id = String.valueOf(System.currentTimeMillis());
        File dir = new File(root(context), id);
        if (!dir.mkdirs()) throw new IOException("cannot create " + dir);
        String name = metaName != null && !metaName.isEmpty() ? metaName
                : displayName != null ? displayName.replaceAll("\\.(zip|so)$", "") : libraryName;
        try (OutputStream out = new FileOutputStream(new File(dir, libraryName))) {
            out.write(chosen);
        }
        try (OutputStream out = new FileOutputStream(new File(dir, "name.txt"))) {
            out.write(name.getBytes(StandardCharsets.UTF_8));
        }
        return new Driver(id, name, new File(dir, libraryName));
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return out.toByteArray();
    }
}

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

    /** The imported drivers, oldest first. */
    @NonNull
    public static List<Driver> list(@NonNull Context context) {
        List<Driver> out = new ArrayList<>();
        File[] dirs = root(context).listFiles(File::isDirectory);
        if (dirs == null) return out;
        java.util.Arrays.sort(dirs, (a, b) -> a.getName().compareTo(b.getName()));
        for (File dir : dirs) {
            Driver d = read(dir);
            if (d != null) out.add(d);
        }
        return out;
    }

    /** The driver with this id, or null when it is gone (removed, or never imported). */
    @Nullable
    public static Driver find(@NonNull Context context, @Nullable String id) {
        if (id == null || id.isEmpty() || id.contains("/") || id.contains("..")) return null;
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

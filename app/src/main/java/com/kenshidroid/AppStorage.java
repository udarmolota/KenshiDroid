package com.kenshidroid;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;

public class AppStorage {
    private final String HOME_DIR_PATH;
    private final String CACHE_DIR_PATH;
    private final String LIBRARY_DIR_PATH;
    private static AppStorage singleton;

    private AppStorage(Context applicationContext) {
        HOME_DIR_PATH    = applicationContext.getFilesDir().getAbsolutePath();
        CACHE_DIR_PATH   = applicationContext.getCacheDir().getAbsolutePath();
        LIBRARY_DIR_PATH = applicationContext.getApplicationInfo().nativeLibraryDir;
    }

    public static void init(Context applicationContext) {
        singleton = new AppStorage(applicationContext);
    }

    @Nullable
    public static AppStorage getSingleton() {
        return singleton;
    }

    @NonNull
    public static AppStorage requireSingleton() {
        if (singleton == null) throw new RuntimeException("AppStorage is not initialized");
        return singleton;
    }

    /** /data/data/com.kenshidroid/files */
    public String getHomePath() { return HOME_DIR_PATH; }

    /** /data/data/com.kenshidroid/cache */
    public String getCachePath() { return CACHE_DIR_PATH; }

    /** Native .so libs dir (ARM64, installed by APK) */
    public String getLibraryPath() { return LIBRARY_DIR_PATH; }

    public File getInstancesDir() {
        return new File(HOME_DIR_PATH, "instances");
    }

    public File getInstanceDir(String name) {
        return new File(getInstancesDir(), name);
    }

    /** Short, always-fits default instance name (stays well under the sun_path byte budget). */
    public static final String DEFAULT_INSTANCE_NAME = "Kenshi";

    /** "Kenshi", or "Kenshi2"/"Kenshi3"/... — the first name with no existing instance
     *  directory. Short on purpose: the name is part of every game path (see NewInstanceFragment). */
    public static String freeDefaultInstanceName() {
        AppStorage st = requireSingleton();
        if (!st.getInstanceDir(DEFAULT_INSTANCE_NAME).exists()) return DEFAULT_INSTANCE_NAME;
        for (int i = 2; i < 1000; i++) {
            String n = DEFAULT_INSTANCE_NAME + i;
            if (!st.getInstanceDir(n).exists()) return n;
        }
        return DEFAULT_INSTANCE_NAME;   // 1000 instances named Kenshi* — practically unreachable
    }

    /**
     * Shared folder for downloaded Workshop mods and instance zips, in the PUBLIC Android "Download"
     * folder (/storage/emulated/0/Download/KenshiDroid) so the user can see/move/share/delete them with
     * any file manager — portable content, NOT tied to a single instance.
     *
     * NOTE: writing here on Android 11+ requires All-files access (MANAGE_EXTERNAL_STORAGE), granted
     * once by the user in system settings. KenshiDroid is sideloaded (no Play Store review), so this is
     * acceptable.
     */
    public File getDownloadsDir() {
        return new File(android.os.Environment.getExternalStoragePublicDirectory(
                android.os.Environment.DIRECTORY_DOWNLOADS), "KenshiDroid");
    }
}

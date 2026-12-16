package com.kenshidroid;

public class C {

    public static final String STORAGE_PROVIDER_AUTHORITY = "com.kenshidroid.STORAGE_PROVIDER_AUTHORITY";

    public static class deps {
        public static final String ROOT = "dependencies";
        // Android ARM64 renderer libs — all in one flat directory
        public static final String LIBS_ANDROID_ARM64 = ROOT + "/android-arm64-v8a";
        // Custom Vulkan driver (user-supplied)
        public static final String CUSTOM_DRIVER_FILENAME = "custom_driver.so";
        public static final String CUSTOM_DRIVER = LIBS_ANDROID_ARM64 + "/" + CUSTOM_DRIVER_FILENAME;
    }

    public static class mime {
        /** SAF filter for installing a game or a mod: ZIP only. octet-stream is included because some
         *  providers report zips as that. */
        public static final String[] GAME_ARCHIVE = {
            "application/zip", "application/x-zip-compressed", "application/octet-stream",
        };
    }

    public static class shprefs {
        public static final String NAME = "com.kenshidroid.PREFS";

        public static class keys {
            public static final String LAUNCHER_VERSION          = "launcherVersion";
            public static final String GAME_INSTANCES            = "gameInstances";
            public static final String LAUNCHER_PREFS            = "launcherPrefs";
            public static final String IS_LEGAL_NOTICE_ACCEPTED  = "isLegalNoticeAccepted";
        }
    }
}

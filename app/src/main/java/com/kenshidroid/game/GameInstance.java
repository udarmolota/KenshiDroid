package com.kenshidroid.game;

import com.kenshidroid.AppStorage;

import java.io.File;
import java.util.ArrayList;

public class GameInstance {

    private final String name;

    public GameInstance(String name) {
        this.name = name;
    }

    public String getName() { return name; }

    /** Per-instance launch settings (graphics preset, 3D scale, Vulkan driver...). */
    public com.kenshidroid.InstanceSettings settings() {
        return new com.kenshidroid.InstanceSettings(name);
    }

    public String getGamePath() {
        return AppStorage.requireSingleton().getInstanceDir(name).getAbsolutePath();
    }

    /** The folder holds Kenshi's files (KenshiEngine.isKenshi): only those are instances. */
    public boolean isInstalled() {
        return KenshiEngine.isKenshi(this);
    }

    /**
     * Completeness check, separate from {@link #isInstalled()}: the files MeitouClient reads from the
     * install's root besides data/ — the resource list and the executable (the Wwise codebooks for sound
     * are read out of it). Returns the missing ones (empty = complete). Used to warn at install and block
     * launch, not to hide the instance.
     */
    public java.util.List<String> missingCoreFiles() {
        File root = new File(getGamePath());
        java.util.List<String> missing = new ArrayList<>();
        for (String rel : new String[] { "data/gamedata.base", "resources.cfg" })
            if (!new File(root, rel).isFile()) missing.add(rel);
        if (KenshiEngine.executable(root) == null) missing.add("kenshi_x64.exe (Steam) or kenshi_GOG_x64.exe (GOG)");
        return missing;
    }

    /** True if the game files are complete enough to launch (see {@link #missingCoreFiles}). */
    public boolean isComplete() { return missingCoreFiles().isEmpty(); }
}

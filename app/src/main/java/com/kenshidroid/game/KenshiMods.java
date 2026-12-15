package com.kenshidroid.game;

import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Kenshi's mods in an instance, as MeitouClient reads them (its src/Meitou.Core/Content/ModList.cs and
 * docs/formats/overview.md):
 * <ul>
 *   <li>a mod is a folder {@code mods/<Name>/} holding {@code <Name>.mod} (the folder name is the file's stem), or a
 *       Steam Workshop item {@code steamapps/workshop/content/233860/<id>/} with a .mod file (the first in name order);
 *       a local mod wins over a Workshop one of the same name;</li>
 *   <li>{@code data/mods.cfg} lists the ENABLED mods, one {@code <Name>.mod} per line, in load order (later ones
 *       override earlier ones record by record); a disabled mod is simply not listed. Lines starting with #, / or ;
 *       are comments; the game writes CRLF;</li>
 *   <li>{@code data/__mods.list} holds every name the launcher has seen; a mod not in it is new and starts enabled.</li>
 * </ul>
 * This class keeps to that, so the game and MeitouClient's desktop launcher read the same lists.
 */
public final class KenshiMods {
    private static final String TAG = "KenshiDroid/mods";
    /** Steam's app id of Kenshi: the Workshop folder's name. */
    public static final String WORKSHOP_APP = "233860";
    /** The game's own data files, never listed as mods. */
    private static final Set<String> CORE = new LinkedHashSet<>(Arrays.asList("Newwworld", "Dialogue", "rebirth"));

    private KenshiMods() {}

    /** One installed mod. */
    public static final class Mod {
        /** The .mod file's stem: the name mods.cfg uses. */
        public final String name;
        /** The folder holding it. */
        public final File folder;
        /** A Steam Workshop item (deleted there, it may come back with the next Workshop download). */
        public final boolean workshop;

        Mod(String name, File folder, boolean workshop) {
            this.name = name;
            this.folder = folder;
            this.workshop = workshop;
        }
    }

    public static File modsDir(File game) {
        return new File(game, "mods");
    }

    /** Where Workshop items go: next to the install, as Steam keeps them (MeitouClient looks there). */
    public static File workshopDir(File game) {
        return new File(game, "steamapps/workshop/content/" + WORKSHOP_APP);
    }

    private static File cfg(File game) {
        return new File(game, "data/mods.cfg");
    }

    private static File seen(File game) {
        return new File(game, "data/__mods.list");
    }

    /** Every installed mod by name: Workshop items first, then local mods, a local one replacing a Workshop one. */
    public static Map<String, Mod> installed(File game) {
        Map<String, Mod> mods = new LinkedHashMap<>();
        File[] items = workshopDir(game).listFiles(File::isDirectory);
        if (items != null) {
            Arrays.sort(items);
            for (File item : items) {
                String[] files = item.list((d, n) -> n.endsWith(".mod"));
                if (files == null || files.length == 0) continue;
                Arrays.sort(files);
                String name = files[0].substring(0, files[0].length() - 4);
                mods.put(name, new Mod(name, item, true));
            }
        }
        File[] local = modsDir(game).listFiles(File::isDirectory);
        if (local != null) {
            Arrays.sort(local);
            for (File folder : local) {
                if (new File(folder, folder.getName() + ".mod").isFile())
                    mods.put(folder.getName(), new Mod(folder.getName(), folder, false));
            }
        }
        return mods;
    }

    /** The enabled mods' names in load order (mods.cfg, without the .mod suffix). */
    public static List<String> enabled(File game) {
        List<String> names = new ArrayList<>();
        for (String line : lines(cfg(game))) {
            if (line.isEmpty() || "#/;".indexOf(line.charAt(0)) >= 0 || !line.endsWith(".mod")) continue;
            String name = line.substring(0, line.length() - 4);
            if (!CORE.contains(name) && !names.contains(name)) names.add(name);
        }
        return names;
    }

    /**
     * mods.cfg as the game expects it, a new mod (one not in __mods.list) enabled at the end, as MeitouClient's
     * launcher does. Returns the enabled names in order.
     */
    public static List<String> reconcile(File game) {
        List<String> order = enabled(game);
        Set<String> known = new LinkedHashSet<>(lines(seen(game)));
        boolean changed = false;
        for (String name : installed(game).keySet()) {
            if (known.contains(name)) continue;
            if (!order.contains(name)) order.add(name);
            changed = true;
        }
        if (changed || !cfg(game).isFile()) write(game, order);
        return order;
    }

    /** Writes the enabled mods in this order, and every installed or listed name to __mods.list. */
    public static void write(File game, List<String> enabledOrder) {
        StringBuilder text = new StringBuilder();
        for (String name : enabledOrder) text.append(name).append(".mod\r\n");
        Set<String> all = new LinkedHashSet<>(lines(seen(game)));
        all.addAll(installed(game).keySet());
        all.addAll(enabledOrder);
        StringBuilder seenText = new StringBuilder();
        for (String name : all) seenText.append(name).append("\r\n");
        try {
            cfg(game).getParentFile().mkdirs();
            writeText(cfg(game), text.toString());
            writeText(seen(game), seenText.toString());
        } catch (IOException e) {
            Log.w(TAG, "cannot write " + cfg(game), e);
        }
    }

    /** Deletes a mod's folder and takes it off the enabled list. */
    public static void delete(File game, Mod mod) {
        List<String> order = enabled(game);
        if (order.remove(mod.name)) write(game, order);
        deleteTree(mod.folder);
    }

    // The game reads its lists in the Windows ANSI code page (MeitouClient's GameNameEncoding): Latin-1 holds every
    // name that page can, and ASCII names, nearly all of them, are the same in both.
    private static final Charset LIST_CHARSET = StandardCharsets.ISO_8859_1;

    private static List<String> lines(File f) {
        if (!f.isFile()) return new ArrayList<>();
        try {
            List<String> out = new ArrayList<>();
            for (String line : Files.readAllLines(f.toPath(), LIST_CHARSET)) {
                if (line.endsWith("\r")) line = line.substring(0, line.length() - 1);
                out.add(line);
            }
            return out;
        } catch (IOException e) {
            Log.w(TAG, "cannot read " + f, e);
            return Collections.emptyList();
        }
    }

    private static void writeText(File f, String text) throws IOException {
        try (OutputStream out = Files.newOutputStream(f.toPath())) {
            out.write(text.getBytes(LIST_CHARSET));
        }
    }

    private static void deleteTree(File f) {
        File[] children = f.listFiles();
        if (children != null) for (File c : children) deleteTree(c);
        if (!f.delete() && f.exists()) Log.w(TAG, "cannot delete " + f);
    }
}

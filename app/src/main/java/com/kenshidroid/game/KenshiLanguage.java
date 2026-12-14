package com.kenshidroid.game;

import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * The game language of a Kenshi instance. Kenshi and MeitouClient take it from the {@code language} line of the
 * install's settings.cfg (a code such as ru_RU; MeitouClient's docs/formats/localisation.md, "Language selection"):
 * there is no choice inside the game, the original's launcher and MeitouClient's desktop launcher write that line.
 * The same here: the languages are the install's own locale folders, plus English, which needs none. Only the
 * language line is written; the rest of the file is the game's.
 */
public final class KenshiLanguage {
    private static final String TAG = "KenshiDroid/language";
    public static final String ENGLISH = "en_GB";
    private static final String KEY = "language=";

    private KenshiLanguage() {}

    /** The codes the install offers: English first, then each locale/ folder (not "_"-prefixed) in name order. */
    public static List<String> available(File game) {
        List<String> codes = new ArrayList<>();
        File[] dirs = new File(game, "locale").listFiles(File::isDirectory);
        if (dirs != null) {
            for (File d : dirs) {
                String n = d.getName();
                if (!n.startsWith("_") && !n.equalsIgnoreCase(ENGLISH)) codes.add(n);
            }
        }
        Collections.sort(codes);
        codes.add(0, ENGLISH);
        return codes;
    }

    /** The language in settings.cfg, or English when the file or the line is missing. */
    public static String current(File game) {
        for (String line : lines(game)) {
            if (line.startsWith(KEY)) {
                String code = line.substring(KEY.length()).trim();
                return code.isEmpty() ? ENGLISH : code;
            }
        }
        return ENGLISH;
    }

    /** Writes the language line, replacing the old one or adding it; takes effect on the next start of the game. */
    public static void set(File game, String code) {
        List<String> out = new ArrayList<>();
        boolean replaced = false;
        for (String line : lines(game)) {
            if (!line.startsWith(KEY)) {
                out.add(line);
                continue;
            }
            if (!replaced) out.add(KEY + code);
            replaced = true;
        }
        if (!replaced) out.add(KEY + code);

        try {
            Files.write(settings(game).toPath(), (String.join("\n", out) + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.w(TAG, "cannot write " + settings(game), e);
        }
    }

    /** "Русский (ru_RU)": the language's name in itself, and the code. */
    public static String label(String code) {
        Locale locale = Locale.forLanguageTag(code.replace('_', '-'));
        String name = locale.getDisplayName(locale);
        if (name.isEmpty()) return code;
        return Character.toUpperCase(name.charAt(0)) + name.substring(1) + " (" + code + ")";
    }

    private static File settings(File game) {
        return new File(game, "settings.cfg");
    }

    private static List<String> lines(File game) {
        File f = settings(game);
        if (!f.isFile()) return new ArrayList<>();
        try {
            return new ArrayList<>(Files.readAllLines(f.toPath(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.w(TAG, "cannot read " + f, e);
            return new ArrayList<>();
        }
    }
}

package com.kenshidroid;

import android.app.Activity;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.widget.Toast;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.kenshidroid.game.GameInstance;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Installs picked mod zips into an instance's mods folder (KenshiEngine.modsFolder). The user picks
 * one or multiple files from anywhere on the phone (SAF — no storage permission needed, works for the
 * /Download/KenshiDroid zips too); {@link ModImporter} finds each mod's root and strips wrapper folders.
 * (We only accept zips — see {@link C.mime#GAME_ARCHIVE}.)
 */
public final class ContentInstaller {

    private ContentInstaller() {}

    /** Copy the picked zip file(s) to cache, then import them into the instance's mods folder. */
    public static void install(Activity act, List<Uri> zipUris, GameInstance instance) {
        if (zipUris == null || zipUris.isEmpty()) return;
        final Handler main = new Handler(Looper.getMainLooper());
        final File destDir = com.kenshidroid.game.KenshiEngine.modsFolder(instance);
        final int totalFiles = zipUris.size();
        Toast.makeText(act, totalFiles > 1 ? "Installing " + totalFiles + " files…" : "Installing…", Toast.LENGTH_SHORT).show();

        new Thread(() -> {
            final List<String> allImported = new ArrayList<>();
            final List<String> allErrors = new ArrayList<>();

            int index = 0;
            for (Uri zipUri : zipUris) {
                String fileName = displayName(act, zipUri);
                String fallback = stripExt(fileName);
                File cache = new File(act.getCacheDir(), "import_content_" + (index++) + ".zip");
                try (InputStream in = act.getContentResolver().openInputStream(zipUri);
                     FileOutputStream out = new FileOutputStream(cache)) {
                    if (in == null) throw new java.io.IOException("Unable to open input stream");
                    byte[] b = new byte[65536];
                    int n;
                    // Stop only on EOF (-1) — read() may return 0 without EOF, and ">0" would truncate
                    // the cached copy of a large pack (caused a patch file to land as 0 bytes).
                    while ((n = in.read(b)) != -1) out.write(b, 0, n);
                } catch (Exception e) {
                    allErrors.add(fileName + ": Read failed - " + e.getMessage());
                    //noinspection ResultOfMethodCallIgnored
                    cache.delete();
                    continue;
                }

                ModImporter.Result r = ModImporter.importZip(cache, destDir, fallback);
                //noinspection ResultOfMethodCallIgnored
                cache.delete();

                if (r.ok()) {
                    allImported.addAll(r.imported);
                } else {
                    if (!r.imported.isEmpty()) {
                        allImported.addAll(r.imported);
                    }
                    for (String err : r.errors) {
                        allErrors.add(totalFiles > 1 ? fileName + ": " + err : err);
                    }
                }
            }

            main.post(() -> {
                String msg;
                if (allErrors.isEmpty() && !allImported.isEmpty()) {
                    msg = "Installed into Mods of " + instance.getName()
                            + ":" + bullets(allImported);
                } else if (!allImported.isEmpty()) {
                    msg = "Installed:" + bullets(allImported)
                            + "\n\nErrors:\n" + String.join("\n", allErrors);
                } else {
                    msg = "Install failed:\n" + String.join("\n", allErrors.isEmpty() ? Collections.singletonList("Unknown error") : allErrors);
                }
                MaterialAlertDialogBuilder report = new MaterialAlertDialogBuilder(act, R.style.ThemeOverlay_RimDroid_ButtonDialog)
                        .setTitle(totalFiles > 1 ? "Installation Complete" : "Install mod")
                        .setMessage(msg)
                        .setPositiveButton("OK", null);
                // Something went in: "Mods" opens this instance's mod list, unless it is already open.
                androidx.navigation.NavController nav = launcherNav(act);
                if (!allImported.isEmpty() && nav != null && nav.getCurrentDestination() != null
                        && nav.getCurrentDestination().getId() != R.id.mods_fragment) {
                    String name = instance.getName();
                    report.setNeutralButton(R.string.nav_mods, (d, w) -> {
                        android.os.Bundle args = new android.os.Bundle();
                        args.putString(com.kenshidroid.fragments.KenshiModsFragment.ARG_INSTANCE, name);
                        try { nav.navigate(R.id.mods_fragment, args); }
                        catch (RuntimeException ignored) { /* the launcher went away meanwhile */ }
                    });
                }
                report.show();
            });
        }, "rd-content-install").start();
    }

    /** The launcher's navigation, or null outside it (the report then has only OK). */
    private static androidx.navigation.NavController launcherNav(Activity act) {
        if (!(act instanceof LauncherActivity) || act.isFinishing()) return null;
        try { return androidx.navigation.Navigation.findNavController(act, R.id.nav_host_fragment); }
        catch (RuntimeException e) { return null; }
    }

    /** One "\n• item" line per item. */
    private static String bullets(List<String> items) {
        StringBuilder sb = new StringBuilder();
        for (String s : items) sb.append("\n• ").append(s);
        return sb.toString();
    }

    private static String displayName(Context context, Uri uri) {
        try (Cursor c = context.getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String n = c.getString(0);
                if (n != null && !n.isEmpty()) return n;
            }
        } catch (Exception ignored) {}
        String seg = uri.getLastPathSegment();
        return seg != null ? seg : "mod.zip";
    }

    private static String stripExt(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }
}

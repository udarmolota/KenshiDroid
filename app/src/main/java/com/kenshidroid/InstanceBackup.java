package com.kenshidroid;

import android.content.Context;
import android.util.Log;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * A Kenshi instance packed into a zip in /Download/KenshiDroid: the player's own copy of the game, kept outside the
 * app, so a deleted instance (or the app uninstalled) can be created again from it with "+" without downloading
 * 12 GB again. The instance itself lives in the app's internal storage (data pushed to the app's external folder is
 * unreadable on Android 17), which an uninstall wipes.
 *
 * <p>Written as .part and renamed once complete, so a half-written archive never passes for a backup. Deflate at
 * the fastest level: most of Kenshi's bytes barely shrink, and the zip's time is mostly the phone's disk.
 */
public final class InstanceBackup {
    private static final String TAG = "KenshiDroid/Backup";
    /** Room kept free beyond the zip itself, so the phone is never filled to the last byte. */
    private static final long SPARE = 512L << 20;

    public interface Progress {
        void message(String m);

        void percent(int pct);

        boolean cancelled();
    }

    public static final class CancelledException extends IOException {
        CancelledException() {
            super("Packing cancelled.");
        }
    }

    private InstanceBackup() {
    }

    /** The archive's file for an instance: Kenshi_<source>_<date>.zip ("source": steam, gog or the instance name). */
    public static File target(String source) {
        String date = new java.text.SimpleDateFormat("ddMMyyyy_HHmm", java.util.Locale.US).format(new java.util.Date());
        String safe = source.replaceAll("[^A-Za-z0-9._-]", "_");
        return new File(AppStorage.requireSingleton().getDownloadsDir(), "Kenshi_" + safe + "_" + date + ".zip");
    }

    /** The bytes the archive needs: the instance's files (the zip of them is hardly smaller). */
    public static long sizeOf(File dir) {
        File[] kids = dir.listFiles();
        if (kids == null) return dir.isFile() ? dir.length() : 0;
        long n = 0;
        for (File f : kids) n += f.isDirectory() ? sizeOf(f) : f.length();
        return n;
    }

    /** Free bytes where the archive goes, or -1 when unknown. */
    public static long freeSpace() {
        File d = AppStorage.requireSingleton().getDownloadsDir();
        File probe = d;
        while (probe != null && !probe.exists()) probe = probe.getParentFile();
        return probe == null ? -1 : probe.getUsableSpace();
    }

    /** Whether the archive of {@code bytes} fits, with room to spare. */
    public static boolean fits(long bytes) {
        long free = freeSpace();
        return free < 0 || free >= bytes + SPARE;
    }

    /**
     * Packs {@code dir} into {@code zip}. Throws CancelledException when cancelled, IOException on failure; either way
     * no partial archive is left. The instance is only read.
     */
    public static void pack(Context ctx, File dir, File zip, Progress progress) throws IOException {
        long total = sizeOf(dir);
        if (!fits(total))
            throw new IOException("Not enough free space: the zip needs about " + (total >> 20) + " MB, "
                    + (freeSpace() >> 20) + " MB free.");
        File parent = zip.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs())
            throw new IOException("Cannot create " + parent + " (allow All files access to KenshiDroid?)");
        File part = new File(zip.getPath() + ".part");
        long[] done = {0};
        int[] lastPct = {-1};
        try (ZipOutputStream out = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(part), 1 << 20))) {
            out.setLevel(Deflater.BEST_SPEED);
            out.setComment("KenshiDroid instance backup: create an instance from this zip with + in KenshiDroid.");
            add(dir, dir, out, progress, total, done, lastPct);
        } catch (IOException | RuntimeException e) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw e;
        }
        if (zip.exists() && !zip.delete()) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw new IOException("Cannot replace " + zip.getName());
        }
        if (!part.renameTo(zip)) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw new IOException("Cannot rename " + part.getName());
        }
        try {
            android.media.MediaScannerConnection.scanFile(ctx, new String[] { zip.getAbsolutePath() },
                    new String[] { "application/zip" }, null);
        } catch (Throwable t) {
            Log.w(TAG, "media scan failed", t);
        }
        Log.i(TAG, "packed " + dir + " into " + zip + " (" + (zip.length() >> 20) + " MB)");
    }

    private static void add(File root, File current, ZipOutputStream out, Progress progress, long total,
                            long[] done, int[] lastPct) throws IOException {
        File[] kids = current.listFiles();
        if (kids == null) return;
        byte[] buf = new byte[256 * 1024];
        for (File f : kids) {
            if (progress.cancelled()) throw new CancelledException();
            String name = f.getName();
            // Download bookkeeping, not part of the game.
            if (name.startsWith(".kenshidroid_complete_") || name.equals(".DepotDownloader")) continue;
            String rel = root.toURI().relativize(f.toURI()).getPath();
            if (f.isDirectory()) {
                out.putNextEntry(new ZipEntry(rel.endsWith("/") ? rel : rel + "/"));
                out.closeEntry();
                add(root, f, out, progress, total, done, lastPct);
                continue;
            }
            ZipEntry e = new ZipEntry(rel);
            e.setTime(f.lastModified());
            out.putNextEntry(e);
            try (InputStream in = new FileInputStream(f)) {
                for (int n; (n = in.read(buf)) > 0; ) {
                    if (progress.cancelled()) throw new CancelledException();
                    out.write(buf, 0, n);
                    done[0] += n;
                    int pct = total > 0 ? (int) (done[0] * 100 / total) : 0;
                    if (pct != lastPct[0]) {
                        lastPct[0] = pct;
                        progress.percent(pct);
                        progress.message("Packing the zip: " + pct + "%  (" + (done[0] >> 20) + " / " + (total >> 20) + " MB)");
                    }
                }
            }
            out.closeEntry();
        }
    }
}

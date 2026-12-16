package com.kenshidroid;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import androidx.core.app.NotificationCompat;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class InstallerService extends Service {

    private static final String TAG      = "RimDroid/Installer";
    private static final int    NOTIF_ID = 1;
    private static final String CHANNEL  = "rimdroid_install";

    // Task identifiers
    public static final String TASK_INSTALL_INSTANCE = "INSTALL_INSTANCE";

    // Intent extras
    public static final String EXTRA_TASK          = "task";
    public static final String EXTRA_ZIP_PATH      = "zip_path";
    public static final String EXTRA_INSTANCE_NAME = "instance_name";

    // Broadcasts
    public static final String BROADCAST_PROGRESS = "com.kenshidroid.INSTALL_PROGRESS";
    public static final String BROADCAST_DONE     = "com.kenshidroid.INSTALL_DONE";
    public static final String BROADCAST_ERROR    = "com.kenshidroid.INSTALL_ERROR";
    public static final String EXTRA_MESSAGE      = "message";
    public static final String EXTRA_SUCCESS      = "success";

    // ---- progress for the launcher's main screen (2026-12-01, as Zomdroid shows it) ----

    /** What the installer is doing: the launcher's progress card observes STATE. */
    public static final class TaskState {
        public static final TaskState IDLE = new TaskState(false, null, null, -1);
        public final boolean running;
        public final String title, message;
        /** 0..100, or -1 when unknown (an indeterminate bar). */
        public final int percent;
        TaskState(boolean running, String title, String message, int percent) {
            this.running = running; this.title = title; this.message = message; this.percent = percent;
        }
    }

    public static final androidx.lifecycle.MutableLiveData<TaskState> STATE =
            new androidx.lifecycle.MutableLiveData<>(TaskState.IDLE);

    /** Any thread. A null title/message keeps the current one. */
    public static void postState(String title, String message, int percent) {
        TaskState cur = STATE.getValue();
        STATE.postValue(new TaskState(true,
                title != null ? title : cur != null ? cur.title : null,
                message != null ? message : cur != null ? cur.message : null, percent));
    }

    public static void postIdle() { STATE.postValue(TaskState.IDLE); }

    private AppStorage storage;
    private final Handler ui = new Handler(Looper.getMainLooper());

    /** Screen-independent completion feedback (works regardless of which screen is open). */
    private void toast(String msg) {
        ui.post(() -> Toast.makeText(getApplicationContext(), msg, Toast.LENGTH_LONG).show());
    }

    @Override
    public void onCreate() {
        super.onCreate();
        storage = AppStorage.requireSingleton();
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) return START_NOT_STICKY;
        String task = intent.getStringExtra(EXTRA_TASK);
        if (task == null) return START_NOT_STICKY;

        startForeground(NOTIF_ID, buildNotification("Installing..."));
        String taskName = intent.getStringExtra(EXTRA_INSTANCE_NAME);
        postState(getString(R.string.install_progress_installing, taskName), null, -1);

        new Thread(() -> {
            try {
                switch (task) {
                    case TASK_INSTALL_INSTANCE: {
                        String zipPath      = intent.getStringExtra(EXTRA_ZIP_PATH);
                        String instanceName = intent.getStringExtra(EXTRA_INSTANCE_NAME);
                        busy = true;
                        try {
                            installInstance(zipPath, instanceName);
                        } finally {
                            deleteCachedCopy(zipPath);
                            busy = false;
                        }
                        break;
                    }
                }
            } catch (Exception e) {
                Log.e(TAG, "Install failed", e);
                broadcastError(e.getMessage());
            } finally {
                postIdle();
                stopForeground(true);
                stopSelf(startId);
            }
        }).start();

        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    /** An instance install is running (its copy of the game zip in the cache is in use). */
    public static volatile boolean busy;

    /**
     * The install screen copies the picked game zip to cache/instance.zip (Android hands out a
     * content link, the extractor needs a file); nothing removed it, so every install left a copy of
     * the whole game behind, 400 MB and more (2026-10-26). Removed once the install ends, either way;
     * a zip anywhere else is the player's and stays.
     */
    private void deleteCachedCopy(String zipPath) {
        if (zipPath == null) return;
        try {
            File zip = new File(zipPath).getCanonicalFile();
            File cache = getCacheDir().getCanonicalFile();
            if (zip.getPath().startsWith(cache.getPath() + File.separator) && zip.delete())
                Log.i(TAG, "removed the cached copy " + zip.getName());
        } catch (IOException e) {
            Log.w(TAG, "cannot remove the cached zip: " + e);
        }
    }

    /** At launcher start: a copy left by an install of an older version (or a killed one). */
    public static void deleteStaleCopy(Context ctx) {
        if (busy) return;
        File stale = new File(ctx.getCacheDir(), "instance.zip");
        if (stale.isFile() && stale.delete()) Log.i(TAG, "removed a leftover cache/instance.zip");
    }

    // =========================================================================
    // INSTALL INSTANCE FROM ZIP
    // =========================================================================

    private void installInstance(String zipPath, String instanceName) throws Exception {
        if (zipPath == null)      throw new Exception("No zip path");
        if (instanceName == null || instanceName.isEmpty()) throw new Exception("No instance name");

        File zipFile = new File(zipPath);
        if (!zipFile.exists()) throw new Exception("Zip not found: " + zipPath);
        // Settings left under this name by a deleted instance (older launchers kept some) must not
        // pass to the new one: it starts from the defaults of its own game version.
        InstanceSettings.delete(instanceName);

        File instanceDir = storage.getInstanceDir(instanceName);
        // NEVER overwrite an existing instance — that silently wiped the user's data when a new
        // instance was given a name that already existed (e.g. auto-filled from the zip filename).
        // Require a unique name; the user must delete the old instance first if they really mean to.
        File[] existing = instanceDir.exists() ? instanceDir.listFiles() : null;
        if (existing != null && existing.length > 0) {
            throw new Exception("Instance '" + instanceName + "' already exists — pick another name "
                    + "(or delete it first).");
        }

        // Validate the archive before creating any folders: it must hold Kenshi's data/gamedata.base somewhere.
        broadcastProgress("Checking archive...");
        if (!zipContainsEntry(zipFile, KENSHI_MARKER)) {
            throw new Exception("data/gamedata.base not found in the archive: this does not look like a Kenshi "
                    + "folder. Nothing was installed.");
        }
        installKenshi(zipFile, instanceDir);
        broadcastDone(true, "Instance '" + instanceName + "' installed (Kenshi)");
    }

    // =========================================================================
    // HELPERS
    // =========================================================================

    private void extractZip(File zipFile, File destDir) throws IOException {
        destDir.mkdirs();
        int total = 0, done = 0;
        try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(zipFile)) { total = zf.size(); }
        catch (IOException ignored) { }
        long lastPost = 0;
        try (ZipInputStream zis = new ZipInputStream(new FileInputStream(zipFile))) {
            ZipEntry entry;
            byte[] buf = new byte[65536];
            while ((entry = zis.getNextEntry()) != null) {
                done++;
                long now = android.os.SystemClock.uptimeMillis();
                if (total > 0 && now - lastPost >= 300) {   // the launcher's bar and the notification
                    lastPost = now;
                    int pct = Math.min(100, done * 100 / total);
                    postState(null, null, pct);
                    updateNotification(pct);
                }
                File out = new File(destDir, entry.getName());
                if (entry.isDirectory()) {
                    out.mkdirs();
                } else {
                    out.getParentFile().mkdirs();
                    try (FileOutputStream fos = new FileOutputStream(out)) {
                        int len;
                        while ((len = zis.read(buf)) != -1) fos.write(buf, 0, len);
                    }
                }
                zis.closeEntry();
            }
        }
    }

    /** Kenshi's data file every copy has, in its data/ folder (MeitouClient's own test for an install). */
    private static final String KENSHI_MARKER = "gamedata.base";

    /**
     * A zip of a Kenshi folder (the PC install, or what Steam or GOG put down): extracted, and the folder holding
     * data/gamedata.base lifted to the instance's top, whatever folders wrap it.
     */
    private void installKenshi(File zipFile, File instanceDir) throws Exception {
        instanceDir.mkdirs();
        broadcastProgress("Extracting Kenshi...");
        extractZip(zipFile, instanceDir);
        File base = new File(instanceDir, "data/" + KENSHI_MARKER);
        if (!base.isFile()) {
            File found = findFile(instanceDir, KENSHI_MARKER);
            File gameRoot = found == null || found.getParentFile() == null ? null : found.getParentFile().getParentFile();
            if (gameRoot == null) {
                deleteDir(instanceDir);
                throw new Exception("data/gamedata.base not found after extraction: nothing was installed.");
            }
            if (!gameRoot.equals(instanceDir)) {
                broadcastProgress("Flattening directory structure...");
                reRoot(gameRoot, instanceDir);
            }
        }
        com.kenshidroid.game.GameInstance gi = new com.kenshidroid.game.GameInstance(instanceDir.getName());
        java.util.List<String> missing = gi.missingCoreFiles();
        if (!missing.isEmpty()) broadcastProgress("Warning: missing " + missing + " (copy them from your PC install).");
    }

    /** True if the archive contains an entry whose file name (last path segment) equals {@code fileName}.
     *  Uses ZipFile (reads the central directory directly) so it's instant even for a big game zip. */
    private boolean zipContainsEntry(File zipFile, String fileName) throws IOException {
        try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(zipFile)) {
            java.util.Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                String n = en.nextElement().getName();
                int slash = n.lastIndexOf('/');
                String base = (slash >= 0) ? n.substring(slash + 1) : n;
                if (base.equals(fileName)) return true;
            }
        }
        return false;
    }

    /**
     * Move every child of {@code gameRoot} up to {@code instanceDir}, then remove the now-empty wrapper
     * folders between them. {@code gameRoot} must be a descendant of {@code instanceDir}. This lifts a
     * nested game ("instance/Kenshi/data/...") to the instance root so isInstalled() passes.
     */
    private void reRoot(File gameRoot, File instanceDir) throws IOException {
        // The top wrapper folder can share a name with something inside the game (a "data" wrapper
        // around a folder that has its own data/ stopped with "Name clash"). The wrapper goes out of the
        // way under a temporary name first.
        File top = gameRoot;
        while (top.getParentFile() != null && !top.getParentFile().equals(instanceDir)) top = top.getParentFile();
        if (instanceDir.equals(top.getParentFile())) {
            File moved = new File(instanceDir, ".rd_wrapper_" + System.currentTimeMillis());
            if (top.renameTo(moved)) {
                String rest = gameRoot.getPath().substring(top.getPath().length());
                gameRoot = new File(moved.getPath() + rest);
            }
        }
        File[] kids = gameRoot.listFiles();
        if (kids != null) {
            for (File k : kids) {
                File target = new File(instanceDir, k.getName());
                if (target.exists())
                    throw new IOException("Name clash while flattening: " + k.getName());
                if (!k.renameTo(target))
                    throw new IOException("Could not move " + k.getName() + " to the instance root");
            }
        }
        // Delete the wrapper chain from gameRoot up to (but not including) instanceDir.
        File p = gameRoot;
        while (p != null && !p.equals(instanceDir)) {
            File parent = p.getParentFile();
            deleteDir(p);
            p = parent;
        }
    }

    private File findFile(File dir, String name) {
        if (!dir.isDirectory()) return null;
        File[] files = dir.listFiles();
        if (files == null) return null;
        for (File f : files) {
            if (f.isFile() && f.getName().equals(name)) return f;
            if (f.isDirectory()) {
                File found = findFile(f, name);
                if (found != null) return found;
            }
        }
        return null;
    }

    private void deleteDir(File dir) {
        if (dir == null) return;
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) {
            if (f.isDirectory()) deleteDir(f);
            else f.delete();
        }
        dir.delete();
    }

    // =========================================================================
    // BROADCASTS
    // =========================================================================

    private void broadcastProgress(String msg) {
        Log.d(TAG, msg);
        postState(null, msg, -1);
        Intent i = new Intent(BROADCAST_PROGRESS);
        i.setPackage(getPackageName());   // explicit target so RECEIVER_NOT_EXPORTED receivers get it
        i.putExtra(EXTRA_MESSAGE, msg);
        sendBroadcast(i);
    }

    private void broadcastDone(boolean success, String msg) {
        Log.i(TAG, msg);
        toast("✓ " + msg);   // ✓ — always visible, even on other screens
        Intent i = new Intent(BROADCAST_DONE);
        i.setPackage(getPackageName());
        i.putExtra(EXTRA_SUCCESS, success);
        i.putExtra(EXTRA_MESSAGE, msg);
        sendBroadcast(i);
    }

    private void broadcastError(String msg) {
        Log.e(TAG, "ERROR: " + msg);
        toast("Install failed: " + (msg != null ? msg : "unknown error"));
        Intent i = new Intent(BROADCAST_ERROR);
        i.setPackage(getPackageName());
        i.putExtra(EXTRA_MESSAGE, msg);
        sendBroadcast(i);
    }

    // =========================================================================
    // NOTIFICATION
    // =========================================================================

    private void createNotificationChannel() {
        NotificationChannel ch = new NotificationChannel(
                CHANNEL, "Installation", NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(ch);
    }

    private void updateNotification(int percent) {
        Notification n = new NotificationCompat.Builder(this, CHANNEL)
                .setContentTitle("KenshiDroid")
                .setContentText("Installing... " + percent + "%")
                .setSmallIcon(android.R.drawable.ic_popup_sync)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setProgress(100, percent, false)
                .build();
        getSystemService(NotificationManager.class).notify(NOTIF_ID, n);
    }

    private Notification buildNotification(String text) {
        return new NotificationCompat.Builder(this, CHANNEL)
                .setContentTitle("KenshiDroid")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_popup_sync)
                .setOngoing(true)
                .build();
    }

    // =========================================================================
    // STATIC STARTERS
    // =========================================================================

    public static void startInstallInstance(Context ctx, String zipPath, String instanceName) {
        Intent i = new Intent(ctx, InstallerService.class);
        i.putExtra(EXTRA_TASK, TASK_INSTALL_INSTANCE);
        i.putExtra(EXTRA_ZIP_PATH, zipPath);
        i.putExtra(EXTRA_INSTANCE_NAME, instanceName);
        ctx.startForegroundService(i);
    }
}

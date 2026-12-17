package com.kenshidroid.game;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.PowerManager;
import android.util.Log;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.util.Locale;

/**
 * Kenshi: the phone's heat and memory every 30 s of the game, one "KenshiDroid/state" line in this process's logcat,
 * which NativeLog keeps in native_engine.log. A report (ReportSummary) shows them for the latest run, so a crash the
 * driver gives no reason for (a lost device) can be told from one the phone's heat or memory came to.
 */
public final class StateLog {
    public static final String TAG = "KenshiDroid/state";
    private static final long INTERVAL_MS = 30_000;

    /** Android's thermal status names (PowerManager.THERMAL_STATUS_*), 0..6. */
    private static final String[] HEAT = { "none", "light", "moderate", "severe", "critical", "emergency", "shutdown" };

    private StateLog() { }

    /** Starts the line every 30 s for the rest of the process (a daemon thread: the game's exit ends it). */
    public static void start(Context context) {
        Context app = context.getApplicationContext();
        Thread t = new Thread(() -> run(app), "kd-state");
        t.setDaemon(true);
        t.start();
    }

    private static void run(Context app) {
        PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
        ActivityManager am = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
        for (int minutes2 = 1; ; minutes2++) {
            try {
                Thread.sleep(INTERVAL_MS);
            } catch (InterruptedException e) {
                return;
            }
            try {
                Log.i(TAG, line(app, pm, am, minutes2 * 0.5));
            } catch (RuntimeException e) {
                Log.w(TAG, "state not read: " + e);
            }
        }
    }

    /** "state at 4.5 min: heat moderate (headroom 0.82), battery 41.5 C, game 4.6 GB (0.3 in swap), system free 2.1 of 10.9 GB". */
    private static String line(Context app, PowerManager pm, ActivityManager am, double minutes) {
        int status = pm.getCurrentThermalStatus();
        String heat = status >= 0 && status < HEAT.length ? HEAT[status] : String.valueOf(status);
        float headroom = pm.getThermalHeadroom(0);   // 1.0 = throttling; NaN where the phone does not say
        Intent battery = app.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int tenths = battery != null ? battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE) : Integer.MIN_VALUE;
        ActivityManager.MemoryInfo mem = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mem);
        return String.format(Locale.US, "state at %.1f min: heat %s (headroom %s), battery %s, game %.1f GB (%.1f in swap), system free %.1f of %.1f GB%s",
                minutes, heat, Float.isNaN(headroom) ? "unknown" : String.format(Locale.US, "%.2f", headroom),
                tenths == Integer.MIN_VALUE ? "unknown" : String.format(Locale.US, "%.1f C", tenths / 10.0),
                statusKb("VmRSS:") / (1024.0 * 1024.0), statusKb("VmSwap:") / (1024.0 * 1024.0),
                mem.availMem / 1073741824.0, mem.totalMem / 1073741824.0,
                mem.lowMemory ? ", low memory" : "");
    }

    /**
     * A field of this process's /proc/self/status in KB, 0 when unread: VmRSS, its memory in RAM, and VmSwap, the part
     * Android has moved to its compressed swap under memory pressure (RSS alone then falls while the game holds as much).
     */
    private static long statusKb(String field) {
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/self/status"))) {
            for (String l; (l = r.readLine()) != null; ) {
                if (l.startsWith(field)) return Long.parseLong(l.replaceAll("[^0-9]", ""));
            }
        } catch (IOException | NumberFormatException ignored) { }
        return 0;
    }
}

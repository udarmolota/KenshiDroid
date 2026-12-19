package com.kenshidroid;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

public class PerformanceReportTest {
    @Rule public TemporaryFolder files = new TemporaryFolder();
    private static final String HEADER = "==== 2026-12-18 20:00:00 meitou --low-end --log-spikes";
    private static final String SIM = "simprof   1x 18 fps, 30 ticks/s, 160 characters; ms a frame: in frame 2.30, ahead 1.00; ms a tick 2.00: phases: test";
    private static final String SPIKE = "spike    frame 120: gpu 57.1 ms (median 34.1) [pre-frame 2,3, terrain 15.0] cpu 60.1 ms (median 30.0) [ui 5.0; ui: hud 4.2] | private notes";

    @Test public void launchRespectsExplicitFlagAndPreset() throws Exception {
        File dir = files.getRoot();
        assertFalse(Arrays.asList(ClrActivity.kenshiArgs(dir, 1, 0, 67, 30, false)).contains("--log-spikes"));
        List<String> args = Arrays.asList(ClrActivity.kenshiArgs(dir, 1, 0, 67, 30, true));
        assertTrue(args.containsAll(Arrays.asList("--low-end", "--log-spikes", "--fps-limit", "--texture-quality")));
        Files.write(new File(dir, "args.txt").toPath(), Collections.singletonList("--log-spikes"));
        for (boolean enabled : new boolean[]{true, false}) {
            assertEquals(1, Collections.frequency(Arrays.asList(ClrActivity.kenshiArgs(dir, 1, 0, 67, 30, enabled)), "--log-spikes"));
        }
    }

    @Test public void onlyLatestInstanceAndRunWithoutLogcat() throws Exception {
        File root = files.getRoot();
        File log = new File(files.newFolder("dotnet", "meitou"), "log.txt");
        Files.write(log.toPath(), Arrays.asList(HEADER, SIM, SPIKE));
        PerformanceReport.begin(root, "A", true);
        assertFalse(PerformanceReport.read(root, "A").details().contains("simprof"));
        Files.write(log.toPath(), Arrays.asList(HEADER, SIM, SPIKE, "unrelated output"), StandardOpenOption.APPEND);
        assertNull(PerformanceReport.read(root, "B"));
        PerformanceReport partial = PerformanceReport.read(root, "A");
        assertTrue(partial.summary().contains("simulation windows: 1 (18 FPS), slow frames: 1"));
        assertTrue(partial.summary().contains("GPU summary unavailable"));
        assertTrue(partial.details().contains("terrain 15.0"));
        assertFalse(partial.details().contains("private notes"));
        assertFalse(partial.details().contains("unrelated"));
        Files.write(log.toPath(), Arrays.asList("gpu-run     terrain        3.50   3.00   5.00    7.00",
                "gpu-run     total         34.50  34.00  50.00   70.00"), StandardOpenOption.APPEND);
        PerformanceReport complete = PerformanceReport.read(root, "A");
        assertTrue(complete.summary().contains("34.50  34.00  50.00   70.00"));
        assertTrue(complete.details().contains("terrain        3.50"));
        PerformanceReport.begin(root, "A", false);
        assertNull(PerformanceReport.read(root, "A"));
    }
}

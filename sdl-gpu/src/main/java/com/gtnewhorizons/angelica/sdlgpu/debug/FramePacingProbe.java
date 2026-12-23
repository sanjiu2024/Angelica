package com.gtnewhorizons.angelica.sdlgpu.debug;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.Arrays;

/** Optional frame-time percentile logger for diagnosing low-frame stutter. */
public final class FramePacingProbe {
    private static final Logger LOG = LogManager.getLogger("Angelica-FramePacing");
    private static final boolean ENABLED = Boolean.getBoolean("angelica.debug.framePacing");
    private static final long WINDOW_NS = 5_000_000_000L;
    private static final int CAPACITY = 4096;

    private static final long[] samples = new long[CAPACITY];
    private static int count;
    private static long windowStart = System.nanoTime();
    private static long lastFrameNs = System.nanoTime();
    private static long maxUploadNs;
    private static long maxPresentNs;
    private static long maxEndNs;

    private FramePacingProbe() {}

    public static void onFrame(long uploadNs, long presentNs, long endNs) {
        if (!ENABLED) return;
        final long now = System.nanoTime();
        final long dt = now - lastFrameNs;
        if (uploadNs > maxUploadNs) maxUploadNs = uploadNs;
        if (presentNs > maxPresentNs) maxPresentNs = presentNs;
        if (endNs > maxEndNs) maxEndNs = endNs;
        lastFrameNs = now;
        if (dt > 0 && count < CAPACITY) samples[count++] = dt;
        if (now - windowStart < WINDOW_NS) return;
        windowStart = now;
        if (count < 2) { count = 0; return; }
        final long[] sorted = Arrays.copyOf(samples, count);
        Arrays.sort(sorted);
        final int n = sorted.length;
        final long p50 = sorted[n / 2];
        final long p95 = sorted[(int) Math.min(n - 1, Math.floor(n * 0.95))];
        final long p99 = sorted[(int) Math.min(n - 1, Math.floor(n * 0.99))];
        final long max = sorted[n - 1];
        int over16 = 0, over33 = 0, over50 = 0;
        for (int i = 0; i < n; i++) {
            final long v = sorted[i];
            if (v > 16_666_667L) over16++;
            if (v > 33_333_333L) over33++;
            if (v > 50_000_000L) over50++;
        }
        LOG.info("frames={} p50={}ms p95={}ms p99={}ms max={}ms >16.7={} >33.3={} >50={} maxUpload={}ms maxPresent={}ms maxEnd={}ms",
            n,
            String.format("%.2f", p50 / 1e6), String.format("%.2f", p95 / 1e6),
            String.format("%.2f", p99 / 1e6), String.format("%.2f", max / 1e6),
            over16, over33, over50,
            String.format("%.2f", maxUploadNs / 1e6), String.format("%.2f", maxPresentNs / 1e6), String.format("%.2f", maxEndNs / 1e6));
        count = 0; maxUploadNs = maxPresentNs = maxEndNs = 0;
    }
}

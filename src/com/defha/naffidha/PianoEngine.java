package com.defha.naffidha;

import java.util.ArrayList;
import java.util.List;

/**
 * Local piano-tiles pixel engine. Pure Java, no Android imports, host
 * JVM tested on synthetic frames.
 *
 * Why no AI model: playing tiles is a reflex task, not a thinking task.
 * A small model would add seconds of latency per decision; scanning a
 * few hundred pixels per lane at the hit line reacts within one frame.
 * Language understanding (rules / optional AI) only navigates to the
 * game; this engine plays it.
 *
 * Detection: for each lane, sample the lane centre column, find the
 * lowest contiguous tile segment (dark, or saturated blue/violet, or
 * much darker than the lane-edge background sample, so a changing
 * colourful background does not fool it). Fire once when the tile's
 * bottom edge reaches the hit line, then wait for a gap before the
 * lane can fire again (no double-tapping the same tile). A long
 * vertical extent becomes a hold whose length follows the measured
 * tile speed. Two lanes crossing in the same frame produce two events
 * in one list so the caller can dispatch one multi-stroke gesture.
 */
public final class PianoEngine {

    public static final class Config {
        public int lanes = 4;
        /** Hit line position as a fraction of screen height (0..1). */
        public float hitLineFrac = 0.82f;
        /** 0..100; higher detects lighter tiles. */
        public int sensitivity = 55;
        /** Extra delay before the tap is dispatched, milliseconds. */
        public int tapDelayMs = 0;
    }

    public static final class Event {
        public int lane;
        public float xFrac;
        public float yFrac;
        /** 0 = quick tap; >0 = hold this many milliseconds. */
        public long holdMs;
        public int delayMs;
    }

    private final Config config;
    private boolean[] fired;
    private int[] gapFrames;
    private float[] prevBottomFrac;
    private float[] speedFracPerSec;
    private long[] lastFireMs;

    private long framesAnalyzed;
    private long tapsFired;
    private final long[] frameTimes = new long[90];
    private int frameTimeCount;
    private int frameTimeIndex;

    public PianoEngine(Config config) {
        this.config = config == null ? new Config() : config;
        reset();
    }

    public Config config() { return config; }

    public void reset() {
        int lanes = Math.max(1, config.lanes);
        fired = new boolean[lanes];
        gapFrames = new int[lanes];
        prevBottomFrac = new float[lanes];
        speedFracPerSec = new float[lanes];
        lastFireMs = new long[lanes];
        for (int i = 0; i < lanes; i++) {
            prevBottomFrac[i] = -1f;
            speedFracPerSec[i] = 0.6f;
            lastFireMs[i] = -10000L;
        }
        framesAnalyzed = 0;
        tapsFired = 0;
        frameTimeCount = 0;
        frameTimeIndex = 0;
    }

    public long framesAnalyzed() { return framesAnalyzed; }
    public long tapsFired() { return tapsFired; }

    /** Measured analysed frames per second over the recent window. */
    public double measuredFps() {
        if (frameTimeCount < 2) return 0;
        long newest = frameTimes[(frameTimeIndex + frameTimes.length - 1)
                % frameTimes.length];
        long oldest = frameTimeCount < frameTimes.length
                ? frameTimes[0]
                : frameTimes[frameTimeIndex % frameTimes.length];
        long span = newest - oldest;
        if (span <= 0) return 0;
        return (frameTimeCount - 1) * 1000.0 / span;
    }

    /**
     * Analyse one frame. {@code argb} is row-major ARGB pixels of size
     * {@code width*height} (already downscaled by the caller). Returns
     * tap events to dispatch now (possibly empty, possibly several).
     */
    public List<Event> analyze(int[] argb, int width, int height, long nowMs) {
        List<Event> events = new ArrayList<>();
        if (argb == null || width < 8 || height < 8
                || argb.length < width * height) {
            return events;
        }
        framesAnalyzed++;
        frameTimes[frameTimeIndex % frameTimes.length] = nowMs;
        frameTimeIndex++;
        if (frameTimeCount < frameTimes.length) frameTimeCount++;

        int lanes = Math.max(1, config.lanes);
        if (fired.length != lanes) reset();
        float laneW = (float) width / lanes;
        float hitY = clamp(config.hitLineFrac, 0.3f, 0.98f) * height;
        int step = Math.max(1, height / 260);
        int scanTop = (int) (height * 0.30f);
        int scanBottom = height - 1;

        for (int lane = 0; lane < lanes; lane++) {
            int cx = (int) ((lane + 0.5f) * laneW);
            int spread = Math.max(1, (int) (laneW * 0.18f));
            int edgeX = Math.min(width - 1, (int) (lane * laneW) + 1);

            // Lowest contiguous tile segment in this lane.
            int bottom = -1;
            int top = -1;
            int gapRun = 0;
            for (int y = scanBottom; y >= scanTop; y -= step) {
                boolean tile = isTileAt(argb, width, cx, spread, edgeX, y);
                if (tile) {
                    if (bottom < 0) bottom = y;
                    top = y;
                    gapRun = 0;
                } else if (bottom >= 0) {
                    gapRun++;
                    if (gapRun > 2) break;
                }
            }

            boolean presentAtHit = false;
            for (int dy = -2; dy <= 2; dy++) {
                int y = (int) hitY + dy * step;
                if (y >= 0 && y < height
                        && isTileAt(argb, width, cx, spread, edgeX, y)) {
                    presentAtHit = true;
                    break;
                }
            }

            float bottomFrac = bottom < 0 ? -1f : (float) bottom / height;
            float topFrac = top < 0 ? -1f : (float) top / height;

            // Measured tile speed for hold length.
            if (bottomFrac >= 0 && prevBottomFrac[lane] >= 0) {
                float moved = bottomFrac - prevBottomFrac[lane];
                if (moved > 0.002f && moved < 0.25f) {
                    // Assume roughly one frame step; caller frames are
                    // 16-50ms, so normalise with the measured fps.
                    double fps = measuredFps();
                    float perSec = fps > 1 ? (float) (moved * fps) : moved * 30f;
                    if (perSec > 0.1f && perSec < 4f) {
                        speedFracPerSec[lane] =
                                speedFracPerSec[lane] * 0.7f + perSec * 0.3f;
                    }
                }
            }

            // A new tile in the same lane: the lowest bottom edge jumped
            // back up because the previous tile left and the next one's
            // bottom is higher. Re-arm immediately.
            boolean newTile = fired[lane] && bottomFrac >= 0
                    && prevBottomFrac[lane] > 0
                    && bottomFrac < prevBottomFrac[lane] - 0.09f
                    && presentAtHit;
            if (newTile) fired[lane] = false;

            if (!presentAtHit) {
                gapFrames[lane]++;
                if (gapFrames[lane] >= 2) fired[lane] = false;
            } else {
                gapFrames[lane] = 0;
            }

            boolean reached = presentAtHit && bottom >= 0
                    && bottomFrac >= config.hitLineFrac - 0.055f;
            boolean cooled = nowMs - lastFireMs[lane] >= 120;
            if (reached && !fired[lane] && cooled) {
                Event e = new Event();
                e.lane = lane;
                e.xFrac = (lane + 0.5f) / lanes;
                float tapY = Math.min(config.hitLineFrac, bottomFrac - 0.035f);
                if (topFrac >= 0) tapY = Math.max(tapY, topFrac + 0.02f);
                e.yFrac = clamp(tapY, 0.05f, 0.97f);
                float extent = bottomFrac - Math.max(0f, topFrac);
                if (extent > 0.24f) {
                    float speed = Math.max(0.25f, speedFracPerSec[lane]);
                    long hold = (long) (extent / speed * 1000f);
                    e.holdMs = Math.max(350L, Math.min(2500L, hold));
                } else {
                    e.holdMs = 0L;
                }
                e.delayMs = Math.max(0, config.tapDelayMs);
                events.add(e);
                fired[lane] = true;
                lastFireMs[lane] = nowMs;
                tapsFired++;
            }

            if (bottomFrac >= 0) prevBottomFrac[lane] = bottomFrac;
            else if (!presentAtHit) prevBottomFrac[lane] = -1f;
        }
        return events;
    }

    // ------------------------------------------------------------ pixels

    private boolean isTileAt(int[] argb, int width, int cx, int spread,
                             int edgeX, int y) {
        int centre = argb[y * width + clampInt(cx, 0, width - 1)];
        int left = argb[y * width + clampInt(cx - spread, 0, width - 1)];
        int right = argb[y * width + clampInt(cx + spread, 0, width - 1)];
        int edge = argb[y * width + clampInt(edgeX, 0, width - 1)];
        int votes = 0;
        if (isTileColor(centre, edge)) votes++;
        if (isTileColor(left, edge)) votes++;
        if (isTileColor(right, edge)) votes++;
        return votes >= 2;
    }

    /**
     * A tile pixel: dark in absolute terms, or saturated blue/violet,
     * or far darker than the lane-edge background sample at the same
     * row (backgrounds change colour during a song; tiles stay dark).
     */
    boolean isTileColor(int argb, int edgeArgb) {
        int r = (argb >> 16) & 0xFF;
        int g = (argb >> 8) & 0xFF;
        int b = argb & 0xFF;
        double lum = 0.299 * r + 0.587 * g + 0.114 * b;
        int sens = Math.max(0, Math.min(100, config.sensitivity));
        double darkThreshold = 65 + sens * 1.15;      // 65..180
        if (lum < darkThreshold) return true;
        // Saturated blue / violet long tiles.
        if (b > 95 && b - r > 42 && b - g > 12 && lum < 205) return true;
        // Contrast against the background sample at the lane edge.
        int er = (edgeArgb >> 16) & 0xFF;
        int eg = (edgeArgb >> 8) & 0xFF;
        int eb = edgeArgb & 0xFF;
        double edgeLum = 0.299 * er + 0.587 * eg + 0.114 * eb;
        double needed = 95 - sens * 0.55;             // 95..40
        return edgeLum - lum > needed;
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static int clampInt(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}

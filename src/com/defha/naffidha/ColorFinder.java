package com.defha.naffidha;

import java.util.ArrayDeque;

/**
 * Pure pixel vision: find the largest cluster of a spoken colour
 * («اضغط على اللون الأحمر») in an ARGB pixel array and return its
 * centroid. No Android imports; host JVM tested on synthetic frames.
 * Frames are analysed in memory only, never saved or sent.
 */
public final class ColorFinder {
    private ColorFinder() {}

    public static final class Hit {
        public int x, y;        // centroid in source pixels
        public int cells;       // cluster size in grid cells
        public boolean found() { return cells > 0; }
    }

    /** Colour name (normalized Arabic or English) -> target, or null. */
    public static String colorKey(String spoken) {
        if (spoken == null) return null;
        String n = Arabic.normalize(spoken);
        if (n.contains("احمر") || n.contains("red")) return "red";
        if (n.contains("اخضر") || n.contains("green")) return "green";
        if (n.contains("ازرق") || n.contains("blue")) return "blue";
        if (n.contains("اصفر") || n.contains("yellow")) return "yellow";
        if (n.contains("برتقالي") || n.contains("orange")) return "orange";
        if (n.contains("بنفسجي") || n.contains("موف") || n.contains("purple")
                || n.contains("violet")) return "purple";
        if (n.contains("وردي") || n.contains("زهري") || n.contains("pink")) return "pink";
        if (n.contains("اسود") || n.contains("black")) return "black";
        if (n.contains("ابيض") || n.contains("white")) return "white";
        return null;
    }

    /** Does one ARGB pixel belong to the target colour family? */
    public static boolean matches(int argb, String key) {
        if (key == null) return false;
        int r = (argb >> 16) & 0xFF;
        int g = (argb >> 8) & 0xFF;
        int b = argb & 0xFF;
        int max = Math.max(r, Math.max(g, b));
        int min = Math.min(r, Math.min(g, b));
        int sat = max - min;
        switch (key) {
            case "red":    return r > 110 && r - g > 55 && r - b > 55;
            case "green":  return g > 90 && g - r > 40 && g - b > 25;
            case "blue":   return b > 90 && b - r > 45 && b - g > 20;
            case "yellow": return r > 150 && g > 130 && r - b > 70 && g - b > 60;
            case "orange": return r > 150 && g > 70 && g < 180 && r - b > 80 && r - g > 40;
            case "purple": return r > 70 && b > 90 && sat > 45
                    && Math.abs(r - b) < 90 && g < r && g < b;
            case "pink":   return r > 170 && b > 110 && g > 80 && r - g > 45;
            case "black":  return max < 45;
            case "white":  return min > 215;
            default:       return false;
        }
    }

    /**
     * Largest connected cluster of the colour. The frame is reduced to
     * a grid (cell ~8px) where a cell counts when most sampled pixels
     * match, then flood-filled; the biggest cluster wins.
     */
    public static Hit largestCluster(int[] pixels, int w, int h, String key) {
        Hit best = new Hit();
        if (pixels == null || w <= 0 || h <= 0 || key == null
                || pixels.length < w * h) {
            return best;
        }
        int cell = Math.max(4, Math.min(w, h) / 90);
        int gw = (w + cell - 1) / cell;
        int gh = (h + cell - 1) / cell;
        boolean[] grid = new boolean[gw * gh];
        for (int gy = 0; gy < gh; gy++) {
            for (int gx = 0; gx < gw; gx++) {
                int hits = 0, total = 0;
                for (int dy = 0; dy < cell; dy += Math.max(1, cell / 2)) {
                    int y = Math.min(h - 1, gy * cell + dy);
                    for (int dx = 0; dx < cell; dx += Math.max(1, cell / 2)) {
                        int x = Math.min(w - 1, gx * cell + dx);
                        total++;
                        if (matches(pixels[y * w + x], key)) hits++;
                    }
                }
                grid[gy * gw + gx] = total > 0 && hits * 2 >= total;
            }
        }
        boolean[] seen = new boolean[gw * gh];
        ArrayDeque<Integer> stack = new ArrayDeque<>();
        for (int i = 0; i < grid.length; i++) {
            if (!grid[i] || seen[i]) continue;
            int cells = 0;
            long sumX = 0, sumY = 0;
            stack.clear();
            stack.push(i);
            seen[i] = true;
            while (!stack.isEmpty()) {
                int cur = stack.pop();
                int cx = cur % gw, cy = cur / gw;
                cells++;
                sumX += cx;
                sumY += cy;
                int[] nb = {cur - 1, cur + 1, cur - gw, cur + gw};
                for (int j = 0; j < nb.length; j++) {
                    int nIdx = nb[j];
                    if (nIdx < 0 || nIdx >= grid.length || seen[nIdx]
                            || !grid[nIdx]) continue;
                    if ((j == 0 && cx == 0) || (j == 1 && cx == gw - 1)) continue;
                    seen[nIdx] = true;
                    stack.push(nIdx);
                }
            }
            if (cells > best.cells) {
                best.cells = cells;
                best.x = (int) ((sumX / (double) cells + 0.5) * cell);
                best.y = (int) ((sumY / (double) cells + 0.5) * cell);
            }
        }
        // A couple of stray cells are noise, not a button.
        if (best.cells < 3) best.cells = 0;
        return best;
    }
}

package com.defha.naffidha;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * «علّمها» routines: a recorded sequence of the user's own actions,
 * replayed offline by voice. Pure model + text storage; no Android
 * imports, host JVM tested.
 *
 * A step never carries typed text or passwords: only tap/swipe
 * coordinates (relative 0..1), open-app package, back/home, wait.
 */
public final class Routines {
    private Routines() {}

    public static final String TAP = "tap";
    public static final String LONG_TAP = "long";
    public static final String SWIPE = "swipe";
    public static final String OPEN = "open";
    public static final String BACK = "back";
    public static final String HOME = "home";
    public static final String WAIT = "wait";

    public static final class Step {
        public String kind = TAP;
        public float x, y, x2, y2;   // relative 0..1
        public long delayMs = 600;   // wait before this step
        public String arg = "";      // package for OPEN only

        public Step() {}
        public Step(String kind, float x, float y, long delayMs) {
            this.kind = kind; this.x = x; this.y = y; this.delayMs = delayMs;
        }
    }

    public static final class Routine {
        public String name = "";
        public final List<Step> steps = new ArrayList<>();
    }

    private static boolean allowedKind(String kind) {
        return TAP.equals(kind) || LONG_TAP.equals(kind) || SWIPE.equals(kind)
                || OPEN.equals(kind) || BACK.equals(kind) || HOME.equals(kind)
                || WAIT.equals(kind);
    }

    private static float clamp01(float v) {
        if (Float.isNaN(v) || v < 0f) return 0f;
        return Math.min(1f, v);
    }

    public static long clampDelay(long ms) {
        if (ms < 200) return 200;
        return Math.min(8000, ms);
    }

    /** Drop anything unsafe/unknown; clamp coordinates and delays. */
    public static Routine sanitize(Routine r) {
        Routine out = new Routine();
        if (r == null) return out;
        out.name = r.name == null ? "" : r.name.trim()
                .replace('\t', ' ').replace('\n', ' ');
        for (Step s : r.steps) {
            if (s == null || !allowedKind(s.kind)) continue;
            Step c = new Step();
            c.kind = s.kind;
            c.x = clamp01(s.x); c.y = clamp01(s.y);
            c.x2 = clamp01(s.x2); c.y2 = clamp01(s.y2);
            c.delayMs = clampDelay(s.delayMs);
            // Only a package name may ride along, and only for OPEN.
            c.arg = OPEN.equals(s.kind) && s.arg != null
                    ? s.arg.trim().replaceAll("[^A-Za-z0-9._]", "") : "";
            if (OPEN.equals(c.kind) && c.arg.isEmpty()) continue;
            out.steps.add(c);
            if (out.steps.size() >= 120) break;
        }
        return out;
    }

    // ------------------------------------------------------------ storage
    // Format, one routine per block:
    //   name \t step;step;…
    //   step = kind,x,y,x2,y2,delayMs,arg

    public static String encode(List<Routine> routines) {
        StringBuilder b = new StringBuilder();
        if (routines == null) return "";
        for (Routine raw : routines) {
            Routine r = sanitize(raw);
            if (r.name.isEmpty() || r.steps.isEmpty()) continue;
            if (b.length() > 0) b.append('\n');
            b.append(r.name).append('\t');
            for (int i = 0; i < r.steps.size(); i++) {
                Step s = r.steps.get(i);
                if (i > 0) b.append(';');
                b.append(String.format(Locale.ROOT, "%s,%.4f,%.4f,%.4f,%.4f,%d,%s",
                        s.kind, s.x, s.y, s.x2, s.y2, s.delayMs, s.arg));
            }
        }
        return b.toString();
    }

    public static List<Routine> decode(String raw) {
        List<Routine> out = new ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) return out;
        for (String line : raw.split("\n")) {
            int tab = line.indexOf('\t');
            if (tab <= 0) continue;
            Routine r = new Routine();
            r.name = line.substring(0, tab).trim();
            for (String part : line.substring(tab + 1).split(";")) {
                String[] f = part.split(",", -1);
                if (f.length < 6) continue;
                try {
                    Step s = new Step();
                    s.kind = f[0].trim();
                    s.x = Float.parseFloat(f[1]);
                    s.y = Float.parseFloat(f[2]);
                    s.x2 = Float.parseFloat(f[3]);
                    s.y2 = Float.parseFloat(f[4]);
                    s.delayMs = Long.parseLong(f[5].trim());
                    s.arg = f.length > 6 ? f[6].trim() : "";
                    r.steps.add(s);
                } catch (NumberFormatException ignored) {
                    // Skip a corrupt step, keep the rest of the routine.
                }
            }
            Routine clean = sanitize(r);
            if (!clean.name.isEmpty() && !clean.steps.isEmpty()) out.add(clean);
        }
        return out;
    }

    /** Add or replace by normalized name; newest first, capped. */
    public static List<Routine> upsert(List<Routine> routines, Routine routine) {
        List<Routine> out = new ArrayList<>();
        Routine clean = sanitize(routine);
        if (clean.name.isEmpty() || clean.steps.isEmpty()) {
            out.addAll(routines);
            return out;
        }
        out.add(clean);
        String key = Arabic.normalize(clean.name);
        for (Routine r : routines) {
            if (!Arabic.normalize(r.name).equals(key)) out.add(r);
        }
        while (out.size() > 40) out.remove(out.size() - 1);
        return out;
    }

    public static List<Routine> remove(List<Routine> routines, String name) {
        List<Routine> out = new ArrayList<>();
        String key = Arabic.normalize(name == null ? "" : name);
        for (Routine r : routines) {
            if (!Arabic.normalize(r.name).equals(key)) out.add(r);
        }
        return out;
    }

    public static List<Routine> rename(List<Routine> routines,
                                       String oldName, String newName) {
        List<Routine> out = new ArrayList<>();
        String key = Arabic.normalize(oldName == null ? "" : oldName);
        for (Routine r : routines) {
            if (Arabic.normalize(r.name).equals(key)
                    && newName != null && !newName.trim().isEmpty()) {
                Routine copy = sanitize(r);
                copy.name = newName.trim();
                out.add(copy);
            } else {
                out.add(r);
            }
        }
        return out;
    }

    /**
     * Fuzzy routine match for a spoken phrase. Strips routine filler
     * («شغّل روتين…», «نفّذ…») then scores name similarity; returns the
     * routine only at a confident score so ordinary commands are not
     * hijacked.
     */
    public static Routine match(List<Routine> routines, String spoken) {
        if (routines == null || routines.isEmpty() || spoken == null) return null;
        String want = stripRoutineFiller(Arabic.normalize(spoken));
        if (want.isEmpty()) return null;
        Routine best = null;
        int bestScore = 0;
        for (Routine r : routines) {
            String name = Arabic.normalize(r.name);
            int score = name.equals(want) ? 100 : Arabic.similarity(want, name);
            if (score > bestScore) { bestScore = score; best = r; }
        }
        return bestScore >= 78 ? best : null;
    }

    public static String stripRoutineFiller(String normalized) {
        String s = normalized == null ? "" : normalized.trim();
        String[] prefixes = {
            "شغل روتين ", "نفذ روتين ", "شغل لي روتين ", "روتين ",
            "شغل ", "نفذ ", "اعمل ", "سو ", "سوي ", "ابدأ روتين ",
            "ابدا روتين ", "شغلي روتين ",
        };
        boolean changed = true;
        int guard = 0;
        while (changed && guard++ < 4) {
            changed = false;
            for (String pre : prefixes) {
                String p = Arabic.normalize(pre);
                if (s.startsWith(p + " ")) {
                    s = s.substring(p.length()).trim();
                    changed = true;
                }
            }
        }
        return s;
    }

    /** Total replay time with clamped delays, for the UI/summary. */
    public static long totalMs(Routine r) {
        long total = 0;
        if (r != null) for (Step s : r.steps) total += clampDelay(s.delayMs);
        return total;
    }
}

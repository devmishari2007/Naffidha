package com.defha.naffidha;

import java.util.HashMap;
import java.util.Map;

/** Pure Arabic text helpers: normalization, number words, clock parsing.
 *  No Android imports so host JVM tests can cover this class. */
public final class Arabic {
    private Arabic() {}

    /** Normalize for matching: strip diacritics/tatweel, unify letter
     *  variants, convert Arabic-Indic digits, lowercase Latin, turn
     *  punctuation (except ':') into spaces, collapse whitespace. */
    public static String normalize(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '\u064B' && c <= '\u0652') continue;      // tanwin/harakat
            if (c == '\u0670' || c == '\u0640') continue;      // superscript alef, tatweel
            if (c >= '\u0660' && c <= '\u0669') c = (char) ('0' + (c - '\u0660'));
            else if (c >= '\u06F0' && c <= '\u06F9') c = (char) ('0' + (c - '\u06F0'));
            else if (c == 'أ' || c == 'إ' || c == 'آ' || c == 'ٱ') c = 'ا';
            else if (c == 'ة') c = 'ه';
            else if (c == 'ى') c = 'ي';
            else if (c == 'ؤ') c = 'و';
            // ء and ئ are kept: removing them breaks words like مساء/إلغاء/رئيسية.
            else if (Character.isLetterOrDigit(c) || c == ':' || c == '.' || c == '/') {
                c = Character.toLowerCase(c);
            } else {
                c = ' ';
            }
            b.append(c);
        }
        return b.toString().replaceAll("\\s+", " ").trim();
    }

    private static final Map<String, Integer> NUMBERS = new HashMap<>();
    static {
        NUMBERS.put("واحد", 1); NUMBERS.put("واحده", 1); NUMBERS.put("احد", 1);
        NUMBERS.put("اثنان", 2); NUMBERS.put("اثنين", 2); NUMBERS.put("اثنتان", 2);
        NUMBERS.put("اثنتين", 2); NUMBERS.put("تنين", 2);
        NUMBERS.put("ثلاثه", 3); NUMBERS.put("تلاته", 3); NUMBERS.put("ثلاث", 3);
        NUMBERS.put("اربعه", 4); NUMBERS.put("اربع", 4);
        NUMBERS.put("خمسه", 5); NUMBERS.put("خمس", 5);
        NUMBERS.put("سته", 6); NUMBERS.put("ست", 6);
        NUMBERS.put("سبعه", 7); NUMBERS.put("سبع", 7);
        NUMBERS.put("ثمانيه", 8); NUMBERS.put("تمانيه", 8); NUMBERS.put("ثماني", 8);
        NUMBERS.put("تسعه", 9); NUMBERS.put("تسع", 9);
        NUMBERS.put("عشره", 10); NUMBERS.put("عشر", 10);
        NUMBERS.put("احد عشر", 11); NUMBERS.put("احداشر", 11); NUMBERS.put("حداشر", 11);
        NUMBERS.put("اثنا عشر", 12); NUMBERS.put("اثني عشر", 12);
        NUMBERS.put("اتناشر", 12); NUMBERS.put("اثناشر", 12);
        NUMBERS.put("عشرين", 20); NUMBERS.put("ثلاثين", 30); NUMBERS.put("تلاتين", 30);
        NUMBERS.put("اربعين", 40); NUMBERS.put("خمسين", 50); NUMBERS.put("ستين", 60);
        NUMBERS.put("نص", -2); // marker handled by caller via fractions
    }

    /** Number word or digits -> value, or -1 when not a number.
     *  Input must already be normalized. */
    public static int numberWord(String token) {
        if (token == null || token.isEmpty()) return -1;
        Integer v = NUMBERS.get(token);
        if (v != null && v > 0) return v;
        try {
            return Integer.parseInt(token);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public static boolean isNumberWord(String token) {
        return numberWord(token) >= 0;
    }

    /** Result of parsing a spoken clock time. hour is 0-23. */
    public static final class Clock {
        public final int hour;
        public final int minute;
        public Clock(int hour, int minute) { this.hour = hour; this.minute = minute; }
    }

    /**
     * Parse a clock time out of a normalized phrase, e.g.
     * "سبعه الصبح", "7:30 مساء", "الساعه سبعه ونص الصباح", "اثنا عشر الظهر",
     * "9 بالليل", "سته وربع المغرب". Returns null when no hour is found.
     */
    public static Clock parseClock(String normalized) {
        if (normalized == null) return null;
        String s = " " + normalized + " ";
        boolean pm = containsAny(s, " مساء ", " بالليل ", " الليل ", " ليلا ",
                " المغرب ", " العصر ", " بعد الظهر ", " pm ");
        boolean noon = containsAny(s, " الظهر ", " ظهرا ");
        boolean am = containsAny(s, " الصبح ", " صباحا ", " الصباح ", " الفجر ", " am ");

        int hour = -1;
        int minute = 0;

        // Explicit H:MM form first.
        java.util.regex.Matcher m =
                java.util.regex.Pattern.compile("(\\d{1,2})\\s*:\\s*(\\d{1,2})").matcher(s);
        if (m.find()) {
            hour = Integer.parseInt(m.group(1));
            minute = Integer.parseInt(m.group(2));
        } else {
            String[] tokens = normalized.split(" ");
            for (int i = 0; i < tokens.length; i++) {
                String t = tokens[i];
                if (t.equals("الساعه") || t.equals("ساعه") || t.equals("منبه")
                        || t.equals("المنبه")) continue;
                // Two-word numbers: احد عشر / اثنا عشر
                if (i + 1 < tokens.length) {
                    int two = numberWord(t + " " + tokens[i + 1]);
                    if (two >= 11) { hour = two; i++; break; }
                }
                int v = numberWord(t);
                if (v >= 1 && v <= 24) { hour = v; break; }
            }
            if (hour < 0) return null;
            if (s.contains(" ونص ") || s.contains(" والنص ")) minute = 30;
            else if (s.contains(" وربع ")) minute = 15;
            else if (s.contains(" الا ربع ")) { minute = 45; hour = hour - 1; if (hour < 0) hour = 23; }
            else if (s.contains(" وثلث ")) minute = 20;
            else {
                // "سبعه وخمسه" style minutes after و
                for (int i = 0; i < tokens.length; i++) {
                    String t = tokens[i];
                    if (t.startsWith("و") && t.length() > 1) {
                        int v = numberWord(t.substring(1));
                        if (v >= 1 && v <= 59 && v != hour) { minute = v; break; }
                    }
                }
            }
        }
        if (hour < 0 || hour > 24 || minute < 0 || minute > 59) return null;
        if (hour == 24) hour = 0;
        if (noon && hour < 12) hour += 12;
        else if (pm && hour < 12) hour += 12;
        else if (am && hour == 12) hour = 0;
        return new Clock(hour, minute);
    }

    /**
     * Parse a timer duration in seconds from a normalized phrase:
     * "خمس دقائق", "5 دقائق", "دقيقتين", "ثلاثين ثانيه", "ساعه", "نص ساعه".
     * Returns -1 when nothing is found.
     */
    public static int parseDurationSeconds(String normalized) {
        if (normalized == null) return -1;
        String s = " " + normalized + " ";
        if (s.contains(" نص ساعه ") || s.contains(" نصف ساعه ")) return 30 * 60;
        if (s.contains(" دقيقتين ") || s.contains(" دقيقتان ")) return 120;
        if (s.contains(" ثانيتين ")) return 2;
        if (s.contains(" ساعتين ")) return 2 * 3600;

        String[] tokens = normalized.split(" ");
        int amount = -1;
        String unit = null;
        for (int i = 0; i < tokens.length; i++) {
            String t = tokens[i];
            if (isMinuteUnit(t) || isSecondUnit(t) || isHourUnit(t)) {
                unit = t;
                if (i > 0) {
                    // two-word amount before unit
                    if (i > 1) {
                        int two = numberWord(tokens[i - 2] + " " + tokens[i - 1]);
                        if (two > 0) amount = two;
                    }
                    if (amount < 0) amount = numberWord(tokens[i - 1]);
                }
                break;
            }
            // "٣٠ ثانيه" digits handled above; "خمسه" alone handled by caller
        }
        if (unit == null) {
            // Bare number with no unit: treat as minutes when plausible.
            for (String t : tokens) {
                int v = numberWord(t);
                if (v > 0) return v * 60;
            }
            return -1;
        }
        if (amount < 0) amount = 1; // "دقيقه" alone = one minute
        if (isSecondUnit(unit)) return amount;
        if (isHourUnit(unit)) return amount * 3600;
        return amount * 60;
    }

    private static boolean isMinuteUnit(String t) {
        return t.equals("دقائق") || t.equals("دقايق") || t.equals("دقيقه")
                || t.equals("دقائقا") || t.equals("دقيقه.") || t.equals("min")
                || t.equals("د");
    }

    private static boolean isSecondUnit(String t) {
        return t.equals("ثانيه") || t.equals("ثواني") || t.equals("ثوان")
                || t.equals("ثانيتين") || t.equals("sec");
    }

    private static boolean isHourUnit(String t) {
        return t.equals("ساعه") || t.equals("ساعات") || t.equals("ساعتين");
    }

    public static boolean containsAny(String haystack, String... needles) {
        for (String n : needles) if (haystack.contains(n)) return true;
        return false;
    }

    /** Small Levenshtein distance for fuzzy app-name matching. */
    public static int editDistance(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] tmp = prev; prev = cur; cur = tmp;
        }
        return prev[b.length()];
    }

    /** Similarity score 0..100 between two normalized names. */
    public static int similarity(String a, String b) {
        if (a.isEmpty() || b.isEmpty()) return 0;
        if (a.equals(b)) return 100;
        if (b.contains(a) || a.contains(b)) return 85;
        // Token overlap
        String[] at = a.split(" ");
        String[] bt = b.split(" ");
        int hits = 0;
        for (String t : at) {
            if (t.length() < 2) continue;
            for (String u : bt) if (t.equals(u)) { hits++; break; }
        }
        int tokenScore = at.length == 0 ? 0 : (hits * 80) / at.length;
        int dist = editDistance(a, b);
        int maxLen = Math.max(a.length(), b.length());
        int editScore = maxLen == 0 ? 0 : (int) (100.0 * (1.0 - (double) dist / maxLen));
        return Math.max(tokenScore, editScore);
    }
}

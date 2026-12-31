package com.defha.naffidha;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Spoken arithmetic in Arabic dialect/Fusha, fully offline:
 * «احسب خمسة زائد ثلاثة», «كم يساوي اتناشر في أربعة», «١٠٠ ناقص ٢٥».
 * Pure, host JVM tested. Returns NaN when nothing calculable is said.
 */
public final class SpokenCalc {
    private SpokenCalc() {}

    private static final String[] TRIGGERS = {
        "احسب", "احسبي", "احسب لي", "كم يساوي", "كم ناتج", "ما ناتج",
        "ناتج", "يساوي كم", "حساب",
    };

    public static boolean looksLikeCalc(String normalized) {
        if (normalized == null) return false;
        String padded = " " + normalized + " ";
        for (String t : TRIGGERS) {
            if (padded.contains(" " + Arabic.normalize(t) + " ")
                    || normalized.startsWith(Arabic.normalize(t) + " ")) {
                return !Double.isNaN(evaluate(normalized));
            }
        }
        return false;
    }

    /** Evaluate the arithmetic inside a normalized phrase, or NaN. */
    public static double evaluate(String normalized) {
        if (normalized == null) return Double.NaN;
        List<Object> tokens = tokenize(normalized);
        // Need at least number op number.
        if (tokens.size() < 3) return Double.NaN;
        try {
            int[] pos = {0};
            double value = parseExpr(tokens, pos);
            if (pos[0] < tokens.size()) return Double.NaN;
            return value;
        } catch (Exception e) {
            return Double.NaN;
        }
    }

    /** Tokens are Double numbers and Character operators + - * /. */
    private static List<Object> tokenize(String n) {
        String s = " " + n + " ";
        // Multi-word operators first.
        s = s.replace(" مقسوم علي ", " / ")
             .replace(" مقسومه علي ", " / ")
             .replace(" ضرب ", " * ")
             .replace(" في ", " * ")
             .replace(" زائد ", " + ")
             .replace(" زايد ", " + ")
             .replace(" جمع ", " + ")
             .replace(" ناقص ", " - ")
             .replace(" طرح ", " - ")
             .replace(" قسمة ", " / ")
             .replace(" قسمه ", " / ")
             .replace(" علي ", " / ");
        List<Object> out = new ArrayList<>();
        String[] parts = s.trim().split("\\s+");
        for (int i = 0; i < parts.length; i++) {
            String t = parts[i];
            if (t.equals("+") || t.equals("-") || t.equals("*") || t.equals("/")) {
                out.add(t.charAt(0));
                continue;
            }
            // Two-word numbers: اثنا عشر / احد عشر
            if (i + 1 < parts.length) {
                int two = Arabic.numberWord(t + " " + parts[i + 1]);
                if (two >= 11) { out.add((double) two); i++; continue; }
            }
            // Compound: خمسة وعشرين = 25, ثلاثة وثلاثين = 33
            if (i + 1 < parts.length && parts[i + 1].startsWith("و")
                    && parts[i + 1].length() > 1) {
                int ones = Arabic.numberWord(t);
                int tens = Arabic.numberWord(parts[i + 1].substring(1));
                if (ones >= 1 && ones <= 9 && tens >= 20 && tens % 10 == 0) {
                    out.add((double) (ones + tens));
                    i++;
                    continue;
                }
            }
            int v = Arabic.numberWord(t);
            if (v >= 0) { out.add((double) v); continue; }
            try {
                out.add(Double.parseDouble(t));
            } catch (NumberFormatException ignored) {
                // Filler words (احسب/كم/يساوي) are skipped.
            }
        }
        // A leading/trailing operator makes it not-a-calculation.
        while (!out.isEmpty() && out.get(0) instanceof Character) out.remove(0);
        while (!out.isEmpty()
                && out.get(out.size() - 1) instanceof Character) {
            out.remove(out.size() - 1);
        }
        return out;
    }

    private static double parseExpr(List<Object> tokens, int[] pos) {
        double value = parseTerm(tokens, pos);
        while (pos[0] < tokens.size() && tokens.get(pos[0]) instanceof Character) {
            char op = (Character) tokens.get(pos[0]);
            if (op != '+' && op != '-') break;
            pos[0]++;
            double rhs = parseTerm(tokens, pos);
            value = op == '+' ? value + rhs : value - rhs;
        }
        return value;
    }

    private static double parseTerm(List<Object> tokens, int[] pos) {
        double value = parseFactor(tokens, pos);
        while (pos[0] < tokens.size() && tokens.get(pos[0]) instanceof Character) {
            char op = (Character) tokens.get(pos[0]);
            if (op != '*' && op != '/') break;
            pos[0]++;
            double rhs = parseFactor(tokens, pos);
            if (op == '/' && rhs == 0) throw new ArithmeticException("div0");
            value = op == '*' ? value * rhs : value / rhs;
        }
        return value;
    }

    private static double parseFactor(List<Object> tokens, int[] pos) {
        if (pos[0] >= tokens.size()
                || !(tokens.get(pos[0]) instanceof Double)) {
            throw new IllegalArgumentException("number expected");
        }
        return (Double) tokens.get(pos[0]++);
    }

    /** Human Arabic answer: integer when whole, else 2 decimals trimmed. */
    public static String format(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) return "";
        if (value == Math.rint(value) && Math.abs(value) < 1e12) {
            return String.format(Locale.ROOT, "%d", (long) value);
        }
        String s = String.format(Locale.ROOT, "%.2f", value);
        while (s.endsWith("0")) s = s.substring(0, s.length() - 1);
        if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        return s;
    }
}

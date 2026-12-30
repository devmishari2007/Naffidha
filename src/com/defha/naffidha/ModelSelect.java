package com.defha.naffidha;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure model-selection logic (no Android imports, host-tested):
 * automatic discovery ranking from each provider's live model list,
 * migration of the retired Gemini default, and extracting the
 * replacement model a provider suggests in its own 404 message.
 *
 * Why: v1.0/v1.1 shipped a fixed default (gemini-2.5-flash) that
 * Google retired for new users; the user's real key test returned
 * HTTP 404. A fixed default will rot again, so the app now discovers
 * a working model from the provider's list and remembers what worked.
 */
public final class ModelSelect {
    private ModelSelect() {}

    /** What the user types in the model field to force rediscovery. */
    public static final String AUTO = "تلقائي";

    public static final String GEMINI_OLD_DEFAULT = "gemini-2.5-flash";
    public static final String GEMINI_NEW_DEFAULT = "gemini-3.5-flash-lite";

    public static boolean isAuto(String model) {
        if (model == null) return true;
        String m = model.trim();
        return m.isEmpty() || AUTO.equals(m) || "auto".equalsIgnoreCase(m)
                || "automatic".equalsIgnoreCase(m) || "تلقائيا".equals(m);
    }

    /**
     * Migrate a stored Gemini model: only the old shipped default (or
     * an empty value) moves to the new default. A model the user chose
     * themselves, and the auto marker, are left untouched.
     */
    public static String migrateGeminiModel(String stored) {
        if (stored == null || stored.trim().isEmpty()) return GEMINI_NEW_DEFAULT;
        String m = stored.trim();
        if (GEMINI_OLD_DEFAULT.equals(m) || ("models/" + GEMINI_OLD_DEFAULT).equals(m)) {
            return GEMINI_NEW_DEFAULT;
        }
        return m;
    }

    /** True when a provider reply means "that model does not exist (anymore)". */
    public static boolean isModelNotFound(int httpCode, String detail) {
        if (httpCode == 404) return true;
        if (detail == null) return false;
        String d = detail.toLowerCase(Locale.ROOT);
        return d.contains("not_found") || d.contains("no longer available")
                || d.contains("model not found") || d.contains("does not exist")
                || d.contains("is not found") || d.contains("unknown model")
                || d.contains("invalid model") || d.contains("model_not_found")
                || d.contains("not a valid model");
    }

    /**
     * Extract the replacement model the provider itself suggests, e.g.
     * "Please update your code to use models/gemini-3.5-flash-lite".
     * Returns "" when the message suggests nothing.
     */
    public static String suggestedModelFromError(String detail) {
        if (detail == null) return "";
        Matcher use = Pattern.compile(
                "use\\s+(?:models/)?([A-Za-z0-9][A-Za-z0-9._\\-/]*)",
                Pattern.CASE_INSENSITIVE).matcher(detail);
        while (use.find()) {
            String candidate = cleanModelId(use.group(1));
            // Skip prose like "use the Interactions API".
            if (candidate.contains("-") || candidate.contains("/")) return candidate;
        }
        Matcher models = Pattern.compile("models/([A-Za-z0-9][A-Za-z0-9._\\-]*)")
                .matcher(detail);
        String last = "";
        while (models.find()) last = models.group(1);
        // The last models/... mention is usually the suggested one;
        // the first is the retired model being complained about.
        return last;
    }

    private static String cleanModelId(String raw) {
        String s = raw.trim();
        while (!s.isEmpty() && ".,;:!?)\"]}".indexOf(s.charAt(s.length() - 1)) >= 0) {
            s = s.substring(0, s.length() - 1);
        }
        if (s.startsWith("models/")) s = s.substring("models/".length());
        return s;
    }

    // ---------------------------------------------------------- Gemini

    /**
     * Rank Gemini ListModels entries that support generateContent:
     * flash-lite first (cheapest/fastest, and Google's own suggestion),
     * then flash, then the rest; newest version first inside a tier.
     * Non-text models (embedding, imagen, veo, tts, live audio...) out.
     */
    public static List<String> rankGeminiCandidates(String listJson) {
        List<String> out = new ArrayList<>();
        if (listJson == null) return out;
        for (String obj : topLevelObjects(listJson, "\"models\"")) {
            String name = AgentJson.stringField(obj, "name");
            if (name.isEmpty()) continue;
            String id = cleanModelId(name);
            String lower = id.toLowerCase(Locale.ROOT);
            if (!lower.startsWith("gemini")) continue;
            if (!obj.contains("generateContent")) continue;
            if (containsAny(lower, "embedding", "imagen", "veo", "tts",
                    "image", "live", "audio", "aqa", "learnlm", "gemma")) {
                continue;
            }
            out.add(id);
        }
        Collections.sort(out, new Comparator<String>() {
            @Override public int compare(String a, String b) {
                int tier = geminiTier(a) - geminiTier(b);
                if (tier != 0) return tier;
                int version = compareVersionDesc(a, b);
                if (version != 0) return version;
                return a.compareTo(b);
            }
        });
        return dedupe(out);
    }

    private static int geminiTier(String id) {
        String lower = id.toLowerCase(Locale.ROOT);
        if (lower.contains("flash-lite")) return 0;
        if (lower.contains("flash")) return 1;
        if (lower.contains("pro")) return 2;
        return 3;
    }

    // ------------------------------------------------------------ Groq

    /**
     * Rank Groq /models chat models: strong instruct models first,
     * audio/guard/embedding models out entirely.
     */
    public static List<String> rankGroqCandidates(String listJson) {
        List<String> out = new ArrayList<>();
        if (listJson == null) return out;
        for (String obj : topLevelObjects(listJson, "\"data\"")) {
            String id = AgentJson.stringField(obj, "id");
            if (id.isEmpty()) continue;
            String lower = id.toLowerCase(Locale.ROOT);
            if (containsAny(lower, "whisper", "tts", "playai", "guard",
                    "embed", "orpheus", "distil")) {
                continue;
            }
            out.add(id);
        }
        Collections.sort(out, new Comparator<String>() {
            @Override public int compare(String a, String b) {
                int score = groqScore(b) - groqScore(a);
                if (score != 0) return score;
                return a.compareTo(b);
            }
        });
        return dedupe(out);
    }

    private static int groqScore(String id) {
        String lower = id.toLowerCase(Locale.ROOT);
        int score = 0;
        if (lower.contains("llama-3.3-70b")) score += 100;
        if (lower.contains("versatile")) score += 40;
        if (lower.contains("70b")) score += 30;
        if (lower.contains("instruct")) score += 10;
        if (lower.contains("llama")) score += 10;
        if (lower.contains("qwen")) score += 8;
        if (lower.contains("gpt-oss-120b")) score += 25;
        if (lower.contains("gpt-oss")) score += 15;
        if (lower.contains("8b") || lower.contains("instant")) score -= 20;
        if (lower.contains("preview")) score -= 5;
        return score;
    }

    // ------------------------------------------------------ OpenRouter

    /**
     * Rank OpenRouter /models FREE models only: zero pricing, a :free
     * suffix, or the openrouter/free router. A paid model is never
     * returned, whatever its quality.
     */
    public static List<String> rankOpenRouterCandidates(String listJson) {
        List<String> out = new ArrayList<>();
        if (listJson == null) return out;
        for (String obj : topLevelObjects(listJson, "\"data\"")) {
            String id = AgentJson.stringField(obj, "id");
            if (id.isEmpty()) continue;
            if (!isOpenRouterFree(id, obj)) continue;
            out.add(id);
        }
        Collections.sort(out, new Comparator<String>() {
            @Override public int compare(String a, String b) {
                int score = openRouterScore(b) - openRouterScore(a);
                if (score != 0) return score;
                return a.compareTo(b);
            }
        });
        return dedupe(out);
    }

    /** Free = router, :free suffix, or prompt+completion pricing both zero. */
    public static boolean isOpenRouterFree(String id, String modelObjectJson) {
        if (id == null) return false;
        if ("openrouter/free".equals(id)) return true;
        if (id.endsWith(":free")) return true;
        if (modelObjectJson == null) return false;
        String prompt = AgentJson.stringField(modelObjectJson, "prompt");
        String completion = AgentJson.stringField(modelObjectJson, "completion");
        return isZeroPrice(prompt) && isZeroPrice(completion)
                && !prompt.isEmpty() && !completion.isEmpty();
    }

    private static boolean isZeroPrice(String price) {
        if (price == null || price.trim().isEmpty()) return false;
        try {
            return Double.parseDouble(price.trim()) == 0.0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static int openRouterScore(String id) {
        String lower = id.toLowerCase(Locale.ROOT);
        int score = 0;
        if ("openrouter/free".equals(lower)) score += 200;
        if (lower.contains("llama-3.3-70b")) score += 60;
        if (lower.contains("qwen")) score += 30;
        if (lower.contains("deepseek")) score += 28;
        if (lower.contains("gemini")) score += 26;
        if (lower.contains("gpt-oss")) score += 24;
        if (lower.contains("llama")) score += 20;
        if (lower.contains("instruct")) score += 10;
        if (lower.contains("70b")) score += 15;
        if (lower.contains("32b") || lower.contains("30b")) score += 10;
        return score;
    }

    // --------------------------------------------------------- helpers

    private static boolean containsAny(String text, String... needles) {
        for (String needle : needles) {
            if (text.contains(needle)) return true;
        }
        return false;
    }

    private static List<String> dedupe(List<String> in) {
        return new ArrayList<>(new LinkedHashSet<>(in));
    }

    /** Compare the first dotted version number in each id, newest first. */
    private static int compareVersionDesc(String a, String b) {
        double[] va = firstVersion(a);
        double[] vb = firstVersion(b);
        for (int i = 0; i < Math.max(va.length, vb.length); i++) {
            double x = i < va.length ? va[i] : 0;
            double y = i < vb.length ? vb[i] : 0;
            if (x != y) return x > y ? -1 : 1;
        }
        return 0;
    }

    private static double[] firstVersion(String id) {
        Matcher m = Pattern.compile("(\\d+(?:\\.\\d+)?)").matcher(id);
        if (!m.find()) return new double[]{0};
        String[] parts = m.group(1).split("\\.");
        double[] out = new double[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try { out[i] = Double.parseDouble(parts[i]); }
            catch (NumberFormatException e) { out[i] = 0; }
        }
        return out;
    }

    /**
     * Split the objects of a top-level JSON array ("models":[...] or
     * "data":[...]) without a JSON library, respecting strings.
     */
    static List<String> topLevelObjects(String json, String arrayKey) {
        List<String> out = new ArrayList<>();
        if (json == null) return out;
        int keyIdx = json.indexOf(arrayKey);
        int start = keyIdx >= 0 ? json.indexOf('[', keyIdx) : json.indexOf('[');
        if (start < 0) return out;
        int i = start + 1;
        while (i < json.length()) {
            char c = json.charAt(i);
            if (c == ']') break;
            if (c != '{') { i++; continue; }
            int depth = 0;
            boolean inString = false;
            boolean escaped = false;
            int end = -1;
            for (int j = i; j < json.length(); j++) {
                char ch = json.charAt(j);
                if (escaped) { escaped = false; continue; }
                if (ch == '\\' && inString) { escaped = true; continue; }
                if (ch == '"') inString = !inString;
                if (inString) continue;
                if (ch == '{') depth++;
                else if (ch == '}') {
                    depth--;
                    if (depth == 0) { end = j; break; }
                }
            }
            if (end < 0) break;
            out.add(json.substring(i, end + 1));
            i = end + 1;
        }
        return out;
    }
}

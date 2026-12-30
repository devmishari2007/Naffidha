package com.defha.naffidha;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure Gemini request-shape logic (no Android imports, host-tested).
 *
 * Why: after switching to gemini-3.5-flash-lite the user's key test
 * returned HTTP 400 INVALID_ARGUMENT. Cause: our requests sent
 * thinkingConfig.thinkingBudget=0, which Gemini 3 Flash-Lite models
 * reject outright; the new control is thinkingLevel. Older models
 * (2.5 generation) accept thinkingBudget and may reject
 * thinkingLevel, so the shape depends on the model generation, with
 * a fallback ladder when a model still answers 400:
 *   variant 0: preferred shape for the model's generation
 *   variant 1: no thinkingConfig at all
 *   variant 2: generationConfig with maxOutputTokens only
 * The variant that succeeds is remembered per model and used first
 * next time.
 */
public final class GeminiRequest {
    private GeminiRequest() {}

    public static final int VARIANT_PREFERRED = 0;
    public static final int VARIANT_NO_THINKING = 1;
    public static final int VARIANT_MINIMAL = 2;
    public static final int VARIANT_COUNT = 3;

    /** Output budget includes thinking tokens, so keep real headroom. */
    public static final int TEST_MAX_TOKENS = 512;
    public static final int STEP_MAX_TOKENS = 1024;

    /** True for gemini-3, gemini-3.5-flash-lite, gemini-4... and later. */
    public static boolean isGemini3Plus(String model) {
        if (model == null) return false;
        String m = model.trim().toLowerCase(Locale.ROOT);
        if (m.startsWith("models/")) m = m.substring("models/".length());
        Matcher matcher = Pattern.compile("^gemini-(\\d+)").matcher(m);
        if (!matcher.find()) return false;
        try {
            return Integer.parseInt(matcher.group(1)) >= 3;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /**
     * The thinkingConfig object for a model generation, or "" when the
     * model family is unknown (send nothing rather than guess wrong).
     * Gemini 3+: thinkingLevel minimal. Gemini 2.5: thinkingBudget 0.
     * Flash-Lite on Gemini 3 rejects thinkingBudget=0 with HTTP 400.
     */
    public static String thinkingConfigJson(String model) {
        if (model == null) return "";
        String m = model.trim().toLowerCase(Locale.ROOT);
        if (m.startsWith("models/")) m = m.substring("models/".length());
        if (!m.startsWith("gemini-")) return "";
        if (isGemini3Plus(m)) return "{\"thinkingLevel\":\"minimal\"}";
        return "{\"thinkingBudget\":0}";
    }

    /**
     * generationConfig JSON for one ladder variant.
     * jsonMime adds responseMimeType application/json (agent steps).
     */
    public static String generationConfigJson(String model, int variant,
                                              int maxTokens, double temperature,
                                              boolean jsonMime) {
        StringBuilder b = new StringBuilder("{");
        if (variant >= VARIANT_MINIMAL) {
            b.append("\"maxOutputTokens\":").append(maxTokens);
            return b.append("}").toString();
        }
        b.append("\"temperature\":").append(temperature);
        b.append(",\"maxOutputTokens\":").append(maxTokens);
        if (variant == VARIANT_PREFERRED) {
            String thinking = thinkingConfigJson(model);
            if (!thinking.isEmpty()) {
                b.append(",\"thinkingConfig\":").append(thinking);
            }
        }
        if (jsonMime) b.append(",\"responseMimeType\":\"application/json\"");
        return b.append("}").toString();
    }

    /** Next ladder variant after a 400, or -1 when the ladder is done. */
    public static int nextVariant(int variant) {
        return variant + 1 < VARIANT_COUNT ? variant + 1 : -1;
    }

    public static int clampVariant(int variant) {
        if (variant < 0) return VARIANT_PREFERRED;
        if (variant >= VARIANT_COUNT) return VARIANT_MINIMAL;
        return variant;
    }
}

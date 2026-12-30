package com.defha.naffidha;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Minimal Gemini generateContent client using the user's own API key.
 * The key travels in the x-goog-api-key header, never in the URL.
 * All calls are blocking: invoke off the main thread.
 */
public final class Gemini {
    private Gemini() {}

    public static final class Result {
        public boolean ok;
        public String text = "";
        /** Short Arabic explanation; raw provider text stays in errorDetail. */
        public String error = "";
        public String errorDetail = "";
        public int httpCode;
        /** Model that actually generated (after any auto-discovery). */
        public String modelUsed = "";
        /** Model list was reachable but generation failed on every try. */
        public boolean partial;
        /** Arabic note about automatic model switching, when it happened. */
        public String note = "";
        /** Request-shape variant that succeeded (GeminiRequest ladder). */
        public int requestVariant = GeminiRequest.VARIANT_PREFERRED;
    }

    /** Raw ListModels JSON with the user's key, or null on failure. */
    public static String listModelsJson(String apiKey, Result failureOut) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL("https://generativelanguage.googleapis.com"
                    + "/v1beta/models?pageSize=1000");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(20000);
            conn.setReadTimeout(30000);
            conn.setRequestProperty("x-goog-api-key", apiKey.trim());
            int code = conn.getResponseCode();
            String response = readAll(code >= 200 && code < 300
                    ? conn.getInputStream() : conn.getErrorStream());
            if (code >= 200 && code < 300) return response;
            if (failureOut != null) {
                failureOut.httpCode = code;
                failureOut.error = arabicError(code, response, "Gemini");
                failureOut.errorDetail = "HTTP " + code + "\n" + response;
            }
            return null;
        } catch (Exception e) {
            if (failureOut != null) {
                failureOut.error = "تعذّر الوصول إلى Gemini. تأكد من الاتصال بالإنترنت.";
                failureOut.errorDetail = String.valueOf(e);
            }
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /**
     * Short Arabic explanation for a provider HTTP failure. The raw
     * English provider text never reaches the screen; it lives only
     * behind «نسخ التفاصيل».
     */
    public static String arabicError(int httpCode, String rawDetail, String label) {
        String detail = rawDetail == null ? "" : rawDetail;
        if (ModelSelect.isModelNotFound(httpCode, detail)) {
            return "النموذج المطلوب غير موجود أو أُوقف عند " + label
                    + ". جرّب «تلقائي» في حقل النموذج لأختار نموذجًا يعمل.";
        }
        if (httpCode == 401 || httpCode == 403) {
            return "رفض " + label + " المفتاح أو المشروع (" + httpCode
                    + "). تأكد أن المفتاح صحيح وأن خدمة النماذج مفعّلة لمشروعك.";
        }
        if (httpCode == 429) {
            return "تجاوزت حد الاستخدام المجاني عند " + label
                    + " مؤقتًا. انتظر قليلًا ثم أعد المحاولة.";
        }
        if (httpCode == 400) {
            return "رفض " + label + " صيغة الطلب (400). جرّب نموذجًا آخر"
                    + " أو اكتب «تلقائي».";
        }
        if (httpCode >= 500) {
            return "عطل مؤقت عند " + label + " (" + httpCode
                    + "). أعد المحاولة بعد قليل.";
        }
        return "رفض " + label + " الطلب (" + httpCode + "). التفاصيل في زر النسخ.";
    }

    /** Real generation check: only succeeds when text actually comes back. */
    public static Result testKey(String apiKey, String model, int preferredVariant) {
        String contents = "\"contents\":[{\"parts\":[{\"text\":\""
                + AgentJson.escape("رد بكلمة واحدة فقط: جاهز") + "\"}]}]";
        return postWithLadder(apiKey, model, preferredVariant,
                contents, GeminiRequest.TEST_MAX_TOKENS, 0, false);
    }

    /** One visual-agent step: system instruction + prompt + JPEG screenshot. */
    public static Result visualStep(String apiKey, String model,
                                    String systemInstruction, String prompt,
                                    String jpegBase64, int preferredVariant) {
        StringBuilder contents = new StringBuilder();
        contents.append("\"systemInstruction\":{\"parts\":[{\"text\":\"")
                .append(AgentJson.escape(systemInstruction)).append("\"}]},");
        contents.append("\"contents\":[{\"role\":\"user\",\"parts\":[");
        contents.append("{\"text\":\"").append(AgentJson.escape(prompt)).append("\"}");
        if (jpegBase64 != null && !jpegBase64.isEmpty()) {
            // Official REST camelCase: inlineData / mimeType.
            contents.append(",{\"inlineData\":{\"mimeType\":\"image/jpeg\",\"data\":\"")
                    .append(jpegBase64).append("\"}}");
        }
        contents.append("]}]");
        return postWithLadder(apiKey, model, preferredVariant,
                contents.toString(), GeminiRequest.STEP_MAX_TOKENS, 0.2, true);
    }

    /** Text-only planner step (no screenshot): system + prompt -> JSON. */
    public static Result textStep(String apiKey, String model,
                                  String systemInstruction, String prompt,
                                  int preferredVariant) {
        return visualStep(apiKey, model, systemInstruction, prompt, null,
                preferredVariant);
    }

    /**
     * POST generateContent, walking the request-shape ladder on HTTP
     * 400: preferred shape for the model generation, then no
     * thinkingConfig, then generationConfig with maxOutputTokens only.
     * (Gemini 3 Flash-Lite rejects thinkingBudget=0 with 400; the
     * ladder keeps any future shape change from breaking the app.)
     */
    private static Result postWithLadder(String apiKey, String model,
                                         int preferredVariant, String contentsJson,
                                         int maxTokens, double temperature,
                                         boolean jsonMime) {
        String safeModel = model == null || model.trim().isEmpty()
                || ModelSelect.isAuto(model)
                ? Prefs.DEFAULT_MODEL : model.trim();
        int variant = GeminiRequest.clampVariant(preferredVariant);
        Result result = null;
        StringBuilder detailTrail = new StringBuilder();
        while (true) {
            String body = "{" + contentsJson + ",\"generationConfig\":"
                    + GeminiRequest.generationConfigJson(
                            safeModel, variant, maxTokens, temperature, jsonMime)
                    + "}";
            result = post(apiKey, safeModel, body);
            result.requestVariant = variant;
            if (result.ok || result.httpCode != 400) break;
            int next = GeminiRequest.nextVariant(variant);
            if (next < 0) break;
            detailTrail.append("variant=").append(variant).append(" HTTP 400\n")
                    .append(result.errorDetail).append("\n---\n");
            variant = next;
        }
        if (!result.ok && detailTrail.length() > 0) {
            result.errorDetail = detailTrail.toString() + result.errorDetail;
        }
        return result;
    }

    private static Result post(String apiKey, String safeModel, String jsonBody) {
        Result result = new Result();
        if (apiKey == null || apiKey.trim().isEmpty()) {
            result.error = "لا يوجد مفتاح محفوظ. الصق مفتاح Gemini الخاص بك أولًا.";
            result.errorDetail = result.error;
            return result;
        }
        result.modelUsed = safeModel;
        HttpURLConnection conn = null;
        try {
            URL url = new URL("https://generativelanguage.googleapis.com/v1beta/models/"
                    + safeModel + ":generateContent");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(20000);
            conn.setReadTimeout(45000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("x-goog-api-key", apiKey.trim());
            byte[] payload = jsonBody.getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(payload);
            }
            result.httpCode = conn.getResponseCode();
            InputStream stream = result.httpCode >= 200 && result.httpCode < 300
                    ? conn.getInputStream() : conn.getErrorStream();
            String response = readAll(stream);
            if (result.httpCode >= 200 && result.httpCode < 300) {
                result.text = AgentJson.geminiText(response).trim();
                if (!result.text.isEmpty()) {
                    result.ok = true;
                } else {
                    result.error = "ردّ المزود دون نص. جرّب نموذجًا آخر أو أعد المحاولة.";
                    result.errorDetail = AgentJson.shortError(response, 600);
                }
            } else {
                result.error = arabicError(result.httpCode, response, "Gemini");
                result.errorDetail = "HTTP " + result.httpCode + "\n" + response;
            }
        } catch (Exception e) {
            result.error = "تعذّر الوصول إلى Gemini. تأكد من الاتصال بالإنترنت.";
            result.errorDetail = String.valueOf(e);
        } finally {
            if (conn != null) conn.disconnect();
        }
        return result;
    }

    private static String readAll(InputStream stream) throws Exception {
        if (stream == null) return "";
        StringBuilder b = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            char[] buffer = new char[4096];
            int read;
            while ((read = reader.read(buffer)) > 0) b.append(buffer, 0, read);
        }
        return b.toString();
    }
}

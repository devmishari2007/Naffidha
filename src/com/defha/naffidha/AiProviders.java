package com.defha.naffidha;

import android.content.Context;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * AI providers with the user's own keys: Groq and OpenRouter
 * (OpenAI-compatible chat completions) plus Gemini text/visual.
 * Blocking calls; invoke off the main thread. Keys travel in headers,
 * never URLs.
 *
 * Model selection (v1.1.1): a fixed default model rots — Google
 * retired gemini-2.5-flash for new users and the user's key test
 * returned HTTP 404. So when the model field says «تلقائي», or the
 * chosen model answers model-not-found, we fetch the provider's live
 * model list with the user's key, rank candidates (OpenRouter: free
 * only, never paid), try generation for real (max 3 attempts), and
 * remember the model that actually worked.
 */
public final class AiProviders {
    private AiProviders() {}

    public static final class Result {
        public boolean ok;
        public String text = "";
        /** Short Arabic explanation; raw provider text in errorDetail. */
        public String error = "";
        public String errorDetail = "";
        public int httpCode;
        /** Model that actually generated (after any auto-discovery). */
        public String modelUsed = "";
        /** Model list reachable but generation failed on every try. */
        public boolean partial;
        /** Arabic note about automatic model switching, when it happened. */
        public String note = "";
        /** Request-shape variant that succeeded (GeminiRequest ladder). */
        public int requestVariant = GeminiRequest.VARIANT_PREFERRED;
    }

    private interface Call {
        Result run(String model);
    }

    private static String endpoint(String provider) {
        if (Prefs.PROVIDER_GROQ.equals(provider)) {
            return "https://api.groq.com/openai/v1/chat/completions";
        }
        return "https://openrouter.ai/api/v1/chat/completions";
    }

    private static String modelsEndpoint(String provider) {
        if (Prefs.PROVIDER_GROQ.equals(provider)) {
            return "https://api.groq.com/openai/v1/models";
        }
        return "https://openrouter.ai/api/v1/models";
    }

    /** Real generation check for any provider, with auto-discovery. */
    public static Result testKey(Context ctx, String provider,
                                 String apiKey, String model) {
        return withDiscovery(ctx, provider, apiKey, model, new Call() {
            @Override public Result run(String m) {
                if (Prefs.PROVIDER_GEMINI.equals(provider)) {
                    return wrap(Gemini.testKey(apiKey, m, variantFor(ctx, provider, m)));
                }
                return chat(provider, apiKey, m,
                        "رد بكلمة واحدة فقط: جاهز", null, 64);
            }
        });
    }

    /** One text-planner call: system + user prompt -> steps JSON text. */
    public static Result plan(Context ctx, String provider, String apiKey,
                              String model, final String system,
                              final String prompt) {
        return withDiscovery(ctx, provider, apiKey, model, new Call() {
            @Override public Result run(String m) {
                if (Prefs.PROVIDER_GEMINI.equals(provider)) {
                    return wrap(Gemini.textStep(apiKey, m, system, prompt,
                            variantFor(ctx, provider, m)));
                }
                return chat(provider, apiKey, m, prompt, system, 900);
            }
        });
    }

    /** One visual-agent step (Gemini screenshot), with auto-discovery. */
    public static Result visual(Context ctx, String apiKey, String model,
                                final String system, final String prompt,
                                final String jpegBase64) {
        return withDiscovery(ctx, Prefs.PROVIDER_GEMINI, apiKey, model,
                new Call() {
                    @Override public Result run(String m) {
                        return wrap(Gemini.visualStep(
                                apiKey, m, system, prompt, jpegBase64,
                                variantFor(ctx, Prefs.PROVIDER_GEMINI, m)));
                    }
                });
    }

    private static int variantFor(Context ctx, String provider, String model) {
        return ctx == null ? GeminiRequest.VARIANT_PREFERRED
                : Prefs.requestVariant(ctx, provider, model);
    }

    private static void rememberSuccess(Context ctx, String provider,
                                        Result result) {
        if (ctx == null || !result.ok) return;
        if (!result.modelUsed.isEmpty()) {
            Prefs.setRequestVariant(ctx, provider, result.modelUsed,
                    result.requestVariant);
        }
    }

    /**
     * Run the call on the requested model; on «تلقائي» or a
     * model-not-found answer, discover candidates from the live list
     * and try generation on up to 3 of them, remembering the winner.
     */
    private static Result withDiscovery(Context ctx, String provider,
                                        String apiKey, String requested,
                                        Call call) {
        String label = Prefs.providerLabel(provider);
        if (apiKey == null || apiKey.trim().isEmpty()) {
            Result r = new Result();
            r.error = "لا يوجد مفتاح " + label + " محفوظ. الصقه في الإعدادات أولًا.";
            r.errorDetail = r.error;
            return r;
        }
        boolean auto = ModelSelect.isAuto(requested);
        String firstErrorDetail = "";
        if (!auto) {
            Result direct = call.run(requested.trim());
            direct.modelUsed = requested.trim();
            if (direct.ok) {
                rememberSuccess(ctx, provider, direct);
                return direct;
            }
            if (!ModelSelect.isModelNotFound(direct.httpCode, direct.errorDetail)) {
                return direct;
            }
            firstErrorDetail = direct.errorDetail;
            // fall through to discovery: the model was retired/unknown
        }

        String suggested = ModelSelect.suggestedModelFromError(firstErrorDetail);
        Result listFailure = new Result();
        List<String> candidates = discoverCandidates(provider, apiKey, listFailure);
        LinkedHashSet<String> ordered = new LinkedHashSet<>();
        if (!suggested.isEmpty()) ordered.add(suggested);
        ordered.addAll(candidates);
        if (!auto) ordered.remove(requested.trim());

        if (ordered.isEmpty()) {
            Result r = new Result();
            r.httpCode = listFailure.httpCode;
            r.partial = false;
            r.error = auto
                    ? "ما قدرت أجلب قائمة نماذج " + label
                            + " لاختيار نموذج تلقائيًا. تأكد من المفتاح والاتصال."
                    : "النموذج القديم أُوقف عند " + label
                            + "، وما قدرت أجلب قائمة البدائل. اكتب «تلقائي»"
                            + " في حقل النموذج وحاول مجددًا.";
            r.errorDetail = (firstErrorDetail.isEmpty() ? ""
                    : firstErrorDetail + "\n---\n") + listFailure.errorDetail;
            return r;
        }

        Result lastFailure = null;
        StringBuilder details = new StringBuilder();
        if (!firstErrorDetail.isEmpty()) {
            details.append(firstErrorDetail).append("\n---\n");
        }
        int attempts = 0;
        for (String candidate : ordered) {
            if (attempts >= 3) break;
            attempts++;
            Result attempt = call.run(candidate);
            attempt.modelUsed = candidate;
            if (attempt.ok) {
                if (ctx != null) {
                    Prefs.setProviderModel(ctx, provider, candidate);
                }
                rememberSuccess(ctx, provider, attempt);
                attempt.note = auto
                        ? "اخترت تلقائيًا نموذجًا يعمل: " + candidate
                        : "النموذج القديم أُوقف، جرّبت بديلًا تلقائيًا ونجح: "
                                + candidate;
                return attempt;
            }
            lastFailure = attempt;
            details.append("model=").append(candidate)
                    .append(" HTTP ").append(attempt.httpCode).append('\n')
                    .append(attempt.errorDetail).append("\n---\n");
            // A key/quota refusal will fail identically on every model;
            // only model-shaped failures are worth another candidate.
            if (!ModelSelect.isModelNotFound(attempt.httpCode, attempt.errorDetail)
                    && attempt.httpCode != 400 && attempt.httpCode != 429
                    && attempt.httpCode < 500) {
                break;
            }
        }

        Result r = new Result();
        r.partial = true;
        r.httpCode = lastFailure != null ? lastFailure.httpCode : 0;
        r.error = "وصلت إلى قائمة نماذج " + label + " وجرّبت "
                + attempts + " نموذجًا، لكن التوليد فشل في كلها. "
                + (lastFailure != null ? lastFailure.error : "");
        r.errorDetail = details.toString();
        return r;
    }

    /** Ranked live candidates for a provider (OpenRouter: free only). */
    private static List<String> discoverCandidates(String provider,
                                                   String apiKey,
                                                   Result failureOut) {
        if (Prefs.PROVIDER_GEMINI.equals(provider)) {
            Gemini.Result geminiFailure = new Gemini.Result();
            String json = Gemini.listModelsJson(apiKey, geminiFailure);
            if (json == null) {
                failureOut.httpCode = geminiFailure.httpCode;
                failureOut.error = geminiFailure.error;
                failureOut.errorDetail = geminiFailure.errorDetail;
                return new ArrayList<>();
            }
            return ModelSelect.rankGeminiCandidates(json);
        }
        String json = listModelsJson(provider, apiKey, failureOut);
        if (json == null) return new ArrayList<>();
        if (Prefs.PROVIDER_GROQ.equals(provider)) {
            return ModelSelect.rankGroqCandidates(json);
        }
        return ModelSelect.rankOpenRouterCandidates(json);
    }

    private static String listModelsJson(String provider, String apiKey,
                                         Result failureOut) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(modelsEndpoint(provider))
                    .openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(20000);
            conn.setReadTimeout(30000);
            conn.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
            if (Prefs.PROVIDER_OPENROUTER.equals(provider)) {
                conn.setRequestProperty("X-Title", "Naffidha");
            }
            int code = conn.getResponseCode();
            String response = readAll(code >= 200 && code < 300
                    ? conn.getInputStream() : conn.getErrorStream());
            if (code >= 200 && code < 300) return response;
            failureOut.httpCode = code;
            failureOut.error = Gemini.arabicError(
                    code, response, Prefs.providerLabel(provider));
            failureOut.errorDetail = "HTTP " + code + "\n" + response;
            return null;
        } catch (Exception e) {
            failureOut.error = "تعذّر الوصول إلى " + Prefs.providerLabel(provider)
                    + ". تأكد من الاتصال بالإنترنت.";
            failureOut.errorDetail = String.valueOf(e);
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static Result wrap(Gemini.Result g) {
        Result r = new Result();
        r.ok = g.ok;
        r.text = g.text;
        r.error = g.error;
        r.errorDetail = g.errorDetail;
        r.httpCode = g.httpCode;
        r.modelUsed = g.modelUsed;
        r.partial = g.partial;
        r.note = g.note;
        r.requestVariant = g.requestVariant;
        return r;
    }

    private static Result chat(String provider, String apiKey, String model,
                               String userPrompt, String system, int maxTokens) {
        Result result = new Result();
        String label = Prefs.providerLabel(provider);
        String safeModel = model == null || model.trim().isEmpty()
                || ModelSelect.isAuto(model)
                ? Prefs.defaultModel(provider) : model.trim();
        result.modelUsed = safeModel;
        StringBuilder body = new StringBuilder();
        body.append("{\"model\":\"").append(AgentJson.escape(safeModel)).append("\",");
        body.append("\"messages\":[");
        if (system != null && !system.isEmpty()) {
            body.append("{\"role\":\"system\",\"content\":\"")
                    .append(AgentJson.escape(system)).append("\"},");
        }
        body.append("{\"role\":\"user\",\"content\":\"")
                .append(AgentJson.escape(userPrompt)).append("\"}],");
        body.append("\"temperature\":0.2,\"max_tokens\":").append(maxTokens).append("}");

        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(endpoint(provider)).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(20000);
            conn.setReadTimeout(45000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
            if (Prefs.PROVIDER_OPENROUTER.equals(provider)) {
                conn.setRequestProperty("X-Title", "Naffidha");
            }
            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(payload);
            }
            result.httpCode = conn.getResponseCode();
            InputStream stream = result.httpCode >= 200 && result.httpCode < 300
                    ? conn.getInputStream() : conn.getErrorStream();
            String response = readAll(stream);
            if (result.httpCode >= 200 && result.httpCode < 300) {
                result.text = AgentJson.openAiText(response).trim();
                if (!result.text.isEmpty()) {
                    result.ok = true;
                } else {
                    result.error = "ردّ " + label + " دون نص. جرّب نموذجًا آخر"
                            + " أو اكتب «تلقائي».";
                    result.errorDetail = AgentJson.shortError(response, 600);
                }
            } else {
                result.error = Gemini.arabicError(result.httpCode, response, label);
                result.errorDetail = "HTTP " + result.httpCode + "\n" + response;
            }
        } catch (Exception e) {
            result.error = "تعذّر الوصول إلى " + label
                    + ". تأكد من الاتصال بالإنترنت.";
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

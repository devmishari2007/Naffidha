package com.defha.naffidha;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Settings + encrypted Gemini key (AES-GCM, key in Android Keystore). */
public final class Prefs {
    private static final String FILE = "naffidha";
    private static final String KEY_ALIAS = "naffidha_gemini_key";

    public static final String MODE_LOCAL = "local";
    public static final String MODE_SMART = "smart";
    public static final String MODE_VISUAL = "visual";
    /** Current Gemini default; discovery replaces it if Google retires it. */
    public static final String DEFAULT_MODEL = ModelSelect.GEMINI_NEW_DEFAULT;

    public static final String PROVIDER_GROQ = "groq";
    public static final String PROVIDER_OPENROUTER = "openrouter";
    public static final String PROVIDER_GEMINI = "gemini";
    public static final String[] PROVIDERS = {
            PROVIDER_GROQ, PROVIDER_OPENROUTER, PROVIDER_GEMINI};

    public static String defaultModel(String provider) {
        if (PROVIDER_GROQ.equals(provider)) return "llama-3.3-70b-versatile";
        if (PROVIDER_OPENROUTER.equals(provider)) return "openrouter/free";
        return DEFAULT_MODEL;
    }

    public static String providerLabel(String provider) {
        if (PROVIDER_GROQ.equals(provider)) return "Groq";
        if (PROVIDER_OPENROUTER.equals(provider)) return "OpenRouter";
        return "Gemini";
    }

    private Prefs() {}

    private static SharedPreferences sp(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /**
     * v1.4: fully offline is the default for everyone, including
     * updaters who had a cloud mode. Cloud returns only when the user
     * explicitly picks it again in «طريقة التنفيذ».
     */
    public static String mode(Context ctx) {
        if (!sp(ctx).getBoolean("mode_v14_set", false)) return MODE_LOCAL;
        String stored = sp(ctx).getString("mode", MODE_LOCAL);
        return stored == null ? MODE_LOCAL : stored;
    }

    public static void setMode(Context ctx, String mode) {
        sp(ctx).edit().putString("mode", mode)
                .putBoolean("mode_v11_set", true)
                .putBoolean("mode_v14_set", true).apply();
    }

    public static boolean isOffline(Context ctx) {
        return !OfflinePolicy.mayUseNetwork(mode(ctx));
    }

    public static String plannerProvider(Context ctx) {
        return sp(ctx).getString("planner_provider", PROVIDER_GROQ);
    }

    public static void setPlannerProvider(Context ctx, String provider) {
        sp(ctx).edit().putString("planner_provider", provider).apply();
    }

    /** Chosen planner provider if it has a key, else first with a key. */
    public static String activePlannerProvider(Context ctx) {
        String chosen = plannerProvider(ctx);
        if (hasProviderKey(ctx, chosen)) return chosen;
        for (String provider : PROVIDERS) {
            if (hasProviderKey(ctx, provider)) return provider;
        }
        return null;
    }

    public static boolean confirmDangerous(Context ctx) {
        return sp(ctx).getBoolean("confirm", true);
    }

    public static void setConfirmDangerous(Context ctx, boolean value) {
        sp(ctx).edit().putBoolean("confirm", value).apply();
    }

    public static String model(Context ctx) {
        return providerModel(ctx, PROVIDER_GEMINI);
    }

    public static void setModel(Context ctx, String model) {
        setProviderModel(ctx, PROVIDER_GEMINI, model);
    }

    public static String providerModel(Context ctx, String provider) {
        String key = PROVIDER_GEMINI.equals(provider) ? "model" : provider + "_model";
        String m = sp(ctx).getString(key, defaultModel(provider));
        if (m == null || m.trim().isEmpty()) return defaultModel(provider);
        m = m.trim();
        if (PROVIDER_GEMINI.equals(provider)) {
            // v1.1.1 migration: the shipped gemini-2.5-flash default was
            // retired by Google (user's key test: HTTP 404). Move only
            // that exact value; a model the user chose stays untouched.
            String migrated = ModelSelect.migrateGeminiModel(m);
            if (!migrated.equals(m)) {
                sp(ctx).edit().putString(key, migrated).apply();
                return migrated;
            }
        }
        return m;
    }

    public static void setProviderModel(Context ctx, String provider, String model) {
        String key = PROVIDER_GEMINI.equals(provider) ? "model" : provider + "_model";
        String value = model == null || model.trim().isEmpty()
                ? ModelSelect.AUTO : model.trim();
        if (PROVIDER_GEMINI.equals(provider)) {
            value = ModelSelect.migrateGeminiModel(value);
        }
        sp(ctx).edit().putString(key, value).apply();
    }

    // ------------------------------------------- request-shape variant

    /** Remembered GeminiRequest ladder variant that worked for a model. */
    public static int requestVariant(Context ctx, String provider, String model) {
        if (model == null) return GeminiRequest.VARIANT_PREFERRED;
        return GeminiRequest.clampVariant(
                sp(ctx).getInt(variantKey(provider, model),
                        GeminiRequest.VARIANT_PREFERRED));
    }

    public static void setRequestVariant(Context ctx, String provider,
                                         String model, int variant) {
        if (model == null || model.trim().isEmpty()) return;
        sp(ctx).edit().putInt(variantKey(provider, model),
                GeminiRequest.clampVariant(variant)).apply();
    }

    private static String variantKey(String provider, String model) {
        return provider + "_variant_"
                + model.trim().replaceAll("[^A-Za-z0-9._-]", "_");
    }

    // ------------------------------------------------------------- learned

    public static String learnedRaw(Context ctx) {
        String raw = sp(ctx).getString("learned", "");
        return raw == null ? "" : raw;
    }

    public static String learnedLookup(Context ctx, String spoken) {
        return Learned.lookup(learnedRaw(ctx), spoken);
    }

    public static void learn(Context ctx, String spoken, String canonical) {
        sp(ctx).edit().putString("learned",
                Learned.learn(learnedRaw(ctx), spoken, canonical)).apply();
    }

    public static void forgetLearned(Context ctx, String phraseKey) {
        sp(ctx).edit().putString("learned",
                Learned.forget(learnedRaw(ctx), phraseKey)).apply();
    }

    public static void clearLearned(Context ctx) {
        sp(ctx).edit().remove("learned").apply();
    }

    public static boolean pillVisible(Context ctx) {
        return sp(ctx).getBoolean("pill", true);
    }

    public static void setPillVisible(Context ctx, boolean visible) {
        sp(ctx).edit().putBoolean("pill", visible).apply();
    }

    public static int pillX(Context ctx) { return sp(ctx).getInt("pill_x", -1); }
    public static int pillY(Context ctx) { return sp(ctx).getInt("pill_y", -1); }

    public static void setPillPos(Context ctx, int x, int y) {
        sp(ctx).edit().putInt("pill_x", x).putInt("pill_y", y).apply();
    }

    // ------------------------------------------------------- piano player

    public static int pianoLanes(Context ctx) {
        int v = sp(ctx).getInt("piano_lanes", 4);
        return v < 3 || v > 6 ? 4 : v;
    }

    public static void setPianoLanes(Context ctx, int lanes) {
        sp(ctx).edit().putInt("piano_lanes",
                Math.max(3, Math.min(6, lanes))).apply();
    }

    /** Hit line position, percent of screen height (60..95). */
    public static int pianoHitPercent(Context ctx) {
        int v = sp(ctx).getInt("piano_hit", 82);
        return Math.max(60, Math.min(95, v));
    }

    public static void setPianoHitPercent(Context ctx, int percent) {
        sp(ctx).edit().putInt("piano_hit",
                Math.max(60, Math.min(95, percent))).apply();
    }

    public static int pianoSensitivity(Context ctx) {
        int v = sp(ctx).getInt("piano_sens", 55);
        return Math.max(0, Math.min(100, v));
    }

    public static void setPianoSensitivity(Context ctx, int value) {
        sp(ctx).edit().putInt("piano_sens",
                Math.max(0, Math.min(100, value))).apply();
    }

    public static int pianoTapDelayMs(Context ctx) {
        int v = sp(ctx).getInt("piano_delay", 0);
        return Math.max(0, Math.min(200, v));
    }

    public static void setPianoTapDelayMs(Context ctx, int value) {
        sp(ctx).edit().putInt("piano_delay",
                Math.max(0, Math.min(200, value))).apply();
    }

    public static boolean pianoShowLines(Context ctx) {
        return sp(ctx).getBoolean("piano_lines", false);
    }

    public static void setPianoShowLines(Context ctx, boolean value) {
        sp(ctx).edit().putBoolean("piano_lines", value).apply();
    }

    public static PianoEngine.Config pianoConfig(Context ctx) {
        PianoEngine.Config c = new PianoEngine.Config();
        c.lanes = pianoLanes(ctx);
        c.hitLineFrac = pianoHitPercent(ctx) / 100f;
        c.sensitivity = pianoSensitivity(ctx);
        c.tapDelayMs = pianoTapDelayMs(ctx);
        return c;
    }

    // ------------------------------------------------- taught routines

    public static java.util.List<Routines.Routine> routines(Context ctx) {
        return Routines.decode(sp(ctx).getString("routines", ""));
    }

    public static void saveRoutines(Context ctx,
                                    java.util.List<Routines.Routine> routines) {
        sp(ctx).edit().putString("routines", Routines.encode(routines)).apply();
    }

    /** Steps recorded but not yet named (survives leaving the app). */
    public static String pendingRoutineRaw(Context ctx) {
        String raw = sp(ctx).getString("routine_pending", "");
        return raw == null ? "" : raw;
    }

    public static void setPendingRoutineRaw(Context ctx, String raw) {
        if (raw == null || raw.isEmpty()) {
            sp(ctx).edit().remove("routine_pending").apply();
        } else {
            sp(ctx).edit().putString("routine_pending", raw).apply();
        }
    }

    /** Apps opened by «وضع الشغل», comma-separated spoken names. */
    public static String workApps(Context ctx) {
        String v = sp(ctx).getString("work_apps", "واتساب، تيليجرام");
        return v == null ? "" : v;
    }

    public static void setWorkApps(Context ctx, String value) {
        sp(ctx).edit().putString("work_apps",
                value == null ? "" : value.trim()).apply();
    }

    /** Alarm time for «وضع النوم» as "H:MM", empty = no alarm. */
    public static String sleepAlarm(Context ctx) {
        String v = sp(ctx).getString("sleep_alarm", "7:00");
        return v == null ? "" : v;
    }

    public static void setSleepAlarm(Context ctx, String value) {
        sp(ctx).edit().putString("sleep_alarm",
                value == null ? "" : value.trim()).apply();
    }

    // ------------------------------------------------------------- history

    public static void addHistory(Context ctx, String command) {
        if (command == null || command.trim().isEmpty()) return;
        List<String> items = history(ctx);
        items.remove(command.trim());
        items.add(0, command.trim());
        while (items.size() > 20) items.remove(items.size() - 1);
        StringBuilder b = new StringBuilder();
        for (String item : items) {
            if (b.length() > 0) b.append('\n');
            b.append(item.replace('\n', ' '));
        }
        sp(ctx).edit().putString("history", b.toString()).apply();
    }

    public static List<String> history(Context ctx) {
        List<String> items = new ArrayList<>();
        String raw = sp(ctx).getString("history", "");
        if (raw != null && !raw.isEmpty()) {
            for (String line : raw.split("\n")) {
                if (!line.trim().isEmpty()) items.add(line.trim());
            }
        }
        return items;
    }

    public static void clearHistory(Context ctx) {
        sp(ctx).edit().remove("history").apply();
    }

    // ---------------------------------------------------- encrypted API key

    public static boolean hasKey(Context ctx) {
        return hasProviderKey(ctx, PROVIDER_GEMINI);
    }

    public static boolean hasAnyKey(Context ctx) {
        for (String provider : PROVIDERS) {
            if (hasProviderKey(ctx, provider)) return true;
        }
        return false;
    }

    public static boolean hasProviderKey(Context ctx, String provider) {
        String stored = sp(ctx).getString(provider + "_key_enc", "");
        return stored != null && !stored.isEmpty();
    }

    public static boolean saveKey(Context ctx, String plain) {
        return saveProviderKey(ctx, PROVIDER_GEMINI, plain);
    }

    /** Encrypt and store the user's own provider key. Empty clears it. */
    public static boolean saveProviderKey(Context ctx, String provider, String plain) {
        if (plain == null || plain.trim().isEmpty()) {
            sp(ctx).edit().remove(provider + "_key_enc").apply();
            return true;
        }
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, secretKey());
            byte[] iv = cipher.getIV();
            byte[] cipherText = cipher.doFinal(plain.trim().getBytes(StandardCharsets.UTF_8));
            String stored = Base64.encodeToString(iv, Base64.NO_WRAP) + ":"
                    + Base64.encodeToString(cipherText, Base64.NO_WRAP);
            sp(ctx).edit().putString(provider + "_key_enc", stored).apply();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static String loadKey(Context ctx) {
        return loadProviderKey(ctx, PROVIDER_GEMINI);
    }

    /** Decrypt the stored key, or null when absent/unreadable. */
    public static String loadProviderKey(Context ctx, String provider) {
        String stored = sp(ctx).getString(provider + "_key_enc", "");
        if (stored == null || stored.isEmpty()) return null;
        try {
            String[] parts = stored.split(":", 2);
            byte[] iv = Base64.decode(parts[0], Base64.NO_WRAP);
            byte[] cipherText = Base64.decode(parts[1], Base64.NO_WRAP);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), new GCMParameterSpec(128, iv));
            return new String(cipher.doFinal(cipherText), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    private static SecretKey secretKey() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(KEY_ALIAS)) {
            return ((KeyStore.SecretKeyEntry) ks.getEntry(KEY_ALIAS, null)).getSecretKey();
        }
        KeyGenerator gen = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return gen.generateKey();
    }
}

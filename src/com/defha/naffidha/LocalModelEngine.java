package com.defha.naffidha;

import android.content.Context;

import java.io.File;

/**
 * Heavy on-device model engine (llama.cpp, MIT, via our JNI wrapper).
 * Understands Arabic dialects + Fusha fully offline once the user has
 * downloaded a tier by his own button tap — never automatically.
 * No network here at all.
 */
public final class LocalModelEngine {
    private static volatile boolean libLoaded;
    private static volatile String libError = "";

    static {
        try {
            System.loadLibrary("naffidha_local");
            libLoaded = true;
        } catch (Throwable t) {
            libLoaded = false;
            libError = String.valueOf(t);
        }
    }

    public enum Tier {
        FAST("سريع", "Qwen2.5-1.5B-Instruct",
                "qwen2.5-1.5b-instruct-q4_k_m.gguf", 1_117_320_736L,
                "6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e",
                "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf"),
        SMART("أذكى", "Qwen3-4B-Instruct-2507",
                "Qwen3-4B-Instruct-2507-Q4_K_M.gguf", 2_497_281_120L,
                "3605803b982cb64aead44f6c1b2ae36e3acdb41d8e46c8a94c6533bc4c67e597",
                "https://huggingface.co/unsloth/Qwen3-4B-Instruct-2507-GGUF/resolve/main/Qwen3-4B-Instruct-2507-Q4_K_M.gguf");

        public final String label, modelName, fileName, sha256, url;
        public final long sizeBytes;

        Tier(String label, String modelName, String fileName, long sizeBytes,
             String sha256, String url) {
            this.label = label;
            this.modelName = modelName;
            this.fileName = fileName;
            this.sizeBytes = sizeBytes;
            this.sha256 = sha256;
            this.url = url;
        }

        public String sizeLabel() {
            return String.format(java.util.Locale.ROOT,
                    "%.2f GB (%d بايت)", sizeBytes / 1_000_000_000.0, sizeBytes);
        }
    }

    private static final LocalModelEngine INSTANCE = new LocalModelEngine();
    public static LocalModelEngine get() { return INSTANCE; }

    private boolean loaded;
    private String loadedPath = "";

    public static boolean libraryOk() { return libLoaded; }
    public static String libraryError() { return libError; }

    /**
     * Visible model folder in app-specific external storage:
     * Android/data/com.defha.naffidha/files/نماذج — visible in any file
     * manager, no storage permission, and mmap-loadable by path.
     * (Public Download/ via raw File paths is blocked by scoped
     * storage on Android 12, so this is the honest visible home.)
     */
    public static File modelDir(Context ctx) {
        File base = ctx.getExternalFilesDir(null);
        if (base == null) base = ctx.getFilesDir();
        return new File(base, "نماذج");
    }

    public static File modelFile(Context ctx, Tier tier) {
        return new File(modelDir(ctx), tier.fileName);
    }

    public static File partFile(Context ctx, Tier tier) {
        return new File(modelDir(ctx), tier.fileName + ".part");
    }

    /** Ready = exact size on disk (hash verified at download time). */
    public static boolean isReady(Context ctx, Tier tier) {
        File f = modelFile(ctx, tier);
        return f.isFile() && f.length() == tier.sizeBytes;
    }

    /** The downloaded tier to use: SMART if present, else FAST. */
    public static Tier readyTier(Context ctx) {
        if (isReady(ctx, Tier.SMART)) return Tier.SMART;
        if (isReady(ctx, Tier.FAST)) return Tier.FAST;
        return null;
    }

    public synchronized boolean ensureLoaded(Context ctx) {
        Tier tier = readyTier(ctx);
        if (tier == null || !libLoaded) return false;
        File f = modelFile(ctx, tier);
        if (loaded && f.getAbsolutePath().equals(loadedPath)) return true;
        loaded = nativeLoad(f.getAbsolutePath(), 4);
        loadedPath = loaded ? f.getAbsolutePath() : "";
        return loaded;
    }

    public synchronized boolean isLoaded() { return loaded; }

    /**
     * One generation: ChatML system+user, GBNF grammar, greedy.
     * Returns "" on failure/cancel — caller treats it as unknown.
     */
    public synchronized String generate(String systemPrompt, String userText,
                                        String grammar, int maxTokens) {
        if (!loaded || !libLoaded) return "";
        String prompt = "<|im_start|>system\n" + systemPrompt + "<|im_end|>\n"
                + "<|im_start|>user\n" + userText + "<|im_end|>\n"
                + "<|im_start|>assistant\n";
        String out = nativeGenerate(prompt, grammar, maxTokens);
        return out == null ? "" : out.trim();
    }

    /** Intent JSON for a spoken command in any dialect. */
    public String intentJson(String spokenCommand) {
        return generate(LocalPrompt.INTENT_SYSTEM,
                "الأمر: " + spokenCommand, LocalPrompt.INTENT_GRAMMAR, 220);
    }

    public void cancel() {
        if (libLoaded) nativeCancel();
    }

    public synchronized void free() {
        if (libLoaded) nativeFree();
        loaded = false;
        loadedPath = "";
    }

    private native boolean nativeLoad(String path, int threads);
    private native String nativeGenerate(String prompt, String grammar, int maxTokens);
    private native void nativeCancel();
    private native void nativeFree();
}

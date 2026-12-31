// غلاف JNI خاص بـ«نفّذها» فوق llama.cpp (MIT). كُتب لهذا المشروع.
// ملاحظة: تواقيع llama.h تتغير بين الإصدارات؛ تُراجَع مقابل النسخة المثبتة عند البناء.
#include <jni.h>
#include <atomic>
#include <cstring>
#include <string>
#include <vector>
#include "llama.h"

namespace {
llama_model*   g_model = nullptr;
llama_context* g_ctx   = nullptr;
std::atomic<bool> g_cancel{false};
std::string g_prefix;        // cached system-prompt prefix (KV reuse)
int g_prefix_n = 0;

std::string jstr(JNIEnv* env, jstring s) {
    if (!s) return {};
    const char* c = env->GetStringUTFChars(s, nullptr);
    std::string out = c ? c : "";
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
}
}  // namespace

extern "C" {

// تحميل النموذج من مسار ظاهر. ctx صغير عمدًا (2048) لأن المهمة نية قصيرة.
JNIEXPORT jboolean JNICALL
Java_com_defha_naffidha_LocalModelEngine_nativeLoad(JNIEnv* env, jobject, jstring path, jint threads) {
    if (g_ctx)   { llama_free(g_ctx); g_ctx = nullptr; }
    if (g_model) { llama_model_free(g_model); g_model = nullptr; }
    g_prefix.clear(); g_prefix_n = 0;
    llama_log_set([](ggml_log_level, const char*, void*){}, nullptr);
    llama_backend_init();
    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;                       // CPU فقط: Helio G99 بلا مسرّع مضمون
    g_model = llama_model_load_from_file(jstr(env, path).c_str(), mp);
    if (!g_model) return JNI_FALSE;
    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = 2048; cp.n_batch = 2048; // prompt >512 tok: batch must cover it
    cp.n_threads = threads > 0 ? threads : 4;  // نوى الأداء فقط، لا كل النوى
    cp.n_threads_batch = cp.n_threads;
    g_ctx = llama_init_from_model(g_model, cp);
    return g_ctx ? JNI_TRUE : JNI_FALSE;
}

// توليد نية JSON واحدة: برومبت ChatML + grammar GBNF + حرارة 0 (حتمي).
JNIEXPORT jstring JNICALL
Java_com_defha_naffidha_LocalModelEngine_nativeGenerate(
        JNIEnv* env, jobject, jstring prompt, jstring grammar, jint maxTokens) {
    if (!g_ctx || !g_model) return env->NewStringUTF("");
    g_cancel.store(false);
    const llama_vocab* vocab = llama_model_get_vocab(g_model);
    std::string text = jstr(env, prompt);
    std::vector<llama_token> tokens(text.size() + 16);
    int n = llama_tokenize(vocab, text.c_str(), (int)text.size(),
                           tokens.data(), (int)tokens.size(), true, true);
    if (n < 0) { tokens.resize(-n);
        n = llama_tokenize(vocab, text.c_str(), (int)text.size(),
                           tokens.data(), (int)tokens.size(), true, true);
        if (n < 0) return env->NewStringUTF(""); }
    tokens.resize(n);
    // Prefix KV cache: the system prompt (1247 tokens) is decoded once;
    // later commands only decode the user tail. Without this every
    // command re-prefills the whole prompt and takes many seconds.
    const std::string marker = "<|im_start|>user\n";
    size_t mpos = text.find(marker);
    int startTok = 0;
    bool prefixReady = false;
    if (mpos != std::string::npos) {
        std::string prefix = text.substr(0, mpos + marker.size());
        std::vector<llama_token> ptoks(prefix.size() + 16);
        int pn = llama_tokenize(vocab, prefix.c_str(), (int)prefix.size(),
                                ptoks.data(), (int)ptoks.size(), true, true);
        if (pn > 0 && pn < n) {
            bool same = true;
            for (int i = 0; i < pn; i++)
                if (tokens[i] != ptoks[i]) { same = false; break; }
            if (same) {
                if (prefix == g_prefix && g_prefix_n == pn) {
                    llama_memory_seq_rm(llama_get_memory(g_ctx), 0, pn, -1);
                    prefixReady = true;
                } else {
                    llama_memory_clear(llama_get_memory(g_ctx), true);
                    llama_batch pb = llama_batch_get_one(ptoks.data(), pn);
                    if (llama_decode(g_ctx, pb) == 0) {
                        g_prefix = prefix; g_prefix_n = pn;
                        prefixReady = true;
                    } else { g_prefix.clear(); g_prefix_n = 0; }
                }
                if (prefixReady) startTok = pn;
            }
        }
    }
    if (!prefixReady) {
        llama_memory_clear(llama_get_memory(g_ctx), true);
        g_prefix.clear(); g_prefix_n = 0;
    }

    llama_sampler* smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
    std::string gram = jstr(env, grammar);
    if (!gram.empty())
        llama_sampler_chain_add(smpl, llama_sampler_init_grammar(vocab, gram.c_str(), "root"));
    llama_sampler_chain_add(smpl, llama_sampler_init_greedy());

    llama_batch batch = llama_batch_get_one(tokens.data() + startTok, n - startTok);
    std::string out;
    for (int i = 0; i < maxTokens && !g_cancel.load(); i++) {
        if (llama_decode(g_ctx, batch) != 0) break;
        llama_token tok = llama_sampler_sample(smpl, g_ctx, -1);
        if (llama_vocab_is_eog(vocab, tok)) break;
        char buf[256];
        int len = llama_token_to_piece(vocab, tok, buf, sizeof(buf), 0, true);
        if (len > 0) out.append(buf, len);
        batch = llama_batch_get_one(&tok, 1);
    }
    llama_sampler_free(smpl);
    return env->NewStringUTF(out.c_str());
}

JNIEXPORT void JNICALL
Java_com_defha_naffidha_LocalModelEngine_nativeCancel(JNIEnv*, jobject) { g_cancel.store(true); }

JNIEXPORT void JNICALL
Java_com_defha_naffidha_LocalModelEngine_nativeFree(JNIEnv*, jobject) {
    g_cancel.store(true);
    if (g_ctx)   { llama_free(g_ctx); g_ctx = nullptr; }
    if (g_model) { llama_model_free(g_model); g_model = nullptr; }
    g_prefix.clear(); g_prefix_n = 0;
    llama_backend_free();
}

}  // extern "C"

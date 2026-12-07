// Hórus IA — ponte JNI para o stable-diffusion.cpp.
//
// Um contexto (modelo carregado) por vez. A geração roda na thread que chamou
// nativeGenerate; o progresso fica em variáveis atômicas que o Kotlin lê com
// nativeProgress(), então nenhum callback precisa entrar na JVM a partir de
// threads internas do motor.

#include <jni.h>

#include <atomic>
#include <cstdint>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>

#include "stable-diffusion.h"

#ifdef __ANDROID__
#include <android/log.h>
#define HLOG(prio, ...) __android_log_print(prio, "HorusImagem", __VA_ARGS__)
#define HLOG_INFO ANDROID_LOG_INFO
#define HLOG_WARN ANDROID_LOG_WARN
#define HLOG_ERROR ANDROID_LOG_ERROR
#else
#include <cstdio>
#define HLOG(prio, ...) (std::fprintf(stderr, __VA_ARGS__), std::fprintf(stderr, "\n"))
#define HLOG_INFO 0
#define HLOG_WARN 1
#define HLOG_ERROR 2
#endif

namespace {

std::mutex g_err_mutex;
std::string g_last_error;
std::string g_last_log_error;

std::atomic<int64_t> g_done{0};
std::atomic<int64_t> g_total{0};
std::atomic<int> g_stage{0};  // 0 = parado, 1 = carregando, 2 = gerando, 3 = finalizando

void set_error(const std::string& where, sd_status_t status) {
    const char* detail = sd_get_last_error();
    std::string msg = where + " (código " + std::to_string(static_cast<int>(status)) + ")";
    if (detail && *detail) {
        msg += ": ";
        msg += detail;
    }
    std::lock_guard<std::mutex> lock(g_err_mutex);
    if (!g_last_log_error.empty() && (!detail || !*detail)) {
        msg += ": " + g_last_log_error;
    }
    g_last_error = msg;
    HLOG(HLOG_ERROR, "%s", msg.c_str());
}

void set_error_text(const std::string& msg) {
    std::lock_guard<std::mutex> lock(g_err_mutex);
    g_last_error = msg;
    HLOG(HLOG_ERROR, "%s", msg.c_str());
}

void log_cb(enum sd_log_level_t level, const char* text, void*) {
    if (!text) return;
    std::string line(text);
    while (!line.empty() && (line.back() == '\n' || line.back() == '\r')) line.pop_back();
    if (line.empty()) return;
    switch (level) {
        case SD_LOG_ERROR: {
            HLOG(HLOG_ERROR, "%s", line.c_str());
            std::lock_guard<std::mutex> lock(g_err_mutex);
            g_last_log_error = line;
            break;
        }
        case SD_LOG_WARN:
            HLOG(HLOG_WARN, "%s", line.c_str());
            break;
        case SD_LOG_INFO:
            HLOG(HLOG_INFO, "%s", line.c_str());
            break;
        default:
            break;
    }
}

void progress_cb(const sd_generation_progress_t* p, void*) {
    if (!p) return;
    const char* stage = p->stage ? p->stage : "";
    if (std::strcmp(stage, "sampling") == 0) {
        g_stage.store(2);
    } else if (std::strcmp(stage, "loading") == 0) {
        g_stage.store(1);
    } else {
        g_stage.store(3);
    }
    g_done.store(p->completed);
    g_total.store(p->total);
}

std::string to_std(JNIEnv* env, jstring s) {
    if (!s) return {};
    const char* chars = env->GetStringUTFChars(s, nullptr);
    std::string out = chars ? chars : "";
    if (chars) env->ReleaseStringUTFChars(s, chars);
    return out;
}

struct OptGuard {
    sd_opt_t* opt;
    explicit OptGuard(sd_opt_t* o) : opt(o) {}
    ~OptGuard() {
        if (opt) sd_opt_free(opt);
    }
};

bool opt_ok(sd_status_t st, const char* key) {
    if (st == SD_STATUS_OK) return true;
    set_error(std::string("opção inválida ") + key, st);
    return false;
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_druk_imagem_SdNative_nativeCreate(JNIEnv* env, jclass, jstring jModelPath, jstring jVaePath,
                                           jint nThreads) {
    sd_set_log_callback(log_cb, nullptr, false);
    {
        std::lock_guard<std::mutex> lock(g_err_mutex);
        g_last_error.clear();
        g_last_log_error.clear();
    }
    g_stage.store(1);
    g_done.store(0);
    g_total.store(0);

    const std::string model_path = to_std(env, jModelPath);
    const std::string vae_path = to_std(env, jVaePath);

    OptGuard opt(sd_ctx_opt_create());
    if (!opt.opt) {
        set_error_text("sem memória para criar as opções");
        g_stage.store(0);
        return 0;
    }
    if (!opt_ok(sd_opt_set_string(opt.opt, "model_path", model_path.c_str()), "model_path") ||
        !opt_ok(sd_opt_set_int(opt.opt, "n_threads", nThreads > 0 ? nThreads : 4), "n_threads") ||
        !opt_ok(sd_opt_set_bool(opt.opt, "enable_mmap", true), "enable_mmap")) {
        g_stage.store(0);
        return 0;
    }
    if (!vae_path.empty() && !opt_ok(sd_opt_set_string(opt.opt, "vae_path", vae_path.c_str()), "vae_path")) {
        g_stage.store(0);
        return 0;
    }

    sd_ctx_t* ctx = nullptr;
    sd_status_t st = sd_ctx_create(opt.opt, &ctx);
    if (st != SD_STATUS_OK || !ctx) {
        set_error("não consegui abrir o modelo", st);
        g_stage.store(0);
        return 0;
    }
    if (!sd_ctx_supports_image_generation(ctx)) {
        set_error_text("este arquivo não é um modelo de imagem suportado");
        sd_ctx_free(ctx);
        g_stage.store(0);
        return 0;
    }
    sd_ctx_set_progress_callback(ctx, progress_cb, nullptr, nullptr);
    const char* version = sd_get_model_version_name(ctx);
    HLOG(HLOG_INFO, "modelo pronto: %s", version ? version : "?");
    g_stage.store(0);
    return reinterpret_cast<jlong>(ctx);
}

JNIEXPORT jstring JNICALL
Java_com_druk_imagem_SdNative_nativeModelVersion(JNIEnv* env, jclass, jlong handle) {
    auto* ctx = reinterpret_cast<sd_ctx_t*>(handle);
    const char* v = ctx ? sd_get_model_version_name(ctx) : nullptr;
    return env->NewStringUTF(v ? v : "");
}

// Retorna [largura, altura, pixels ARGB...] ou null em caso de erro.
JNIEXPORT jintArray JNICALL
Java_com_druk_imagem_SdNative_nativeGenerate(JNIEnv* env, jclass, jlong handle, jstring jPrompt,
                                             jstring jNegative, jint width, jint height, jint steps,
                                             jfloat cfg, jlong seed, jstring jMethod) {
    auto* ctx = reinterpret_cast<sd_ctx_t*>(handle);
    if (!ctx) {
        set_error_text("nenhum modelo carregado");
        return nullptr;
    }
    {
        std::lock_guard<std::mutex> lock(g_err_mutex);
        g_last_error.clear();
        g_last_log_error.clear();
    }
    sd_cancel_generation(ctx, SD_CANCEL_RESET);
    g_stage.store(2);
    g_done.store(0);
    g_total.store(steps);

    const std::string prompt = to_std(env, jPrompt);
    const std::string negative = to_std(env, jNegative);
    const std::string method = to_std(env, jMethod);

    OptGuard opt(sd_img_gen_opt_create());
    if (!opt.opt) {
        set_error_text("sem memória para criar as opções");
        g_stage.store(0);
        return nullptr;
    }
    bool ok = opt_ok(sd_opt_set_string(opt.opt, "prompt", prompt.c_str()), "prompt") &&
              opt_ok(sd_opt_set_string(opt.opt, "negative_prompt", negative.c_str()), "negative_prompt") &&
              opt_ok(sd_opt_set_int(opt.opt, "width", width), "width") &&
              opt_ok(sd_opt_set_int(opt.opt, "height", height), "height") &&
              opt_ok(sd_opt_set_int(opt.opt, "seed", seed), "seed") &&
              opt_ok(sd_opt_set_int(opt.opt, "sample.steps", steps), "sample.steps") &&
              opt_ok(sd_opt_set_float(opt.opt, "sample.guidance.txt_cfg", cfg), "sample.guidance.txt_cfg");
    if (ok && !method.empty()) {
        ok = opt_ok(sd_opt_set_string(opt.opt, "sample.method", method.c_str()), "sample.method");
    }
    if (ok && (width > 640 || height > 640)) {
        // Decodificar imagens grandes em pedaços gasta bem menos memória.
        ok = opt_ok(sd_opt_set_bool(opt.opt, "vae_tiling.enabled", true), "vae_tiling.enabled");
    }
    if (!ok) {
        g_stage.store(0);
        return nullptr;
    }

    sd_result_t* result = nullptr;
    sd_status_t st = sd_generate_image(ctx, opt.opt, &result);
    if (st != SD_STATUS_OK || !result) {
        if (st == SD_STATUS_CANCELLED) {
            set_error_text("cancelado");
        } else {
            set_error("falha ao gerar a imagem", st);
        }
        if (result) sd_result_free(result);
        g_stage.store(0);
        return nullptr;
    }

    g_stage.store(3);
    const sd_tensor_t* img = sd_result_get_image_count(result) > 0 ? sd_result_get_image(result, 0) : nullptr;
    if (!img || sd_tensor_type(img) != SD_TENSOR_U8 || sd_tensor_rank(img) < 3) {
        set_error_text("o motor não devolveu uma imagem");
        sd_result_free(result);
        g_stage.store(0);
        return nullptr;
    }

    // Layout U8 [C, W, H]: o canal varia mais rápido.
    const int64_t c = sd_tensor_dim(img, 0);
    const int64_t w = sd_tensor_dim(img, 1);
    const int64_t h = sd_tensor_dim(img, 2);
    const auto* px = static_cast<const uint8_t*>(sd_tensor_data(img));
    if (c < 1 || w < 1 || h < 1 || !px || static_cast<size_t>(c * w * h) > sd_tensor_byte_size(img)) {
        set_error_text("imagem com formato inesperado");
        sd_result_free(result);
        g_stage.store(0);
        return nullptr;
    }

    std::vector<jint> out(static_cast<size_t>(2 + w * h));
    out[0] = static_cast<jint>(w);
    out[1] = static_cast<jint>(h);
    for (int64_t i = 0; i < w * h; ++i) {
        const uint8_t* p = px + i * c;
        uint32_t r = p[0];
        uint32_t g = c >= 3 ? p[1] : p[0];
        uint32_t b = c >= 3 ? p[2] : p[0];
        uint32_t a = c >= 4 ? p[3] : 255u;
        out[static_cast<size_t>(2 + i)] = static_cast<jint>((a << 24) | (r << 16) | (g << 8) | b);
    }
    sd_result_free(result);

    jintArray arr = env->NewIntArray(static_cast<jsize>(out.size()));
    if (arr) env->SetIntArrayRegion(arr, 0, static_cast<jsize>(out.size()), out.data());
    g_stage.store(0);
    return arr;
}

// [etapa, feito, total]
JNIEXPORT jlongArray JNICALL
Java_com_druk_imagem_SdNative_nativeProgress(JNIEnv* env, jclass) {
    jlong vals[3] = {g_stage.load(), g_done.load(), g_total.load()};
    jlongArray arr = env->NewLongArray(3);
    if (arr) env->SetLongArrayRegion(arr, 0, 3, vals);
    return arr;
}

JNIEXPORT void JNICALL
Java_com_druk_imagem_SdNative_nativeCancel(JNIEnv*, jclass, jlong handle) {
    auto* ctx = reinterpret_cast<sd_ctx_t*>(handle);
    if (ctx) sd_cancel_generation(ctx, SD_CANCEL_ALL);
}

JNIEXPORT void JNICALL
Java_com_druk_imagem_SdNative_nativeFree(JNIEnv*, jclass, jlong handle) {
    auto* ctx = reinterpret_cast<sd_ctx_t*>(handle);
    if (ctx) sd_ctx_free(ctx);
}

JNIEXPORT jstring JNICALL
Java_com_druk_imagem_SdNative_nativeLastError(JNIEnv* env, jclass) {
    std::lock_guard<std::mutex> lock(g_err_mutex);
    return env->NewStringUTF(g_last_error.c_str());
}

}  // extern "C"

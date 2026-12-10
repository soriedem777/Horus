// Hórus IA — ponte JNI para o stable-diffusion.cpp.
//
// Um contexto (modelo carregado) por vez. A geração roda na thread que chamou;
// progresso e prévia ficam em variáveis protegidas que o Kotlin lê por
// polling (nativeProgress / nativePreview), então nenhum callback entra na
// JVM a partir de threads internas do motor.
//
// As opções vão como pares chave/valor em texto. O tipo de cada chave é
// descoberto na hora: tenta texto, depois inteiro, decimal e sim/não.

#include <jni.h>

#include <algorithm>
#include <atomic>
#include <cerrno>
#include <cstdint>
#include <cstdlib>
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

// 0 parado, 1 carregando, 2 gerando, 3 finalizando, 4 ampliando
std::atomic<int> g_stage{0};
std::atomic<int64_t> g_done{0};
std::atomic<int64_t> g_total{0};
std::atomic<int> g_image_index{0};  // qual imagem do lote está sendo feita (1..n)
std::atomic<int> g_batch{1};

// Roteiro DGL em execução (PhotoMaker), para poder cancelar.
std::atomic<sd_dgl_ctx_t*> g_dgl{nullptr};

std::mutex g_prev_mutex;
std::vector<jint> g_preview;  // [w, h, pixels ARGB...]
std::atomic<int64_t> g_preview_version{0};

void clear_errors() {
    std::lock_guard<std::mutex> lock(g_err_mutex);
    g_last_error.clear();
    g_last_log_error.clear();
}

void set_error(const std::string& where, sd_status_t status) {
    const char* detail = sd_get_last_error();
    std::string msg = where + " (código " + std::to_string(static_cast<int>(status)) + ")";
    std::lock_guard<std::mutex> lock(g_err_mutex);
    if (detail && *detail) {
        msg += ": ";
        msg += detail;
        if (!g_last_log_error.empty() && g_last_log_error.find(detail) == std::string::npos)
            msg += "\nMotivo do motor: " + g_last_log_error;
    } else if (!g_last_log_error.empty()) {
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
            // guarda até 4 linhas de erro: a primeira costuma dizer qual peça falhou
            if (g_last_log_error.empty()) {
                g_last_log_error = line;
            } else if (std::count(g_last_log_error.begin(), g_last_log_error.end(), '\n') < 3) {
                g_last_log_error += "\n" + line;
            }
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

// Converte um tensor U8 [C, W, H, ...] em [w, h, ARGB...].
bool tensor_to_argb(const sd_tensor_t* t, std::vector<jint>& out) {
    if (!t || sd_tensor_type(t) != SD_TENSOR_U8 || sd_tensor_rank(t) < 3) return false;
    const int64_t c = sd_tensor_dim(t, 0);
    const int64_t w = sd_tensor_dim(t, 1);
    const int64_t h = sd_tensor_dim(t, 2);
    const auto* px = static_cast<const uint8_t*>(sd_tensor_data(t));
    if (c < 1 || w < 1 || h < 1 || !px || static_cast<size_t>(c * w * h) > sd_tensor_byte_size(t)) return false;
    out.resize(static_cast<size_t>(2 + w * h));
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
    return true;
}

// ARGB do Kotlin -> tensor U8 [3, W, H].
sd_tensor_t* argb_to_tensor(const jint* px, int w, int h) {
    std::vector<uint8_t> rgb(static_cast<size_t>(w) * h * 3);
    for (int64_t i = 0; i < static_cast<int64_t>(w) * h; ++i) {
        const uint32_t v = static_cast<uint32_t>(px[i]);
        rgb[i * 3 + 0] = static_cast<uint8_t>((v >> 16) & 0xff);
        rgb[i * 3 + 1] = static_cast<uint8_t>((v >> 8) & 0xff);
        rgb[i * 3 + 2] = static_cast<uint8_t>(v & 0xff);
    }
    const int64_t shape[3] = {3, w, h};
    return sd_tensor_create(SD_TENSOR_U8, 3, shape, rgb.data(), rgb.size());
}

void progress_cb(const sd_generation_progress_t* p, void*) {
    if (!p) return;
    const char* stage = p->stage ? p->stage : "";
    if (std::strcmp(stage, "sampling") == 0) {
        g_stage.store(2);
        const auto* s = static_cast<const sd_sampling_progress_t*>(p->stage_data);
        if (s) {
            if (s->sample_pass > 0) g_image_index.store(s->sample_pass);
            if (s->denoised.frame_count > 0 && s->denoised.frames && s->denoised.frames[0]) {
                std::vector<jint> prev;
                if (tensor_to_argb(s->denoised.frames[0], prev)) {
                    std::lock_guard<std::mutex> lock(g_prev_mutex);
                    g_preview.swap(prev);
                    g_preview_version.fetch_add(1);
                }
            }
        }
    } else if (std::strcmp(stage, "loading") == 0) {
        g_stage.store(1);
    } else if (g_stage.load() != 4) {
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

std::vector<std::string> to_vec(JNIEnv* env, jobjectArray arr) {
    std::vector<std::string> out;
    if (!arr) return out;
    const jsize n = env->GetArrayLength(arr);
    out.reserve(static_cast<size_t>(n));
    for (jsize i = 0; i < n; ++i) {
        auto s = static_cast<jstring>(env->GetObjectArrayElement(arr, i));
        out.push_back(to_std(env, s));
        if (s) env->DeleteLocalRef(s);
    }
    return out;
}

struct OptGuard {
    sd_opt_t* opt;
    explicit OptGuard(sd_opt_t* o) : opt(o) {}
    ~OptGuard() {
        if (opt) sd_opt_free(opt);
    }
};

// Aplica uma opção descobrindo o tipo: texto, inteiro, decimal, sim/não.
bool set_auto(sd_opt_t* opt, const std::string& key, const std::string& value) {
    sd_status_t st = sd_opt_set_string(opt, key.c_str(), value.c_str());
    if (st == SD_STATUS_TYPE_MISMATCH) {
        if (value == "true" || value == "false") {
            st = sd_opt_set_bool(opt, key.c_str(), value == "true");
        } else {
            errno = 0;
            char* end = nullptr;
            long long iv = std::strtoll(value.c_str(), &end, 10);
            if (errno == 0 && end && *end == '\0' && !value.empty()) {
                st = sd_opt_set_int(opt, key.c_str(), iv);
                if (st == SD_STATUS_TYPE_MISMATCH) st = sd_opt_set_float(opt, key.c_str(), static_cast<double>(iv));
            } else {
                double dv = std::strtod(value.c_str(), &end);
                if (end && *end == '\0' && !value.empty()) st = sd_opt_set_float(opt, key.c_str(), dv);
            }
        }
    }
    if (st != SD_STATUS_OK) {
        set_error("opção recusada '" + key + "' = '" + value + "'", st);
        return false;
    }
    return true;
}

bool apply_pairs(sd_opt_t* opt, const std::vector<std::string>& keys, const std::vector<std::string>& values) {
    if (keys.size() != values.size()) {
        set_error_text("lista de opções com tamanho errado");
        return false;
    }
    for (size_t i = 0; i < keys.size(); ++i) {
        if (keys[i].empty()) continue;
        if (!set_auto(opt, keys[i], values[i])) return false;
    }
    return true;
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_druk_imagem_SdNative_nativeCreate(JNIEnv* env, jclass, jobjectArray jKeys, jobjectArray jValues) {
    sd_set_log_callback(log_cb, nullptr, false);
    clear_errors();
    g_stage.store(1);
    g_done.store(0);
    g_total.store(0);

    OptGuard opt(sd_ctx_opt_create());
    if (!opt.opt) {
        set_error_text("sem memória para criar as opções");
        g_stage.store(0);
        return 0;
    }
    if (!apply_pairs(opt.opt, to_vec(env, jKeys), to_vec(env, jValues))) {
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
    // Não checa sd_ctx_supports_image_generation aqui: o motor só lê o
    // arquivo de verdade na primeira geração, então antes disso ele ainda
    // não sabe o tipo do modelo e responderia "não" para qualquer arquivo.
    // Se o arquivo não servir, o erro aparece na hora de gerar.
    sd_progress_options_t popts{};
    popts.console_progress = false;
    popts.preview.mode = "proj";
    popts.preview.interval = 2;
    popts.preview.denoised = true;
    popts.preview.noisy = false;
    if (sd_ctx_set_progress_callback(ctx, progress_cb, nullptr, &popts) != SD_STATUS_OK) {
        // Sem prévia, mas com progresso.
        sd_ctx_set_progress_callback(ctx, progress_cb, nullptr, nullptr);
    }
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

// Retorna [n, w1, h1, pixels1..., w2, h2, pixels2...] ou null em caso de erro.
JNIEXPORT jintArray JNICALL
Java_com_druk_imagem_SdNative_nativeGenerate(JNIEnv* env, jclass, jlong handle, jobjectArray jKeys,
                                             jobjectArray jValues, jobjectArray jLoraPaths,
                                             jfloatArray jLoraMults, jintArray jInitPixels, jint initW,
                                             jint initH, jintArray jRefs) {
    auto* ctx = reinterpret_cast<sd_ctx_t*>(handle);
    if (!ctx) {
        set_error_text("nenhum modelo carregado");
        return nullptr;
    }
    clear_errors();
    sd_cancel_generation(ctx, SD_CANCEL_RESET);
    {
        std::lock_guard<std::mutex> lock(g_prev_mutex);
        g_preview.clear();
    }
    g_stage.store(1);
    g_done.store(0);
    g_total.store(0);
    g_image_index.store(1);

    OptGuard opt(sd_img_gen_opt_create());
    if (!opt.opt) {
        set_error_text("sem memória para criar as opções");
        g_stage.store(0);
        return nullptr;
    }
    const auto keys = to_vec(env, jKeys);
    const auto values = to_vec(env, jValues);
    if (!apply_pairs(opt.opt, keys, values)) {
        g_stage.store(0);
        return nullptr;
    }
    int batch = 1;
    for (size_t i = 0; i < keys.size() && i < values.size(); ++i) {
        if (keys[i] == "batch_count") batch = std::max(1, std::atoi(values[i].c_str()));
    }
    g_batch.store(batch);

    // LoRAs
    const auto lora_paths = to_vec(env, jLoraPaths);
    if (!lora_paths.empty()) {
        std::vector<float> mults(lora_paths.size(), 1.0f);
        if (jLoraMults) {
            const jsize n = env->GetArrayLength(jLoraMults);
            std::vector<jfloat> tmp(static_cast<size_t>(n));
            env->GetFloatArrayRegion(jLoraMults, 0, n, tmp.data());
            for (size_t i = 0; i < mults.size() && i < tmp.size(); ++i) mults[i] = tmp[i];
        }
        std::vector<sd_lora_t> loras(lora_paths.size());
        for (size_t i = 0; i < lora_paths.size(); ++i) {
            loras[i].is_high_noise = false;
            loras[i].multiplier = mults[i];
            loras[i].path = lora_paths[i].c_str();
        }
        sd_status_t st = sd_opt_set_loras(opt.opt, "loras", loras.data(), loras.size());
        if (st != SD_STATUS_OK) {
            set_error("não consegui usar a LoRA", st);
            g_stage.store(0);
            return nullptr;
        }
    }

    // Foto de partida (imagem a partir de imagem)
    if (jInitPixels && initW > 0 && initH > 0) {
        const jsize n = env->GetArrayLength(jInitPixels);
        if (n < initW * initH) {
            set_error_text("foto de partida incompleta");
            g_stage.store(0);
            return nullptr;
        }
        jint* px = env->GetIntArrayElements(jInitPixels, nullptr);
        sd_tensor_t* t = argb_to_tensor(px, initW, initH);
        env->ReleaseIntArrayElements(jInitPixels, px, JNI_ABORT);
        if (!t) {
            set_error_text("sem memória para a foto de partida");
            g_stage.store(0);
            return nullptr;
        }
        sd_status_t st = sd_opt_set_tensor(opt.opt, "init_image", t);
        sd_tensor_free(t);
        if (st != SD_STATUS_OK) {
            set_error("não consegui usar a foto de partida", st);
            g_stage.store(0);
            return nullptr;
        }
    }

    // Fotos de referência (modelos de edição: FLUX.2, Qwen Image Edit, Kontext).
    // Formato: [n, w1, h1, pixels1..., w2, h2, pixels2...]
    if (jRefs) {
        const jsize total = env->GetArrayLength(jRefs);
        if (total > 1) {
            jint* buf = env->GetIntArrayElements(jRefs, nullptr);
            const int n = buf[0];
            std::vector<sd_tensor_t*> tensores;
            size_t pos = 1;
            bool ok = n > 0;
            for (int i = 0; ok && i < n; ++i) {
                if (pos + 2 > static_cast<size_t>(total)) { ok = false; break; }
                const int w = buf[pos], h = buf[pos + 1];
                if (w <= 0 || h <= 0 || pos + 2 + static_cast<size_t>(w) * h > static_cast<size_t>(total)) { ok = false; break; }
                sd_tensor_t* t = argb_to_tensor(buf + pos + 2, w, h);
                if (!t) { ok = false; break; }
                tensores.push_back(t);
                pos += 2 + static_cast<size_t>(w) * h;
            }
            env->ReleaseIntArrayElements(jRefs, buf, JNI_ABORT);
            sd_status_t rst = SD_STATUS_INVALID_ARGUMENT;
            if (ok) rst = sd_opt_set_tensors(opt.opt, "ref_images", tensores.data(), tensores.size());
            for (auto* t : tensores) sd_tensor_free(t);
            if (!ok) {
                set_error_text("fotos de referência inválidas");
                g_stage.store(0);
                return nullptr;
            }
            if (rst != SD_STATUS_OK) {
                set_error("não consegui usar as fotos de referência", rst);
                g_stage.store(0);
                return nullptr;
            }
        }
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
    const size_t count = sd_result_get_image_count(result);
    std::vector<jint> out;
    out.push_back(0);
    int ok_count = 0;
    std::vector<jint> one;
    for (size_t i = 0; i < count; ++i) {
        if (tensor_to_argb(sd_result_get_image(result, i), one)) {
            out.insert(out.end(), one.begin(), one.end());
            ++ok_count;
        }
    }
    sd_result_free(result);
    if (ok_count == 0) {
        set_error_text("o motor não devolveu nenhuma imagem (cancelado?)");
        g_stage.store(0);
        return nullptr;
    }
    out[0] = ok_count;

    jintArray arr = env->NewIntArray(static_cast<jsize>(out.size()));
    if (arr) env->SetIntArrayRegion(arr, 0, static_cast<jsize>(out.size()), out.data());
    g_stage.store(0);
    return arr;
}

// Amplia uma imagem com um modelo ESRGAN. Retorna [w, h, pixels...] ou null.
JNIEXPORT jintArray JNICALL
Java_com_druk_imagem_SdNative_nativeUpscale(JNIEnv* env, jclass, jobjectArray jKeys, jobjectArray jValues,
                                            jintArray jPixels, jint w, jint h) {
    sd_set_log_callback(log_cb, nullptr, false);
    clear_errors();
    g_stage.store(4);
    g_done.store(0);
    g_total.store(0);

    OptGuard uopt(sd_upscaler_opt_create());
    if (!uopt.opt || !apply_pairs(uopt.opt, to_vec(env, jKeys), to_vec(env, jValues))) {
        if (!uopt.opt) set_error_text("sem memória para criar as opções");
        g_stage.store(0);
        return nullptr;
    }
    sd_upscaler_t* up = nullptr;
    sd_status_t st = sd_upscaler_create(uopt.opt, &up);
    if (st != SD_STATUS_OK || !up) {
        set_error("não consegui abrir o modelo ampliador", st);
        g_stage.store(0);
        return nullptr;
    }
    sd_upscaler_set_progress_callback(up, progress_cb, nullptr, nullptr);

    const jsize n = env->GetArrayLength(jPixels);
    if (w <= 0 || h <= 0 || n < w * h) {
        set_error_text("imagem inválida para ampliar");
        sd_upscaler_free(up);
        g_stage.store(0);
        return nullptr;
    }
    jint* px = env->GetIntArrayElements(jPixels, nullptr);
    sd_tensor_t* t = argb_to_tensor(px, w, h);
    env->ReleaseIntArrayElements(jPixels, px, JNI_ABORT);

    OptGuard opt(sd_upscale_opt_create());
    jintArray arr = nullptr;
    if (!t || !opt.opt) {
        set_error_text("sem memória para ampliar");
    } else if ((st = sd_opt_set_tensor(opt.opt, "image", t)) != SD_STATUS_OK) {
        set_error("não consegui preparar a imagem", st);
    } else {
        sd_result_t* result = nullptr;
        st = sd_upscale(up, opt.opt, &result);
        std::vector<jint> out;
        if (st != SD_STATUS_OK || !result) {
            set_error("falha ao ampliar", st);
        } else if (sd_result_get_image_count(result) < 1 || !tensor_to_argb(sd_result_get_image(result, 0), out)) {
            set_error_text("o ampliador não devolveu imagem");
        } else {
            arr = env->NewIntArray(static_cast<jsize>(out.size()));
            if (arr) env->SetIntArrayRegion(arr, 0, static_cast<jsize>(out.size()), out.data());
        }
        if (result) sd_result_free(result);
    }
    if (t) sd_tensor_free(t);
    sd_upscaler_free(up);
    g_stage.store(0);
    return arr;
}

JNIEXPORT jint JNICALL
Java_com_druk_imagem_SdNative_nativeProbeUpscaler(JNIEnv* env, jclass, jstring jPath) {
    const std::string path = to_std(env, jPath);
    return sd_upscaler_probe_scale(path.c_str());
}

// [etapa, feito, total, imagem atual, lote, versão da prévia]
JNIEXPORT jlongArray JNICALL
Java_com_druk_imagem_SdNative_nativeProgress(JNIEnv* env, jclass) {
    jlong vals[6] = {g_stage.load(), g_done.load(), g_total.load(), g_image_index.load(), g_batch.load(),
                     g_preview_version.load()};
    jlongArray arr = env->NewLongArray(6);
    if (arr) env->SetLongArrayRegion(arr, 0, 6, vals);
    return arr;
}

// Última prévia [w, h, pixels...] ou null.
JNIEXPORT jintArray JNICALL
Java_com_druk_imagem_SdNative_nativePreview(JNIEnv* env, jclass) {
    std::lock_guard<std::mutex> lock(g_prev_mutex);
    if (g_preview.size() < 3) return nullptr;
    jintArray arr = env->NewIntArray(static_cast<jsize>(g_preview.size()));
    if (arr) env->SetIntArrayRegion(arr, 0, static_cast<jsize>(g_preview.size()), g_preview.data());
    return arr;
}

// Roda um roteiro DGL (usado pelo PhotoMaker: manter o rosto com modelos SDXL).
// As entradas são textos com nome (os parâmetros de fn main). O roteiro
// devolve { image = ... }. Retorna [1, w, h, pixels...] ou null.
JNIEXPORT jintArray JNICALL
Java_com_druk_imagem_SdNative_nativeDgl(JNIEnv* env, jclass, jstring jScript, jobjectArray jNames,
                                        jobjectArray jValues, jint nThreads) {
    sd_set_log_callback(log_cb, nullptr, false);
    clear_errors();
    g_stage.store(1);
    g_done.store(0);
    g_total.store(0);
    g_image_index.store(1);
    g_batch.store(1);

    const std::string script = to_std(env, jScript);
    const std::vector<std::string> names = to_vec(env, jNames);
    const std::vector<std::string> values = to_vec(env, jValues);
    if (names.size() != values.size()) {
        set_error_text("lista de entradas com tamanho errado");
        g_stage.store(0);
        return nullptr;
    }

    // "once": solta os modelos no fim de cada execução (devolve a memória).
    sd_dgl_ctx_t* dgl = sd_dgl_ctx_create_once();
    if (!dgl) {
        set_error_text("não consegui criar o contexto do PhotoMaker");
        g_stage.store(0);
        return nullptr;
    }
    if (nThreads > 0) sd_dgl_ctx_set(dgl, "n_threads", std::to_string(nThreads).c_str());
    sd_progress_options_t popts{};
    popts.console_progress = false;
    if (sd_dgl_ctx_set_progress_callback(dgl, progress_cb, nullptr, &popts) != SD_STATUS_OK) {
        sd_dgl_ctx_set_progress_callback(dgl, progress_cb, nullptr, nullptr);
    }

    std::vector<sd_dgl_input_t> inputs(names.size());
    for (size_t i = 0; i < names.size(); ++i) {
        inputs[i].name = names[i].c_str();
        inputs[i].kind = SD_DGL_INPUT_STRING;
        inputs[i].value.string = values[i].c_str();
    }

    g_dgl.store(dgl);
    sd_dgl_result_t* result = nullptr;
    sd_status_t st = sd_dgl_run(dgl, script.c_str(), inputs.empty() ? nullptr : inputs.data(), inputs.size(), &result);
    g_dgl.store(nullptr);

    if (st != SD_STATUS_OK || !result) {
        if (st == SD_STATUS_CANCELLED) {
            set_error_text("cancelado");
        } else {
            set_error("falha no PhotoMaker", st);
        }
        if (result) sd_dgl_result_free(result);
        sd_dgl_ctx_free(dgl);
        g_stage.store(0);
        return nullptr;
    }

    g_stage.store(3);
    std::vector<jint> one;
    const bool ok = tensor_to_argb(sd_dgl_result_tensor(result, "image"), one);
    sd_dgl_result_free(result);
    sd_dgl_ctx_free(dgl);
    if (!ok) {
        set_error_text("o PhotoMaker não devolveu a imagem");
        g_stage.store(0);
        return nullptr;
    }
    std::vector<jint> out;
    out.reserve(one.size() + 1);
    out.push_back(1);
    out.insert(out.end(), one.begin(), one.end());
    jintArray arr = env->NewIntArray(static_cast<jsize>(out.size()));
    if (arr) env->SetIntArrayRegion(arr, 0, static_cast<jsize>(out.size()), out.data());
    g_stage.store(0);
    return arr;
}

JNIEXPORT void JNICALL
Java_com_druk_imagem_SdNative_nativeCancelDgl(JNIEnv*, jclass) {
    sd_dgl_ctx_t* dgl = g_dgl.load();
    if (dgl) sd_dgl_ctx_cancel(dgl);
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

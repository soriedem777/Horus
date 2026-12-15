// Hórus IA — escolha do driver da placa de vídeo (GPU) para o motor de imagem.
//
// O que tem aqui:
//  1. As funções horus_vk* que o ggml-vulkan chama no lugar das funções do
//     Vulkan (veja horus_vk_redirect.h). Elas usam a biblioteca Vulkan que o
//     Hórus abriu: a do sistema, ou um driver customizado (Turnip da Mesa ou
//     um driver Qualcomm mais novo) carregado pelo libadrenotools, sem root.
//  2. Ponte JNI para o Kotlin: escolher o driver, ler as informações da GPU,
//     ligar o "turbo" e medir a velocidade (com conferência do resultado,
//     porque driver experimental às vezes é rápido mas calcula errado).
//
// Regra importante: o driver só pode ser escolhido ANTES do primeiro uso do
// Vulkan no processo. Para trocar, o processo do motor é reiniciado (o Kotlin
// cuida disso).

#include <jni.h>

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <exception>
#include <mutex>
#include <random>
#include <string>
#include <vector>

#include "ggml.h"
#include "ggml-alloc.h"
#include "ggml-backend.h"
#include "ggml-cpu.h"

#ifdef HORUS_COM_VULKAN
#include <dlfcn.h>
#define VK_NO_PROTOTYPES
#include <vulkan/vulkan.h>
#include "ggml-vulkan.h"
#if defined(__ANDROID__) && defined(__aarch64__)
#define HORUS_COM_ADRENOTOOLS 1
#include <adrenotools/driver.h>
#endif
#endif

#ifdef __ANDROID__
#include <android/log.h>
#define GLOG(...) __android_log_print(ANDROID_LOG_INFO, "HorusGpu", __VA_ARGS__)
#else
#include <cstdio>
#define GLOG(...) (std::fprintf(stderr, __VA_ARGS__), std::fprintf(stderr, "\n"))
#endif

namespace {

std::mutex g_mx;
std::string g_erro;

void set_erro(const std::string& e) {
    g_erro = e;
    GLOG("%s", e.c_str());
}

#ifdef HORUS_COM_VULKAN

void* g_lib = nullptr;   // libvulkan aberta (do sistema ou do adrenotools)
std::string g_spec;      // "" = sistema; senão pasta + nome do driver
bool g_custom = false;

PFN_vkGetInstanceProcAddr g_gipa = nullptr;
PFN_vkGetDeviceProcAddr g_gdpa = nullptr;
PFN_vkGetPhysicalDeviceFeatures2 g_feat2 = nullptr;
PFN_vkCmdCopyBuffer g_copia = nullptr;

void resolver() {
    g_gipa = reinterpret_cast<PFN_vkGetInstanceProcAddr>(dlsym(g_lib, "vkGetInstanceProcAddr"));
    g_gdpa = reinterpret_cast<PFN_vkGetDeviceProcAddr>(dlsym(g_lib, "vkGetDeviceProcAddr"));
    g_feat2 = reinterpret_cast<PFN_vkGetPhysicalDeviceFeatures2>(dlsym(g_lib, "vkGetPhysicalDeviceFeatures2"));
    g_copia = reinterpret_cast<PFN_vkCmdCopyBuffer>(dlsym(g_lib, "vkCmdCopyBuffer"));
}

bool abrir_sistema() {
    g_lib = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
    if (!g_lib) g_lib = dlopen("libvulkan.so.1", RTLD_NOW | RTLD_LOCAL);
    if (!g_lib) {
        set_erro(std::string("não achei o Vulkan do sistema: ") + (dlerror() ? dlerror() : "?"));
        return false;
    }
    g_custom = false;
    g_spec.clear();
    resolver();
    return g_gipa != nullptr;
}

// Garante uma biblioteca aberta (se ninguém escolheu, usa a do sistema).
void garantir() {
    if (g_lib) return;
    std::lock_guard<std::mutex> lock(g_mx);
    if (!g_lib) abrir_sistema();
}

std::string com_barra(std::string s) {
    if (!s.empty() && s.back() != '/') s += '/';
    return s;
}

// Abre o Vulkan com o driver pedido. pasta vazia = sistema.
// Retorna "" se deu certo, "reiniciar" se já havia outro driver em uso,
// ou a mensagem de erro.
std::string definir_driver(const std::string& hook_dir, const std::string& pasta, const std::string& nome,
                           const std::string& redirecionar, const std::string& tmp) {
    std::lock_guard<std::mutex> lock(g_mx);
    const std::string spec = pasta.empty() ? std::string() : com_barra(pasta) + nome;
    if (g_lib) return spec == g_spec ? std::string() : std::string("reiniciar");
    if (pasta.empty()) return abrir_sistema() ? std::string() : g_erro;
#ifdef HORUS_COM_ADRENOTOOLS
    int flags = ADRENOTOOLS_DRIVER_CUSTOM;
    if (!redirecionar.empty()) flags |= ADRENOTOOLS_DRIVER_FILE_REDIRECT;
    const std::string pasta_b = com_barra(pasta);
    const std::string redir_b = com_barra(redirecionar);
    const std::string hook_b = com_barra(hook_dir);
    void* h = adrenotools_open_libvulkan(RTLD_NOW, flags, tmp.empty() ? nullptr : tmp.c_str(), hook_b.c_str(),
                                         pasta_b.c_str(), nome.c_str(),
                                         redirecionar.empty() ? nullptr : redir_b.c_str(), nullptr);
    if (!h) {
        set_erro("o driver " + nome + " não abriu (arquivo incompatível com este celular?)");
        return g_erro;
    }
    g_lib = h;
    g_custom = true;
    g_spec = spec;
    resolver();
    if (!g_gipa) {
        set_erro("o driver abriu, mas não tem a função de entrada do Vulkan");
        return g_erro;
    }
    GLOG("driver customizado carregado: %s", spec.c_str());
    return {};
#else
    (void)hook_dir; (void)nome; (void)redirecionar; (void)tmp;
    set_erro("driver customizado só funciona em celular ARM 64 com Android");
    return g_erro;
#endif
}

const char* nome_driver_id(VkDriverId id) {
    switch (id) {
        case VK_DRIVER_ID_QUALCOMM_PROPRIETARY: return "Qualcomm (original)";
        case VK_DRIVER_ID_MESA_TURNIP: return "Turnip (Mesa)";
        case VK_DRIVER_ID_ARM_PROPRIETARY: return "ARM Mali (original)";
        case VK_DRIVER_ID_IMAGINATION_PROPRIETARY: return "PowerVR (original)";
        case VK_DRIVER_ID_SAMSUNG_PROPRIETARY: return "Samsung Xclipse (original)";
        case VK_DRIVER_ID_MESA_PANVK: return "PanVK (Mesa)";
        case VK_DRIVER_ID_MESA_LLVMPIPE: return "Lavapipe (processador)";
        default: return "outro";
    }
}

// Lê nome da GPU, driver e recursos, usando a biblioteca escolhida.
std::string info_gpu() {
    garantir();
    if (!g_gipa) return "erro=Vulkan indisponível\n";
    auto criar = reinterpret_cast<PFN_vkCreateInstance>(g_gipa(nullptr, "vkCreateInstance"));
    auto versao_inst = reinterpret_cast<PFN_vkEnumerateInstanceVersion>(g_gipa(nullptr, "vkEnumerateInstanceVersion"));
    if (!criar) return "erro=sem vkCreateInstance\n";
    uint32_t api = VK_API_VERSION_1_0;
    if (versao_inst) versao_inst(&api);
    VkApplicationInfo app{VK_STRUCTURE_TYPE_APPLICATION_INFO};
    app.pApplicationName = "Horus";
    app.apiVersion = api >= VK_API_VERSION_1_2 ? VK_API_VERSION_1_2 : api;
    VkInstanceCreateInfo ci{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
    ci.pApplicationInfo = &app;
    VkInstance inst = VK_NULL_HANDLE;
    VkResult r = criar(&ci, nullptr, &inst);
    if (r != VK_SUCCESS) return "erro=vkCreateInstance falhou (" + std::to_string(r) + ")\n";

    auto destruir = reinterpret_cast<PFN_vkDestroyInstance>(g_gipa(inst, "vkDestroyInstance"));
    auto enumerar = reinterpret_cast<PFN_vkEnumeratePhysicalDevices>(g_gipa(inst, "vkEnumeratePhysicalDevices"));
    auto props1 = reinterpret_cast<PFN_vkGetPhysicalDeviceProperties>(g_gipa(inst, "vkGetPhysicalDeviceProperties"));
    auto props2 = reinterpret_cast<PFN_vkGetPhysicalDeviceProperties2>(g_gipa(inst, "vkGetPhysicalDeviceProperties2"));
    auto feats2 = reinterpret_cast<PFN_vkGetPhysicalDeviceFeatures2>(g_gipa(inst, "vkGetPhysicalDeviceFeatures2"));
    auto mem = reinterpret_cast<PFN_vkGetPhysicalDeviceMemoryProperties>(g_gipa(inst, "vkGetPhysicalDeviceMemoryProperties"));

    std::string out;
    uint32_t n = 0;
    if (enumerar) enumerar(inst, &n, nullptr);
    if (n == 0) {
        out = "erro=nenhuma placa de vídeo encontrada com este driver\n";
    } else {
        std::vector<VkPhysicalDevice> devs(n);
        enumerar(inst, &n, devs.data());
        VkPhysicalDevice d = devs[0];
        VkPhysicalDeviceProperties p{};
        if (props1) props1(d, &p);
        out += "gpu=" + std::string(p.deviceName) + "\n";
        out += "api=" + std::to_string(VK_API_VERSION_MAJOR(p.apiVersion)) + "." +
               std::to_string(VK_API_VERSION_MINOR(p.apiVersion)) + "." +
               std::to_string(VK_API_VERSION_PATCH(p.apiVersion)) + "\n";
        out += "vendor=" + std::to_string(p.vendorID) + "\n";
        out += "device=" + std::to_string(p.deviceID) + "\n";
        if (props2 && p.apiVersion >= VK_API_VERSION_1_2) {
            VkPhysicalDeviceDriverProperties dp{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DRIVER_PROPERTIES};
            VkPhysicalDeviceSubgroupProperties sg{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SUBGROUP_PROPERTIES};
            dp.pNext = &sg;
            VkPhysicalDeviceProperties2 p2{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2};
            p2.pNext = &dp;
            props2(d, &p2);
            out += "driver=" + std::string(dp.driverName) + "\n";
            out += "driver_info=" + std::string(dp.driverInfo) + "\n";
            out += "driver_tipo=" + std::string(nome_driver_id(dp.driverID)) + "\n";
            out += "subgrupo=" + std::to_string(sg.subgroupSize) + "\n";
        }
        if (feats2 && p.apiVersion >= VK_API_VERSION_1_2) {
            VkPhysicalDeviceVulkan12Features f12{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES};
            VkPhysicalDeviceFeatures2 f2{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2};
            f2.pNext = &f12;
            feats2(d, &f2);
            out += std::string("fp16=") + (f12.shaderFloat16 ? "1" : "0") + "\n";
        }
        if (mem) {
            VkPhysicalDeviceMemoryProperties mp{};
            mem(d, &mp);
            uint64_t maior = 0;
            for (uint32_t i = 0; i < mp.memoryHeapCount; ++i)
                if (mp.memoryHeaps[i].size > maior) maior = mp.memoryHeaps[i].size;
            out += "memoria_mb=" + std::to_string(maior / (1024 * 1024)) + "\n";
        }
    }
    out += std::string("customizado=") + (g_custom ? "1" : "0") + "\n";
    if (destruir) destruir(inst, nullptr);
    return out;
}

#endif  // HORUS_COM_VULKAN

// ---------- teste de velocidade ----------

struct Medida {
    bool ok = false;
    double ms = 0;
    std::vector<float> saida;
};

// mul_mat (f16 x f32) seguido de softmax e silu: as mesmas contas que
// dominam o stable diffusion (convolução vira multiplicação de matrizes).
Medida medir(ggml_backend_t be, int n, const std::vector<float>& A, const std::vector<float>& B, int repeticoes,
             bool guardar) {
    Medida m;
    ggml_init_params ip{};
    ip.mem_size = ggml_tensor_overhead() * 16 + ggml_graph_overhead();
    ip.mem_buffer = nullptr;
    ip.no_alloc = true;
    ggml_context* ctx = ggml_init(ip);
    if (!ctx) {
        set_erro("sem memória para o teste");
        return m;
    }
    ggml_tensor* a = ggml_new_tensor_2d(ctx, GGML_TYPE_F16, n, n);
    ggml_tensor* b = ggml_new_tensor_2d(ctx, GGML_TYPE_F32, n, n);
    ggml_tensor* c = ggml_mul_mat(ctx, a, b);
    ggml_tensor* e = ggml_silu(ctx, ggml_soft_max(ctx, c));
    ggml_cgraph* gf = ggml_new_graph(ctx);
    ggml_build_forward_expand(gf, e);
    ggml_backend_buffer_t buf = ggml_backend_alloc_ctx_tensors(ctx, be);
    if (!buf) {
        set_erro("não consegui reservar memória na placa para o teste");
        ggml_free(ctx);
        return m;
    }
    std::vector<ggml_fp16_t> a16(A.size());
    ggml_fp32_to_fp16_row(A.data(), a16.data(), static_cast<int64_t>(A.size()));
    ggml_backend_tensor_set(a, a16.data(), 0, a16.size() * sizeof(ggml_fp16_t));
    ggml_backend_tensor_set(b, B.data(), 0, B.size() * sizeof(float));

    // Aquecimento (compila os shaders, sobe o clock).
    bool tudo_ok = ggml_backend_graph_compute(be, gf) == GGML_STATUS_SUCCESS;
    const auto t0 = std::chrono::steady_clock::now();
    for (int i = 0; tudo_ok && i < repeticoes; ++i)
        tudo_ok = ggml_backend_graph_compute(be, gf) == GGML_STATUS_SUCCESS;
    ggml_backend_synchronize(be);
    const auto t1 = std::chrono::steady_clock::now();
    if (tudo_ok) {
        m.ms = std::chrono::duration<double, std::milli>(t1 - t0).count() / std::max(1, repeticoes);
        if (guardar) {
            m.saida.resize(static_cast<size_t>(n) * n);
            ggml_backend_tensor_get(e, m.saida.data(), 0, m.saida.size() * sizeof(float));
        }
        m.ok = true;
    } else {
        set_erro("a placa recusou o cálculo de teste");
    }
    ggml_backend_buffer_free(buf);
    ggml_free(ctx);
    return m;
}

void dados(int n, uint32_t semente, std::vector<float>& v) {
    std::mt19937 rng(semente);
    std::uniform_real_distribution<float> dist(-0.1f, 0.1f);
    v.resize(static_cast<size_t>(n) * n);
    for (auto& x : v) x = dist(rng);
}

ggml_backend_t abrir_backend(const std::string& qual, int threads) {
    if (qual == "cpu") {
        ggml_backend_t be = ggml_backend_cpu_init();
        if (be && threads > 0) ggml_backend_cpu_set_n_threads(be, threads);
        return be;
    }
#ifdef HORUS_COM_VULKAN
    garantir();
    if (ggml_backend_vk_get_device_count() < 1) {
        set_erro("o Vulkan não achou placa de vídeo com este driver");
        return nullptr;
    }
    return ggml_backend_vk_init(0);
#else
    set_erro("este Hórus foi compilado sem placa de vídeo");
    return nullptr;
#endif
}

std::string to_std(JNIEnv* env, jstring s) {
    if (!s) return {};
    const char* c = env->GetStringUTFChars(s, nullptr);
    std::string out = c ? c : "";
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
}

}  // namespace

// ---------- funções que o ggml-vulkan chama (horus_vk_redirect.h) ----------

#ifdef HORUS_COM_VULKAN
extern "C" {

VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL horus_vkGetInstanceProcAddr(VkInstance instance, const char* nome) {
    garantir();
    return g_gipa ? g_gipa(instance, nome) : nullptr;
}

VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL horus_vkGetDeviceProcAddr(VkDevice device, const char* nome) {
    garantir();
    return g_gdpa ? g_gdpa(device, nome) : nullptr;
}

VKAPI_ATTR void VKAPI_CALL horus_vkGetPhysicalDeviceFeatures2(VkPhysicalDevice d, VkPhysicalDeviceFeatures2* f) {
    garantir();
    if (g_feat2) g_feat2(d, f);
}

VKAPI_ATTR void VKAPI_CALL horus_vkCmdCopyBuffer(VkCommandBuffer cb, VkBuffer src, VkBuffer dst, uint32_t n,
                                                 const VkBufferCopy* regioes) {
    garantir();
    if (g_copia) g_copia(cb, src, dst, n, regioes);
}

}  // extern "C"
#endif

// ---------- JNI ----------

extern "C" {

// Escolhe o driver. pasta vazia = Vulkan do sistema.
// Retorna null se deu certo, "reiniciar" se o processo já usa outro driver,
// ou a mensagem de erro.
JNIEXPORT jstring JNICALL
Java_com_druk_imagem_SdNative_nativeDefinirDriver(JNIEnv* env, jclass, jstring jHook, jstring jPasta, jstring jNome,
                                                   jstring jRedir, jstring jTmp) {
#ifdef HORUS_COM_VULKAN
    const std::string r = definir_driver(to_std(env, jHook), to_std(env, jPasta), to_std(env, jNome),
                                         to_std(env, jRedir), to_std(env, jTmp));
    return r.empty() ? nullptr : env->NewStringUTF(r.c_str());
#else
    (void)jHook; (void)jPasta; (void)jNome; (void)jRedir; (void)jTmp;
    return env->NewStringUTF("compilado sem placa de vídeo");
#endif
}

// "chave=valor" por linha: gpu, driver, driver_info, driver_tipo, api, fp16...
JNIEXPORT jstring JNICALL
Java_com_druk_imagem_SdNative_nativeInfoGpu(JNIEnv* env, jclass) {
#ifdef HORUS_COM_VULKAN
    std::string s;
    try {
        s = info_gpu();
    } catch (const std::exception& e) {
        s = std::string("erro=") + e.what() + "\n";
    }
    return env->NewStringUTF(s.c_str());
#else
    return env->NewStringUTF("erro=compilado sem placa de vídeo\n");
#endif
}

// Clock máximo da GPU enquanto gera (o celular ainda limita pela temperatura).
JNIEXPORT void JNICALL
Java_com_druk_imagem_SdNative_nativeTurboGpu(JNIEnv*, jclass, jboolean ligar) {
#ifdef HORUS_COM_ADRENOTOOLS
    adrenotools_set_turbo(ligar == JNI_TRUE);
#else
    (void)ligar;
#endif
}

// Mede a velocidade de "cpu" ou "vulkan".
// Retorna [gflops, erro relativo (-1 se não conferiu), ms por rodada] ou null
// (veja nativeLastError). Na placa de vídeo, confere o resultado contra o
// processador: driver que calcula errado gera imagem estragada.
JNIEXPORT jdoubleArray JNICALL
Java_com_druk_imagem_SdNative_nativeTestarVelocidade(JNIEnv* env, jclass, jstring jQual, jint threads, jint n,
                                                      jint repeticoes) {
    const std::string qual = to_std(env, jQual);
    g_erro.clear();
    double gflops = 0, erro_rel = -1, ms = 0;
    try {
        std::vector<float> A, B;
        if (qual != "cpu") {
            // Conferência num tamanho menor, comparando com o processador.
            const int nc = 256;
            dados(nc, 11, A);
            dados(nc, 22, B);
            ggml_backend_t cpu = abrir_backend("cpu", threads);
            Medida ref = cpu ? medir(cpu, nc, A, B, 0, true) : Medida{};
            if (cpu) ggml_backend_free(cpu);
            ggml_backend_t gpu = abrir_backend(qual, threads);
            if (!gpu) return nullptr;
            Medida g = medir(gpu, nc, A, B, 0, true);
            ggml_backend_free(gpu);
            if (!g.ok) return nullptr;
            if (ref.ok) {
                double dif = 0, maior = 1e-9;
                bool nan = false;
                for (size_t i = 0; i < ref.saida.size(); ++i) {
                    if (!std::isfinite(g.saida[i])) { nan = true; break; }
                    dif = std::max(dif, static_cast<double>(std::fabs(g.saida[i] - ref.saida[i])));
                    maior = std::max(maior, static_cast<double>(std::fabs(ref.saida[i])));
                }
                erro_rel = nan ? 1e9 : dif / maior;
            }
        }
        dados(n, 33, A);
        dados(n, 44, B);
        ggml_backend_t be = abrir_backend(qual, threads);
        if (!be) return nullptr;
        Medida m = medir(be, n, A, B, std::max(1, static_cast<int>(repeticoes)), false);
        ggml_backend_free(be);
        if (!m.ok) return nullptr;
        ms = m.ms;
        gflops = 2.0 * n * static_cast<double>(n) * n / (ms * 1e6);
    } catch (const std::exception& e) {
        set_erro(std::string("o teste falhou: ") + e.what());
        return nullptr;
    }
    jdoubleArray out = env->NewDoubleArray(3);
    const jdouble v[3] = {gflops, erro_rel, ms};
    env->SetDoubleArrayRegion(out, 0, 3, v);
    return out;
}

JNIEXPORT jstring JNICALL
Java_com_druk_imagem_SdNative_nativeErroGpu(JNIEnv* env, jclass) {
    return env->NewStringUTF(g_erro.c_str());
}

}  // extern "C"

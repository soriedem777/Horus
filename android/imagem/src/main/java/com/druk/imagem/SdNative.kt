package com.druk.imagem

/**
 * Ponte para o motor de imagem (libhorusimg.so, stable-diffusion.cpp).
 *
 * Só deve ser usada dentro do processo ":imagem" (ImagemService), um modelo
 * por vez. As chamadas bloqueiam por bastante tempo: rode fora da thread
 * principal. As opções vão em pares chave/valor (veja a documentação do
 * stable-diffusion.cpp, docs/guides/c_api.md).
 */
object SdNative {

    /** Motivo de a biblioteca não ter carregado, ou null se carregou. */
    val erroDeCarga: String? = try {
        System.loadLibrary("horusimg")
        null
    } catch (t: Throwable) {
        t.message ?: t.javaClass.simpleName
    }

    val disponivel: Boolean get() = erroDeCarga == null

    /** Compilado com suporte à placa de vídeo (Vulkan)? */
    val comVulkan: Boolean get() = BuildConfig.COM_VULKAN

    /** Abre o modelo. Retorna 0 em caso de erro (veja [nativeLastError]). */
    @JvmStatic external fun nativeCreate(chaves: Array<String>, valores: Array<String>): Long

    @JvmStatic external fun nativeModelVersion(handle: Long): String

    /**
     * Gera uma ou mais imagens. Retorna [n, w1, h1, pixels1..., w2, h2, ...]
     * (pixels ARGB) ou null em caso de erro.
     */
    @JvmStatic external fun nativeGenerate(
        handle: Long,
        chaves: Array<String>,
        valores: Array<String>,
        loras: Array<String>,
        pesosLora: FloatArray,
        fotoPartida: IntArray?,
        larguraFoto: Int,
        alturaFoto: Int,
        /** Fotos de referência: [n, w1, h1, pixels1..., w2, h2, ...] ou null. */
        referencias: IntArray?,
    ): IntArray?

    /** Amplia com um modelo ESRGAN. Retorna [w, h, pixels...] ou null. */
    @JvmStatic external fun nativeUpscale(
        chaves: Array<String>,
        valores: Array<String>,
        pixels: IntArray,
        largura: Int,
        altura: Int,
    ): IntArray?

    /** Fator de ampliação do arquivo (2, 4...) ou 0 se não for um ampliador. */
    @JvmStatic external fun nativeProbeUpscaler(caminho: String): Int

    /**
     * [etapa, feito, total, imagem atual, lote, versão da prévia].
     * Etapa: 0 parado, 1 carregando, 2 gerando, 3 finalizando, 4 ampliando.
     */
    @JvmStatic external fun nativeProgress(): LongArray

    /** Última prévia [w, h, pixels...] ou null. */
    @JvmStatic external fun nativePreview(): IntArray?

    /**
     * Roda um roteiro DGL do stable-diffusion.cpp (PhotoMaker). As entradas
     * são os parâmetros de texto de `fn main`. Retorna [1, w, h, pixels...]
     * ou null em caso de erro (veja [nativeLastError]).
     */
    @JvmStatic external fun nativeDgl(roteiro: String, nomes: Array<String>, valores: Array<String>, nucleos: Int): IntArray?

    /** Cancela o roteiro DGL em andamento. */
    @JvmStatic external fun nativeCancelDgl()

    @JvmStatic external fun nativeCancel(handle: Long)

    @JvmStatic external fun nativeFree(handle: Long)

    @JvmStatic external fun nativeLastError(): String

    // ---------- driver da placa de vídeo (horus_gpu.cpp) ----------

    /**
     * Escolhe o driver Vulkan ANTES do primeiro uso da placa no processo.
     * [pastaDriver] vazio = driver do sistema. Retorna null se deu certo,
     * "reiniciar" se o processo já usa outro driver, ou a mensagem de erro.
     * [pastaHooks] tem que ser o nativeLibraryDir do app.
     */
    @JvmStatic external fun nativeDefinirDriver(
        pastaHooks: String,
        pastaDriver: String,
        nomeDriver: String,
        pastaRedirecionar: String,
        pastaTemporaria: String,
    ): String?

    /** Informações da GPU com o driver atual: linhas "chave=valor". */
    @JvmStatic external fun nativeInfoGpu(): String

    /** Clock máximo da GPU (só Adreno; o celular ainda limita pela temperatura). */
    @JvmStatic external fun nativeTurboGpu(ligar: Boolean)

    /**
     * Mede a velocidade de "cpu" ou "vulkan": [gflops, erro relativo (-1 = não
     * conferido), ms por rodada], ou null (veja [nativeErroGpu]).
     */
    @JvmStatic external fun nativeTestarVelocidade(qual: String, nucleos: Int, tamanho: Int, repeticoes: Int): DoubleArray?

    @JvmStatic external fun nativeErroGpu(): String
}

package com.druk.imagem

/**
 * Ponte para o motor de imagem (libhorusimg.so, stable-diffusion.cpp).
 *
 * Só deve ser usada dentro do processo ":imagem" (ImagemService), um
 * modelo por vez. As chamadas de [nativeCreate] e [nativeGenerate] bloqueiam
 * por bastante tempo: rode fora da thread principal.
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

    /** Abre o modelo. Retorna 0 em caso de erro (veja [nativeLastError]). */
    @JvmStatic external fun nativeCreate(modelPath: String, vaePath: String?, nThreads: Int): Long

    @JvmStatic external fun nativeModelVersion(handle: Long): String

    /** Retorna [largura, altura, pixels ARGB...] ou null em caso de erro. */
    @JvmStatic external fun nativeGenerate(
        handle: Long,
        prompt: String,
        negative: String,
        width: Int,
        height: Int,
        steps: Int,
        cfg: Float,
        seed: Long,
        method: String?,
    ): IntArray?

    /** [etapa, feito, total]. Etapa: 0 parado, 1 carregando, 2 gerando, 3 finalizando. */
    @JvmStatic external fun nativeProgress(): LongArray

    @JvmStatic external fun nativeCancel(handle: Long)

    @JvmStatic external fun nativeFree(handle: Long)

    @JvmStatic external fun nativeLastError(): String
}

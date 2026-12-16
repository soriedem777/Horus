package com.druk.lmplayground.imagem

import java.util.Locale

/**
 * PhotoMaker: mantém o rosto das fotos de referência usando um modelo SDXL
 * comum (ex.: o modelo do livro). O modelo continua desenhando corpo, pose,
 * cenário e luz; o PhotoMaker só puxa o rosto para ficar parecido com as fotos.
 *
 * No stable-diffusion.cpp ele só funciona por roteiro DGL. Os pedidos entram
 * como entradas de `fn main` (nada do texto precisa ser escapado). Os caminhos
 * dos arquivos precisam estar escritos no próprio roteiro: o roteiro sai daqui
 * com marcadores, e o serviço de imagem troca pelos caminhos de verdade.
 */
object FotoMaker {

    const val NOME_ARQUIVO = "photomaker-v1.safetensors"
    const val URL = "https://huggingface.co/bssrdf/PhotoMaker/resolve/main/photomaker-v1.safetensors"
    const val TAMANHO_TEXTO = "934 MB"

    /** Entradas de texto do roteiro, na ordem de `fn main`. */
    val ENTRADAS = listOf("prompt", "negative")

    /** Marcadores trocados pelos caminhos no serviço de imagem. */
    const val MARCA_MODELO = "@@MODELO@@"
    const val MARCA_FOTOMAKER = "@@FOTOMAKER@@"
    const val MARCA_FOTOS = "@@FOTOS@@"

    /** Texto seguro para ir entre aspas dentro do roteiro. */
    fun literal(caminho: String): String = caminho.replace("\\", "\\\\").replace("\"", "\\\"")

    /**
     * O PhotoMaker precisa da palavra "img" logo depois da palavra da pessoa
     * ("woman img", "man img"). Coloca sozinho se o pedido não tiver.
     */
    fun pedidoComGatilho(pedido: String): String {
        val t = pedido.trim()
        if (Regex("""(^|\W)img(\W|$)""").containsMatchIn(t)) return t
        val pessoa = Regex(
            """\b(woman|man|girl|boy|lady|gentleman|female|male|person|vampire|vampiress)\b""",
            RegexOption.IGNORE_CASE
        ).find(t)
        return if (pessoa != null) {
            t.substring(0, pessoa.range.last + 1) + " img" + t.substring(pessoa.range.last + 1)
        } else {
            "a photo of a person img, $t"
        }
    }

    private fun num(v: Float) = String.format(Locale.US, "%.2f", v)

    /**
     * Monta o roteiro. [inicioIdentidade] = em que % dos passos o rosto entra
     * (20 = o padrão do PhotoMaker: primeiro a cena se forma, depois o rosto).
     */
    fun roteiro(
        largura: Int,
        altura: Int,
        passos: Int,
        cfg: Float,
        semente: Long,
        metodo: String,
        agenda: String,
        comprimir: Boolean,
        backend: String,
        inicioIdentidade: Int = 20,
    ): String {
        val wtype = if (comprimir) "q8_0" else "auto"
        val metodoOk = metodo.ifBlank { "euler_a" }
        val agendaOk = agenda.ifBlank { "discrete" }
        val passoRosto = (passos * inicioIdentidade / 100).coerceIn(0, (passos - 1).coerceAtLeast(0))
        return """
fn main(prompt, negative) {
    base_unet = load_unet("$MARCA_MODELO", family = "sdxl", wtype = "$wtype", backend = "$backend")
    text = load_text_encoder("$MARCA_MODELO", family = "sdxl", wtype = "$wtype", backend = "$backend")
    vae = load_vae("$MARCA_MODELO", family = "sdxl", conv_scale = 0.03125, backend = "cpu")
    photomaker = photomaker::load("$MARCA_FOTOMAKER", family = "sdxl", backend = "cpu")
    unet = apply_lora(base_unet, load_lora("$MARCA_FOTOMAKER"))
    tokens = photomaker::encode_images(photomaker, image::load_dir("$MARCA_FOTOS"))
    conditions = photomaker::encode_prompt(text, prompt, tokens, width = $largura, height = $altura)
    identity = photomaker::apply(conditions.condition, photomaker, tokens, conditions.mask)
    plain_predictor = predictor(unet, conditions.plain)
    identity_predictor = predictor(unet, identity)
    pos = switch_predictor(plain_predictor, identity_predictor, after_steps = $passoRosto)
    neg = predictor(unet, encode_prompt(text, negative, width = $largura, height = $altura))
    base = tensor::zeros(latent_shape(vae, width = $largura, height = $altura))
    guided = cfg(pos, neg, scale = ${num(cfg)})
    sigmas = make_sigmas(guided, latent = base, steps = $passos, scheduler = "$agendaOk")
    rng = make_rng("cuda", seed = $semente)
    start = add_noise(guided, base, tensor::randn_like(base, rng = rng), sigma = sigmas[0])
    latent = sample(start, sigmas, predict = guided, method = "$metodoOk", rng = rng)
    image = vae_decode(vae, unet_to_vae_latents(vae, latent))
    return { image = image }
}
""".trimStart()
    }
}

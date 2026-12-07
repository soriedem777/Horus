package com.druk.lmplayground.imagem

/**
 * Estilos prontos. "Realistas" seguem o que funciona melhor para foto real
 * nos modelos Stable Diffusion: pedido escrito como fotógrafo (câmera, lente,
 * luz, textura), prompt negativo contra cara de desenho e pele de plástico,
 * amostrador DPM++ 2M com agenda Karras, CFG mais baixo e segunda passada em
 * alta definição.
 */
enum class EstiloImagem(
    val rotulo: String,
    val realista: Boolean,
    /** Vai no fim do pedido, na hora de gerar. */
    val sufixo: String,
    /** Vai no começo do prompt negativo, na hora de gerar. */
    val negativo: String,
    /** Dica para o "Melhorar pedido". */
    val dicaMelhoria: String,
) {
    LIVRE(
        "Livre", false, "", "",
        "Keep the user's intended style."
    ),
    FOTO(
        "Foto realista", true,
        "RAW photo, photorealistic, natural lighting, sharp focus, highly detailed, realistic textures, " +
            "shot on a DSLR, 35mm lens, subtle film grain",
        REALISMO_NEGATIVO,
        "Make it a realistic photograph: describe the camera (DSLR), lens (35mm), natural lighting, " +
            "realistic textures and subtle film grain."
    ),
    RETRATO(
        "Retrato", true,
        "RAW photo, close-up portrait, photorealistic, detailed skin texture with pores, natural skin tones, " +
            "catchlight in the eyes, 85mm lens, f/1.8, shallow depth of field, soft window light, subtle film grain",
        "$REALISMO_NEGATIVO, asymmetric eyes, cross-eyed, bad teeth",
        "Make it a realistic portrait photograph: 85mm lens at f/1.8, shallow depth of field, soft window " +
            "light, detailed skin texture with pores, natural skin tones, catchlight in the eyes. Describe " +
            "eye color, hair and expression."
    ),
    PAISAGEM(
        "Paisagem", true,
        "landscape photography, photorealistic, golden hour light, wide angle 24mm lens, sharp focus, " +
            "high dynamic range, highly detailed, natural colors",
        REALISMO_NEGATIVO,
        "Make it a realistic landscape photograph: wide angle 24mm lens, golden hour light, high dynamic " +
            "range, natural colors, sharp details from foreground to background."
    ),
    PRODUTO(
        "Produto", true,
        "professional product photography, photorealistic, studio softbox lighting, clean background, " +
            "sharp focus, high detail, realistic reflections, 100mm macro lens",
        REALISMO_NEGATIVO,
        "Make it a realistic studio product photograph: softbox lighting, clean background, realistic " +
            "materials and reflections, 100mm macro lens."
    ),
    ARTE(
        "Arte digital", false,
        "digital art, highly detailed, vibrant colors, dramatic lighting, sharp focus",
        "blurry, lowres, jpeg artifacts, watermark, text, signature",
        "Make it detailed digital art with dramatic lighting and vibrant colors."
    );

    fun aplicarPedido(pedido: String): String {
        val p = pedido.trim()
        if (sufixo.isBlank()) return p
        // Pedido já melhorado como foto: não repete as palavras de câmera.
        if (realista && Regex("(?i)\\b(photo|photograph|photography|dslr|mm lens)\\b").containsMatchIn(p)) return p
        return p.trimEnd(',', '.') + ", " + sufixo
    }

    fun aplicarNegativo(neg: String): String = when {
        negativo.isBlank() -> neg.trim()
        neg.isBlank() -> negativo
        else -> negativo + ", " + neg.trim()
    }
}

private const val REALISMO_NEGATIVO =
    "cartoon, anime, illustration, painting, drawing, sketch, 3d render, cgi, doll, plastic skin, " +
        "airbrushed, oversmoothed skin, oversaturated, bad anatomy, deformed, disfigured, extra fingers, " +
        "mutated hands, extra limbs, blurry, lowres, jpeg artifacts, watermark, text, signature"

/** Modelos indicados para foto realista (repositórios do Hugging Face). */
data class ModeloRecomendado(val nome: String, val repo: String, val nota: String)

val MODELOS_REALISTAS = listOf(
    ModeloRecomendado(
        "Realistic Vision V6.0 (SD 1.5)", "SG161222/Realistic_Vision_V6.0_B1_noVAE",
        "O mais leve para fotos reais (~2 GB). Use junto o VAE vae-ft-mse-840000 (stabilityai/sd-vae-ft-mse-original)."
    ),
    ModeloRecomendado(
        "RealVisXL V5.0 Lightning (SDXL)", "SG161222/RealVisXL_V5.0_Lightning",
        "Mais detalhe, poucos passos (5 a 8). Pesado: ~6,5 GB, celulares com 12 GB ou mais."
    ),
    ModeloRecomendado(
        "CyberRealistic XL (SDXL)", "cyberdelia/CyberRealisticXL",
        "Fotos com cara de cinema. Pesado como o anterior."
    ),
    ModeloRecomendado(
        "VAE para SDXL", "madebyollin/sdxl-vae-fp16-fix",
        "Cores e detalhes melhores nos modelos SDXL. Coloque na pasta com \"vae\" no nome."
    ),
)

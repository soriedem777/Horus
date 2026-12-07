package com.druk.lmplayground.imagem

import java.text.Normalizer

/** As posições de foto de referência da pessoa. */
enum class PosicaoReferencia(val rotulo: String, val dica: String) {
    FRENTE("Rosto de frente", "Olhando para a câmera, boa luz, sem óculos escuros"),
    PERFIL_ESQUERDO("Perfil esquerdo", "Rosto virado de lado, mostrando o lado esquerdo"),
    PERFIL_DIREITO("Perfil direito", "Rosto virado de lado, mostrando o lado direito"),
    CORPO_INTEIRO("Corpo inteiro", "Da cabeça aos pés, em pé, roupa justa ou normal"),
    MEIO_CORPO("Meio corpo", "Da cintura para cima, braços aparecendo"),
    EXTRA_1("Extra 1", "Outro ângulo ou expressão (sorriso, por exemplo)"),
    EXTRA_2("Extra 2", "Outro ângulo ou luz"),
    EXTRA_3("Extra 3", "Outro ângulo ou luz"),
}

/**
 * Regras para manter a pessoa das fotos de referência igual.
 *
 * Por padrão o pedido ganha instruções para NÃO mudar rosto, sobrancelhas,
 * cabelo, sorriso, peso e musculatura, e para NÃO inventar alianças, anéis,
 * brincos, colares, piercings, tatuagens, óculos ou relógio. Cada regra só sai
 * se o próprio pedido falar daquilo (ex.: "com cabelo curto", "usando um
 * colar", "mais musculoso").
 */
object IdentidadeImagem {

    private data class Regra(
        val chave: String,
        /** Palavras que, no pedido, liberam a mudança (sem acento, minúsculas). */
        val liberadoPor: List<String>,
        val manter: String,
        val negativo: String,
    )

    private val REGRAS = listOf(
        Regra(
            "rosto",
            listOf("rosto diferente", "outro rosto", "mudar o rosto", "envelhec", "mais velho", "mais nova", "mais novo",
                "mais velha", "rejuvenesc", "maquiagem", "makeup", "barba", "beard", "bigode", "mustache"),
            "the exact same face as in the reference photos: same face shape, eyes, eye color, nose, lips, ears, " +
                "jawline, skin tone, skin texture, freckles and moles",
            "different face, different person, changed facial features, face swap, beautified face"
        ),
        Regra(
            "sobrancelha",
            listOf("sobrancelha", "eyebrow"),
            "the same eyebrows (same shape, thickness and color)",
            "different eyebrows, thin plucked eyebrows"
        ),
        Regra(
            "cabelo",
            listOf("cabelo", "corte", "penteado", "careca", "raspad", "franja", "tranca", "hair", "haircut", "bald",
                "loiro", "loira", "ruivo", "ruiva", "tingid", "pintad"),
            "the same hairstyle, haircut, hair length, hairline and hair color",
            "different hairstyle, different haircut, different hair color, wig"
        ),
        Regra(
            "sorriso",
            listOf("sorri", "sorriso", "rindo", "gargalh", "serio", "seria", "bravo", "brava", "triste", "smile",
                "smiling", "laugh", "expressao", "expression", "dentes", "teeth"),
            "the same natural smile and teeth as in the reference photos",
            "different smile, different teeth, veneers"
        ),
        Regra(
            "corpo",
            listOf("peso", "magro", "magra", "gordo", "gorda", "emagrec", "engord", "muscul", "sarad",
                "definid", "academia", "bodybuilder", "fitness", "barriga", "abdomen", "slim", "thin",
                "fat", "muscular"),
            "the same body weight, body shape, proportions, height and musculature",
            "different body shape, slimmer body, more muscular, six-pack abs, weight change"
        ),
        Regra(
            "acessorios",
            listOf("alianca", "anel", "aneis", "brinco", "colar", "corrente", "pulseira", "piercing", "tatuag",
                "oculos", "relogio", "joia", "bijuteria", "chapeu", "bone", "ring", "earring", "necklace",
                "bracelet", "jewelry", "jewellery", "tattoo", "glasses", "watch", "hat"),
            "no jewelry or accessories that are not visible in the reference photos: no rings, no wedding band, " +
                "no earrings, no necklace, no bracelet, no piercings, no tattoos, no glasses, no watch",
            "ring, wedding ring, wedding band, earrings, necklace, chain, bracelet, piercing, tattoo, glasses, " +
                "sunglasses, wristwatch, jewelry"
        ),
    )

    private fun normalizar(t: String): String =
        Normalizer.normalize(t.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

    /** A palavra aparece no começo de alguma palavra do pedido ("ring" não casa com "spring"). */
    private fun cita(textoNormalizado: String, termo: String): Boolean =
        Regex("(^|[^a-z])" + Regex.escape(termo)).containsMatchIn(textoNormalizado)

    /** Regras que continuam valendo para este pedido. */
    private fun ativas(pedido: String): List<Regra> {
        val n = normalizar(pedido)
        return REGRAS.filter { r -> r.liberadoPor.none { cita(n, it) } }
    }

    /** O que o pedido libera para mudar (para mostrar na tela). */
    fun liberados(pedido: String): List<String> {
        val n = normalizar(pedido)
        return REGRAS.filter { r -> r.liberadoPor.any { cita(n, it) } }.map { it.chave }
    }

    /** Pedido final para modelos de edição com referência. */
    fun pedidoComIdentidade(pedido: String, qtdReferencias: Int): String {
        val manter = ativas(pedido).joinToString("; ") { it.manter }
        val fotos = if (qtdReferencias > 1) "the reference photos (all show the same person)" else "the reference photo"
        return buildString {
            append("Use the person from ").append(fotos).append(" as the subject. ")
            append(pedido.trim().trimEnd('.')).append(". ")
            append("Keep the identity identical to the references")
            if (manter.isNotBlank()) append(": ").append(manter)
            append(". Photorealistic, natural skin texture, the person must be clearly recognizable.")
        }
    }

    /** Prompt negativo extra (usado pelos modelos que aceitam negativo, com CFG acima de 1). */
    fun negativoComIdentidade(negativo: String, pedido: String): String {
        val extra = ativas(pedido).joinToString(", ") { it.negativo }
        return listOf(extra, negativo.trim()).filter { it.isNotBlank() }.joinToString(", ")
    }

    /** Nota para o "Melhorar pedido" não inventar nada sobre a pessoa. */
    fun notaMelhoria(pedido: String): String {
        val libera = liberados(pedido)
        val base = "Identity: the person comes from reference photos. Do NOT describe or change their face, " +
            "eyebrows, hair, smile, body weight or musculature, and do NOT add jewelry, rings, wedding bands, " +
            "earrings, necklaces, piercings, tattoos, glasses or watches. Describe only the scene, pose, clothes " +
            "the user asked for, lighting and camera."
        return if (libera.isEmpty()) base else "$base The user explicitly asked to change: ${libera.joinToString()}; keep that request."
    }
}

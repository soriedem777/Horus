package com.druk.lmplayground.imagem

/**
 * Reconhece pedidos de imagem na conversa ou na voz, por exemplo:
 * "Hórus, cria uma imagem de um falcão dourado", "desenha um gato astronauta",
 * "gera uma foto de uma praia ao pôr do sol".
 */
object ImagemComando {

    private val PEDIDO = Regex(
        """^\s*(?:(?:ei|oi|ok)\s*,?\s*)?(?:h[óo]rus|orus)?\s*,?\s*(?:por favor\s*,?\s*)?""" +
            """(?:me\s+|pra mim\s+)?""" +
            """(?:cria|crie|criar|gera|gere|gerar|faz|fa[çc]a|fazer|desenha|desenhe|desenhar|monta|monte|pinta|pinte)""" +
            """(?:\s+(?:pra mim|para mim|a[ií]))?\s+""" +
            """(?:uma|um|a|o)?\s*""" +
            """(?:imagem|foto|figura|desenho|ilustra[çc][ãa]o|arte|pintura|wallpaper|papel de parede)""" +
            """\s*(?:de|do|da|dos|das|com|mostrando|sobre)?\s*[:\-,]?\s*(.+?)\s*[.!?]*\s*$""",
        RegexOption.IGNORE_CASE
    )

    // "desenha um gato astronauta" (verbo de desenhar já diz que é imagem)
    private val DESENHA = Regex(
        """^\s*(?:h[óo]rus|orus)?\s*,?\s*(?:por favor\s*,?\s*)?(?:me\s+)?""" +
            """(?:desenha|desenhe|pinta|pinte|ilustra|ilustre)(?:\s+(?:pra mim|para mim))?\s+(.+?)\s*[.!?]*\s*$""",
        RegexOption.IGNORE_CASE
    )

    /** Retorna o que desenhar, ou null se não for um pedido de imagem. */
    fun extrair(texto: String): String? {
        val t = texto.trim()
        val m = PEDIDO.find(t) ?: DESENHA.find(t) ?: return null
        val alvo = m.groupValues[1].trim()
        return alvo.takeIf { it.length >= 3 }
    }

    /**
     * Se for um pedido de imagem, agenda a abertura da tela e devolve a
     * resposta curta do Hórus; senão, null.
     */
    fun tratar(texto: String): String? {
        val alvo = extrair(texto) ?: return null
        ImagemModo.pedidoPendente.value = alvo
        return "Certo! Abrindo a criação de imagem: \"$alvo\". Vou melhorar o pedido e começar a desenhar."
    }
}

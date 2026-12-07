package com.druk.lmplayground.imagem

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Combina a tela "Criar imagem" com a conversa.
 *
 * Quando [ativo] vira true, a conversa descarrega o modelo de texto para
 * liberar memória e marca [conversaLiberada]. Quando volta a false, a
 * conversa carrega de novo o mesmo modelo de antes.
 */
object ImagemModo {
    val ativo = MutableStateFlow(false)
    val conversaLiberada = MutableStateFlow(false)

    /**
     * Pedido feito na conversa ou por voz ("Hórus, cria uma imagem de...").
     * A conversa abre a tela "Criar imagem", que pega o texto, melhora e gera.
     */
    val pedidoPendente = MutableStateFlow<String?>(null)

    /**
     * "Melhorar pedido": usa o modelo de conversa para traduzir e detalhar a
     * ideia do usuário num prompt em inglês. Registrado pela conversa
     * enquanto ela existe. [esperarRecarga] = true quando o modelo de conversa
     * acabou de ser religado e ainda está carregando. Lança
     * IllegalStateException com a mensagem para o usuário em caso de erro.
     */
    @Volatile
    var melhorador: (suspend (texto: String, esperarRecarga: Boolean) -> String)? = null
}

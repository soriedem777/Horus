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
}

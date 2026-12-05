package com.druk.lmplayground.consorcio

import java.time.LocalDateTime

/** O que o app deve fazer depois de entender o pedido de agenda. */
data class AgendaResposta(
    val texto: String,
    /** Compromisso aguardando a escolha dos avisos (null = nada pendente). */
    val pendente: Compromisso? = null,
    /** Quando preenchido, o app deve gravar na agenda do celular. */
    val criar: Pair<Compromisso, List<Int>>? = null,
    /** Sugestões de toque para o usuário escolher os avisos. */
    val opcoes: List<String> = emptyList(),
)

object AgendaAgente {

    val OPCOES_AVISO = listOf("1 dia antes", "1 hora antes", "15 minutos antes", "na hora", "sem aviso")

    /**
     * Trata a mensagem do usuário. Devolve null se a mensagem não é sobre agenda
     * (aí o app segue com o simulador de consórcio).
     */
    fun tratar(texto: String, agora: LocalDateTime, pendente: Compromisso?): AgendaResposta? {
        if (pendente != null) {
            val avisos = AgendaComando.interpretarAvisos(texto)
            if (avisos != null) return confirmar(pendente, avisos)
            // mudou de assunto? se for outro pedido de agenda, recomeça; senão insiste
            val outroAssunto = Regex("""grupo|carta|credito|lance|parcela|simul""").containsMatchIn(AgendaComando.normalizar(texto))
            if (outroAssunto) return null
            if (!AgendaComando.ehPedidoDeAgenda(texto)) {
                return AgendaResposta(
                    "Não entendi o aviso. Escolha: 1 dia antes, 1 hora antes, 15 minutos antes, na hora ou sem aviso. " +
                        "Pode escolher mais de um (ex.: 1 dia antes e 1 hora antes).",
                    pendente = pendente,
                    opcoes = OPCOES_AVISO,
                )
            }
        }
        if (!AgendaComando.ehPedidoDeAgenda(texto)) return null

        val r = AgendaComando.interpretar(texto, agora)
        val c = r.compromisso ?: return AgendaResposta(r.faltou ?: "Não entendi o compromisso.")
        // se o próprio pedido já trouxe os avisos ("me lembra um dia antes e 1 hora antes"), usa direto
        val jaDisse = AgendaComando.interpretarAvisos(texto, exigirAntes = true)
        if (jaDisse != null) return confirmar(c, jaDisse)

        return AgendaResposta(
            "${c.titulo}\n${AgendaComando.descrever(c)}\n\nQuando você quer ser lembrado?",
            pendente = c,
            opcoes = OPCOES_AVISO,
        )
    }

    private fun confirmar(c: Compromisso, avisos: List<Int>): AgendaResposta {
        val lista = if (avisos.isEmpty()) "sem aviso" else avisos.joinToString(", ") { Avisos.rotulo(it) }
        return AgendaResposta(
            texto = "Anotando na agenda:\n${c.titulo}\n${AgendaComando.descrever(c)}\nAvisos: $lista",
            criar = c to avisos,
        )
    }
}

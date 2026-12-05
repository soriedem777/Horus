package com.druk.lmplayground.consorcio

import java.text.Normalizer

/** Previsão resumida do dia (graus em °C, chuva em %, vento em km/h). */
data class Previsao(val max: Int, val min: Int, val chuva: Int, val vento: Int, val codigo: Int)

/** Compromisso do dia para o resumo. */
data class EventoDia(val hora: String, val titulo: String)

/** Regras puras do "Horus, acordei": sem internet, sem Android. */
object BomDia {

    private fun norm(s: String) =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").trim()

    fun ehAcordei(texto: String): Boolean {
        val t = norm(texto).replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()
        if (t.isEmpty()) return false
        if (Regex("\\bacordei\\b").containsMatchIn(t) && t.split(" ").size <= 8) return true
        val curto = t.split(" ").size <= 4
        return curto && Regex("^(horus )?(bom dia|to acordado|estou acordado)( horus)?$").matches(t)
    }

    fun saudacao(hora: Int) = when {
        hora < 5 -> "Boa madrugada"
        hora < 12 -> "Bom dia"
        hora < 18 -> "Boa tarde"
        else -> "Boa noite"
    }

    fun ceu(codigo: Int) = when (codigo) {
        0 -> "céu limpo"
        1, 2 -> "poucas nuvens"
        3 -> "nublado"
        45, 48 -> "neblina"
        in 51..57 -> "garoa"
        in 61..67 -> "chuva"
        in 71..77 -> "frio com neve"
        in 80..82 -> "pancadas de chuva"
        in 95..99 -> "tempestade"
        else -> "tempo variável"
    }

    fun dicas(p: Previsao): List<String> {
        val d = mutableListOf<String>()
        when {
            p.chuva >= 60 || p.codigo in 95..99 ->
                d += "Vai chover (${p.chuva}% de chance). Leve guarda-chuva e, se puder, vá de carro em vez de moto."
            p.chuva >= 30 ->
                d += "Tem chance de chuva (${p.chuva}%). Leve guarda-chuva ou capa; de moto, vá com cuidado na pista molhada."
        }
        if (p.max >= 33) d += "Vai fazer calor (máxima de ${p.max}°). Beba bastante água e passe protetor solar."
        if (p.min <= 14) d += "Começa frio (mínima de ${p.min}°). Leve um casaco."
        if (p.vento >= 40) d += "Vento forte (${p.vento} km/h). De moto, redobre a atenção."
        if (d.isEmpty()) d += "Dia tranquilo para sair. Pode ir de moto sem preocupação."
        return d
    }

    fun montar(
        nome: String,
        hora: Int,
        cidade: String,
        previsao: Previsao?,
        previsaoAntiga: Boolean,
        eventos: List<EventoDia>,
        agendaLida: Boolean,
    ): String {
        val sb = StringBuilder()
        sb.append(saudacao(hora)).append(", ").append(nome).append("! Que bom que você acordou.\n\n")
        if (previsao != null) {
            sb.append("Tempo em ").append(cidade).append(": ").append(ceu(previsao.codigo))
                .append(", mínima de ").append(previsao.min).append("° e máxima de ").append(previsao.max).append("°.")
            if (previsaoAntiga) sb.append(" (previsão salva de antes, sem internet agora)")
            sb.append("\n")
            dicas(previsao).forEach { sb.append("• ").append(it).append("\n") }
        } else {
            sb.append("Não consegui ver a previsão do tempo agora (sem internet). ")
                .append("Olhe o céu antes de sair: se estiver carregado, leve guarda-chuva e prefira o carro.\n")
        }
        sb.append("\n")
        if (!agendaLida) {
            sb.append("Para eu ler sua agenda, abra a aba Agente IA e permita o acesso à agenda uma vez.\n")
        } else if (eventos.isEmpty()) {
            sb.append("Sua agenda de hoje está livre.\n")
        } else {
            sb.append("Seus compromissos de hoje:\n")
            eventos.forEach { sb.append("• ").append(it.hora).append(" – ").append(it.titulo).append("\n") }
        }
        sb.append("\nBom trabalho e boas vendas!")
        return sb.toString().trim()
    }
}

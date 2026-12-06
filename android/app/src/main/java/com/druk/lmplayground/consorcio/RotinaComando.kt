package com.druk.lmplayground.consorcio

import java.text.Normalizer
import java.time.LocalTime

sealed class AcaoRotina {
    /** dias: bits 1=segunda ... 64=domingo */
    data class Criar(val texto: String, val dias: Int, val h: Int, val m: Int) : AcaoRotina()
    data class Resumo(val ligar: Boolean, val dias: Int, val h: Int, val m: Int) : AcaoRotina()
    object Listar : AcaoRotina()
    data class Apagar(val id: Int) : AcaoRotina()
    object FaltaHora : AcaoRotina()
}

sealed class AcaoRascunho {
    /** canal: zap, sms, email */
    data class Enviar(val canal: String, val alvo: String) : AcaoRascunho()
    object Copiar : AcaoRascunho()
}

/** Rotinas repetidas ("toda segunda às 8h me lembra de...") e resumo diário. Puro, sem Android. */
object RotinaComando {

    private fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    private val DIAS = listOf("segunda", "terca", "quarta", "quinta", "sexta", "sabado", "domingo")
    private val WEEK = Regex("""\b(toda|todas as|todos os|todo|aos|nas|nos|as|a)\s+((?:segunda|terca|quarta|quinta|sexta|sabado|domingo)s?(?:-feiras?)?(?:\s*(?:,|e)\s*)?)+""")
    private val TEMPO = Regex("""(\b(as|a)\s+)?\b\d{1,2}\s*(h|:|horas?)\s*\d{0,2}\b(\s*da (manha|tarde|noite))?|\b(as|a)\s+\d{1,2}\b(\s*da (manha|tarde|noite))?|\bmeio[- ]?dia\b|\bmeia[- ]?noite\b""")
    private val VERBO = Regex("""\b(lembra|lembre|lembrar|avisa|avise|avisar|manda|mande)\b""")

    fun nomeDias(mask: Int): String = when (mask) {
        127 -> "todo dia"
        31 -> "de segunda a sexta"
        96 -> "sábado e domingo"
        else -> {
            val nomes = listOf("segunda", "terça", "quarta", "quinta", "sexta", "sábado", "domingo")
            "toda " + nomes.indices.filter { mask and (1 shl it) != 0 }.joinToString(", ") { nomes[it] }
        }
    }

    private fun recorrencia(n: String): Pair<Int, IntRange>? {
        Regex("""\b(todo dia|todos os dias|diariamente|todo santo dia)\b""").find(n)?.let { return 127 to it.range }
        Regex("""\b(dias uteis|de segunda a sexta|segunda a sexta)\b""").find(n)?.let { return 31 to it.range }
        Regex("""\b(de segunda a sabado|segunda a sabado)\b""").find(n)?.let { return 63 to it.range }
        Regex("""\b(fim de semana|finais de semana|sabados e domingos)\b""").find(n)?.let { return 96 to it.range }
        WEEK.find(n)?.let { m ->
            var mask = 0
            for ((i, d) in DIAS.withIndex()) if (Regex("""\b$d""").containsMatchIn(m.value)) mask = mask or (1 shl i)
            if (mask != 0) return mask to m.range
        }
        return null
    }

    fun interpretar(texto: String): AcaoRotina? {
        val bruto = texto.trim().trimEnd('.', '!', '?').replace(Regex("\\s+"), " ")
        val n = norm(bruto)
        val b = if (bruto.length == n.length) bruto else n
        if (n.isEmpty()) return null

        if (Regex("""^(horus[ ,]*)?(minhas|quais|lista|liste|mostra|mostre|ver|veja)( as| os)?( minhas)? (rotinas?|programacoes|lembretes (fixos|repetidos|recorrentes))$""").matches(n)) return AcaoRotina.Listar
        Regex("""^(horus[ ,]*)?(apaga|apague|apagar|remove|remova|remover|cancela|cancele|cancelar|exclui|exclua|excluir|deleta|delete|deletar)( a| o)? rotina (numero |n |no )?(\d{1,3})$""").matchEntire(n)?.let {
            return AcaoRotina.Apagar(it.groupValues.last().toInt())
        }

        val rec = recorrencia(n)
        val hr: LocalTime? = AgendaEdicao.hora(n)
        val verbo = VERBO.containsMatchIn(n)

        if (Regex("""\b(resumo|bom dia)\b""").containsMatchIn(n)) {
            if (Regex("""^(horus[ ,]*)?(desliga|desligue|desligar|para|pare|parar|cancela|cancele|cancelar|desativa|desative|desativar|apaga|apague|apagar|tira|tire)( de)?( o| meu| esse)? (resumo|bom dia)( diario| do dia| automatico)?$""").matches(n))
                return AcaoRotina.Resumo(false, 127, 0, 0)
            val liga = Regex("""^(horus[ ,]*)?(liga|ligar|ligue|ativa|ativar|ative|configura|configure|configurar|programa|programe|programar|agenda|agende|agendar|quero|me manda|manda|mande|me envia|envia|envie)\b""").containsMatchIn(n)
            val diario = Regex("""\b(diario|automatico|todo dia|todos os dias|diariamente)\b""").containsMatchIn(n)
            if ((liga && (diario || hr != null || rec != null)) || (diario && hr != null) || (rec != null && hr != null && verbo))
                return AcaoRotina.Resumo(true, rec?.first ?: 127, hr?.hour ?: 7, hr?.minute ?: 0)
        }

        if (rec == null || !verbo) return null
        if (hr == null) return AcaoRotina.FaltaHora

        val remover = mutableListOf(rec.second)
        TEMPO.find(n)?.let { remover += it.range }
        var t = b
        for (r in remover.sortedByDescending { it.first }) t = t.removeRange(r.first, r.last + 1)
        t = t.replace(Regex("\\s+"), " ").trim().trim(',', ';', ':', '-', ' ')
        t = t.replace(Regex("""^(me )?(lembra|lembre|lembrar|avisa|avise|avisar|manda|mande)( de| da| do| das| dos| que| para| pra| sobre)?\s+""", RegexOption.IGNORE_CASE), "")
        t = t.trim(',', ';', ':', '-', ' ')
        if (t.isEmpty() || t.length > 200) return null
        t = t.replaceFirstChar { it.uppercase() }
        return AcaoRotina.Criar(t, rec.first, hr.hour, hr.minute)
    }
}

/** "Manda isso no zap pro João", "copia essa mensagem". Puro. */
object RascunhoComando {
    private fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
    private const val OBJ = """(isso|esse texto|essa mensagem|a mensagem|o texto|ela|ele|o rascunho|esse rascunho|a resposta)"""
    private const val CANAL = """(zap|zapzap|whatsapp|wpp|sms|e-?mail|email)"""
    private val A = Regex("""^(horus[ ,]*)?(manda|mande|mandar|envia|envie|enviar|passa|passe)( $OBJ) ?(no|pelo|por|via|em)? ?$CANAL( para| pra| pro)( o| a)? (.+)$""")
    private val B = Regex("""^(horus[ ,]*)?(manda|mande|mandar|envia|envie|enviar|passa|passe)( $OBJ)( para| pra| pro)( o| a)? (.+?)( no| pelo| por| via) $CANAL$""")
    private val C = Regex("""^(horus[ ,]*)?(copia|copie|copiar)( $OBJ)$""")

    private fun canal(s: String) = when {
        s.startsWith("sms") -> "sms"
        s.contains("mail") -> "email"
        else -> "zap"
    }

    fun interpretar(texto: String): AcaoRascunho? {
        val bruto = texto.trim().trimEnd('.', '!', '?').replace(Regex("\\s+"), " ")
        val n = norm(bruto)
        val b = if (bruto.length == n.length) bruto else n
        if (C.matches(n)) return AcaoRascunho.Copiar
        A.matchEntire(n)?.let { m ->
            val g = m.groups[m.groups.size - 1]!!
            return AcaoRascunho.Enviar(canal(m.groupValues[m.groups.size - 4].ifEmpty { m.groupValues[m.groups.size - 4] }), b.substring(g.range.first, g.range.last + 1).trim())
        }
        B.matchEntire(n)?.let { m ->
            val g = m.groups[m.groups.size - 3]!!
            return AcaoRascunho.Enviar(canal(m.groupValues.last()), b.substring(g.range.first, g.range.last + 1).trim())
        }
        return null
    }
}

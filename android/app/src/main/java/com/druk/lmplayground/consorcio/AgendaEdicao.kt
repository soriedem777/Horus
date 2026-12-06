package com.druk.lmplayground.consorcio

import java.text.Normalizer
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

sealed class AcaoAgendaEd {
    /** Ver compromissos de [de] até [ate] (inclusive). */
    data class Listar(val de: LocalDate, val ate: LocalDate, val rotulo: String) : AcaoAgendaEd()
    object Proximo : AcaoAgendaEd()
    data class Apagar(val busca: String) : AcaoAgendaEd()
    data class Remarcar(val busca: String, val destino: String) : AcaoAgendaEd()
}

/** Entende "o que tenho amanhã", "apaga a reunião com o João", "muda a reunião para 15h". Puro, sem Android. */
object AgendaEdicao {

    fun norm(s: String) =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").trim()

    private val DIAS = mapOf(
        "segunda" to DayOfWeek.MONDAY, "terca" to DayOfWeek.TUESDAY, "quarta" to DayOfWeek.WEDNESDAY,
        "quinta" to DayOfWeek.THURSDAY, "sexta" to DayOfWeek.FRIDAY, "sabado" to DayOfWeek.SATURDAY, "domingo" to DayOfWeek.SUNDAY,
    )
    private val NOMES_DIA = mapOf(
        DayOfWeek.MONDAY to "segunda", DayOfWeek.TUESDAY to "terça", DayOfWeek.WEDNESDAY to "quarta",
        DayOfWeek.THURSDAY to "quinta", DayOfWeek.FRIDAY to "sexta", DayOfWeek.SATURDAY to "sábado", DayOfWeek.SUNDAY to "domingo",
    )
    fun nomeDia(d: LocalDate) = NOMES_DIA[d.dayOfWeek] ?: ""

    private val LISTAR = Regex("""^(horus[ ,]*)?(o que (eu )?(tenho|tem|ha|vou fazer)|quais (sao )?(os )?(meus )?compromissos|(minha|a) agenda|meus compromissos|tenho (algum )?(compromisso|algo|reuniao)s?|como (esta|ta) (minha |a )?agenda|(mostra|mostre|ver|veja|lista|liste)( a| minha| meus| os)? ?(agenda|compromissos))(.*)$""")
    private val PROXIMO = Regex("""^(horus[ ,]*)?(qual (e )?(o )?(meu )?proximo (compromisso|evento|reuniao)|proximo compromisso|o que vem agora)$""")
    private val ALVO = """(compromisso|reuniao|evento|consulta|encontro|agendamento|visita)"""
    private val APAGAR = Regex("""^(horus[ ,]*)?(apagar|apaga|apague|cancelar|cancela|cancele|remover|remove|remova|excluir|exclui|exclua|deletar|deleta|delete|desmarcar|desmarca|desmarque)( o| a| esse| essa| meu| minha)? $ALVO( de| com| do| da| dos| das| sobre)? ?(.*)$""")
    private val REMARCAR = Regex("""^(horus[ ,]*)?(mudar|muda|mude|remarcar|remarca|remarque|adiar|adia|adie|passar|passa|passe|transferir|transfere|transfira|trocar|troca|troque|antecipar|antecipa|antecipe|alterar|altera|altere)( o| a| esse| essa| meu| minha)? $ALVO( de| com| do| da| dos| das| sobre)? ?(.*?) (para|pra|pro) (.+)$""")

    fun interpretar(texto: String, hoje: LocalDate): AcaoAgendaEd? {
        val bruto = texto.trim().trimEnd('.', '!', '?').replace(Regex("\\s+"), " ")
        val n = norm(bruto)
        if (n.isEmpty()) return null
        if (PROXIMO.matches(n)) return AcaoAgendaEd.Proximo
        REMARCAR.matchEntire(n)?.let { m ->
            val busca = m.groupValues[6].trim()
            val dest = m.groupValues[8].trim()
            if (dest.isNotEmpty()) return AcaoAgendaEd.Remarcar(busca, dest)
        }
        APAGAR.matchEntire(n)?.let { m -> return AcaoAgendaEd.Apagar(m.groupValues[6].trim()) }
        LISTAR.matchEntire(n)?.let { m ->
            val resto = m.groupValues.last().trim()
            if (resto.isEmpty()) return AcaoAgendaEd.Listar(hoje, hoje.plusDays(6), "nos próximos 7 dias")
            return periodo(resto, hoje)
        }
        return null
    }

    private fun periodo(r: String, hoje: LocalDate): AcaoAgendaEd.Listar? {
        val t = r.replace(Regex("^(de|para|pra|no|na|em|do|da|desta|dessa|nesta|nessa|esta|essa)\\s+"), "").trim()
        return when {
            Regex("""\bdepois de amanha\b""").containsMatchIn(t) -> um(hoje.plusDays(2), "depois de amanhã")
            Regex("""\bamanha\b""").containsMatchIn(t) -> um(hoje.plusDays(1), "amanhã")
            Regex("""\bhoje\b""").containsMatchIn(t) -> um(hoje, "hoje")
            Regex("""\b(semana que vem|proxima semana)\b""").containsMatchIn(t) -> {
                val seg = hoje.plusDays((8 - hoje.dayOfWeek.value).toLong())
                AcaoAgendaEd.Listar(seg, seg.plusDays(6), "na semana que vem")
            }
            Regex("""\bsemana\b""").containsMatchIn(t) -> AcaoAgendaEd.Listar(hoje, hoje.plusDays(if (hoje.dayOfWeek.value == 7) 6L else (7 - hoje.dayOfWeek.value).toLong()), "na semana")
            Regex("""\bmes\b""").containsMatchIn(t) -> AcaoAgendaEd.Listar(hoje, hoje.withDayOfMonth(hoje.lengthOfMonth()), "até o fim do mês")
            else -> {
                data(t, hoje, false)?.let { d -> return um(d, "em " + fmt(d)) }
                null
            }
        }
    }

    private fun um(d: LocalDate, rot: String) = AcaoAgendaEd.Listar(d, d, rot)
    fun fmt(d: LocalDate) = "%s %02d/%02d".format(nomeDia(d), d.dayOfMonth, d.monthValue)

    /** Data dita: hoje, amanhã, dd/mm, dia N, dia da semana. [proxima]: se hoje é o dia dito, vai para a semana seguinte. */
    fun data(t: String, hoje: LocalDate, proxima: Boolean): LocalDate? {
        if (Regex("""\bdepois de amanha\b""").containsMatchIn(t)) return hoje.plusDays(2)
        if (Regex("""\bamanha\b""").containsMatchIn(t)) return hoje.plusDays(1)
        if (Regex("""\bhoje\b""").containsMatchIn(t)) return hoje
        Regex("""\b(\d{1,2})/(\d{1,2})(?:/(\d{2,4}))?\b""").find(t)?.let { m ->
            val ano = m.groupValues[3]
            val y = if (ano.isEmpty()) hoje.year else ano.toInt().let { if (it < 100) 2000 + it else it }
            runCatching { LocalDate.of(y, m.groupValues[2].toInt(), m.groupValues[1].toInt()) }.getOrNull()?.let {
                return if (ano.isEmpty() && it.isBefore(hoje)) it.plusYears(1) else it
            }
        }
        Regex("""\bdia (\d{1,2})\b""").find(t)?.let { m ->
            val d = m.groupValues[1].toInt()
            var c = runCatching { hoje.withDayOfMonth(d) }.getOrNull()
            if (c != null && c.isBefore(hoje)) c = runCatching { hoje.plusMonths(1).withDayOfMonth(d) }.getOrNull()
            if (c != null) return c
        }
        for ((nome, dow) in DIAS) {
            if (Regex("""\b$nome(-feira)?\b""").containsMatchIn(t)) {
                var dias = (dow.value - hoje.dayOfWeek.value + 7) % 7
                if (dias == 0 && proxima) dias = 7
                return hoje.plusDays(dias.toLong())
            }
        }
        return null
    }

    /** Hora dita: 15h, 15h30, 15:30, às 3 da tarde, meio-dia... ou null. */
    fun hora(t: String): LocalTime? {
        if (Regex("""\bmeio[- ]?dia\b""").containsMatchIn(t)) return LocalTime.of(12, 0)
        if (Regex("""\bmeia[- ]?noite\b""").containsMatchIn(t)) return LocalTime.of(0, 0)
        val m = Regex("""\b(\d{1,2})\s*(?:h|:|horas?)\s*(\d{2})?\b|\bas\s+(\d{1,2})\b""").find(t) ?: return null
        var h = (m.groupValues[1].ifEmpty { m.groupValues[3] }).toInt()
        var mi = m.groupValues[2].ifEmpty { "0" }.toInt()
        if (Regex("""\be meia\b""").containsMatchIn(t) && mi == 0) mi = 30
        if (Regex("""\bda (tarde|noite)\b""").containsMatchIn(t) && h in 1..11) h += 12
        if (h > 23 || mi > 59) return null
        return LocalTime.of(h, mi)
    }

    /** Novo horário do compromisso: usa o que foi dito e mantém o resto do horário antigo. */
    fun novoInicio(destino: String, antigo: LocalDateTime, hoje: LocalDate): LocalDateTime? {
        val d = data(norm(destino), hoje, true)
        val h = hora(norm(destino))
        if (d == null && h == null) return null
        return LocalDateTime.of(d ?: antigo.toLocalDate(), h ?: antigo.toLocalTime())
    }

    private val GENERICAS = setOf("compromisso", "reuniao", "evento", "consulta", "encontro", "agendamento", "visita", "de", "do", "da", "dos", "das", "com", "o", "a", "os", "as", "um", "uma", "sobre", "para", "pra")
    /** Palavras da busca (sem acento, sem palavras genéricas). */
    fun palavrasBusca(busca: String): List<String> {
        var t = norm(busca)
        t = t.replace(Regex("""\b(depois de amanha|amanha|hoje|segunda|terca|quarta|quinta|sexta|sabado|domingo)(-feira)?\b"""), " ")
        t = t.replace(Regex("""\b\d{1,2}/\d{1,2}(/\d{2,4})?\b"""), " ")
        t = t.replace(Regex("""\bdia \d{1,2}\b"""), " ")
        t = t.replace(Regex("""\b\d{1,2}\s*(h|:|horas?)\s*\d{0,2}\b"""), " ")
        t = t.replace(Regex("""\b(as|a)\s+\d{1,2}\b"""), " ")
        t = t.replace(Regex("""\b(da|de) (manha|tarde|noite)\b"""), " ")
        return t.split(Regex("[^a-z0-9]+")).filter { it.length >= 2 && it !in GENERICAS }
    }
}

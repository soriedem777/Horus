package com.druk.lmplayground.consorcio

import java.text.Normalizer
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Um compromisso entendido a partir do que o usuário falou ou digitou. */
data class Compromisso(
    val titulo: String,
    val inicio: LocalDateTime,
)

/** Quanto tempo antes do compromisso o usuário quer ser avisado (em minutos). */
object Avisos {
    const val NA_HORA = 0
    const val QUINZE_MIN = 15
    const val UMA_HORA = 60
    const val UM_DIA = 1440

    /** "em 1 hora", "em 15 minutos" – usado no texto do pop-up. */
    fun faltam(min: Int): String = when {
        min <= 0 -> "agora"
        min % 1440 == 0 -> if (min == 1440) "em 1 dia" else "em ${min / 1440} dias"
        min % 60 == 0 -> if (min == 60) "em 1 hora" else "em ${min / 60} horas"
        else -> "em $min minutos"
    }

    fun rotulo(min: Int): String = when (min) {
        0 -> "na hora"
        15 -> "15 minutos antes"
        30 -> "30 minutos antes"
        60 -> "1 hora antes"
        120 -> "2 horas antes"
        1440 -> "1 dia antes"
        2880 -> "2 dias antes"
        else -> if (min % 1440 == 0) "${min / 1440} dias antes"
        else if (min % 60 == 0) "${min / 60} horas antes" else "$min minutos antes"
    }
}

/** Entende pedidos de lembrete/compromisso em português, sem IA (rápido, offline e exato). */
object AgendaComando {

    fun normalizar(s: String): String =
        Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("""\p{M}+"""), "")

    private val gatilho = Regex(
        """\blembr|\bcompromisso|\bagenda\b|\bagendar|\bmarc(?:a|ar|e)\b|\breuniao\b|\bavis(?:a|e|ar)\b"""
    )

    fun ehPedidoDeAgenda(texto: String): Boolean = gatilho.containsMatchIn(normalizar(texto))

    private val diasSemana = mapOf(
        "segunda" to DayOfWeek.MONDAY, "terca" to DayOfWeek.TUESDAY, "quarta" to DayOfWeek.WEDNESDAY,
        "quinta" to DayOfWeek.THURSDAY, "sexta" to DayOfWeek.FRIDAY, "sabado" to DayOfWeek.SATURDAY,
        "domingo" to DayOfWeek.SUNDAY,
    )
    private val meses = listOf(
        "janeiro", "fevereiro", "marco", "abril", "maio", "junho",
        "julho", "agosto", "setembro", "outubro", "novembro", "dezembro",
    )

    data class Resultado(val compromisso: Compromisso? = null, val faltou: String? = null)

    /** Interpreta "amanhã às 10 com o fulano", "dia 15 às 14h30 reunião", etc. */
    fun interpretar(texto: String, agora: LocalDateTime): Resultado {
        val orig = " " + texto.lowercase(Locale.ROOT) + " "
        var t = " " + normalizar(texto) + " "

        // Troca por espaços do MESMO tamanho, para o título poder voltar com acento.
        fun brancos(r: Regex) { t = r.replace(t) { " ".repeat(it.value.length) } }
        fun tira(r: Regex): MatchResult? {
            val m = r.find(t) ?: return null
            t = t.replaceRange(m.range, " ".repeat(m.value.length))
            return m
        }

        // ---------- avisos falados junto ("um dia antes e 1 hora antes") ----------
        brancos(Regex("""\b(?:e\s+)?(?:depois\s+)?(?:tambem\s+)?(?:me\s+lembr\w*\s+)?(?:\d+|um|uma|dois|duas|tres)\s*(?:dias?|horas?|h|minutos?|min)\s+antes\b"""))
        brancos(Regex("""\b(?:e\s+)?(?:tambem\s+)?meia hora antes\b|\bna vespera\b|\bna hora\b"""))
        brancos(Regex(","))

        // ---------- hora ----------
        var hora: LocalTime? = null
        tira(Regex("""\bmeio[- ]?dia\b"""))?.let { hora = LocalTime.of(12, 0) }
        if (hora == null) tira(Regex("""\bmeia[- ]?noite\b"""))?.let { hora = LocalTime.of(0, 0) }
        if (hora == null) {
            tira(Regex("""\b(?:as|a|ate as)?\s*(\d{1,2})\s*(?:h|:|horas?)\s*(\d{2})?\b|\b(?:as)\s+(\d{1,2})\b"""))?.let { m ->
                val h = (m.groupValues[1].ifEmpty { m.groupValues[3] }).toInt()
                val mi = m.groupValues[2].ifEmpty { "0" }.toInt()
                if (h in 0..23 && mi in 0..59) hora = LocalTime.of(h, mi)
            }
        }
        if (hora != null) {
            tira(Regex("""\be\s+meia\b"""))?.let { hora = hora!!.withMinute(30) }
        }
        tira(Regex("""\bda (tarde|noite)\b"""))?.let { m ->
            hora?.let { if (it.hour in 1..11) hora = it.plusHours(12) }
        }
        tira(Regex("""\bda manha\b"""))

        // ---------- data ----------
        var data: LocalDate? = null
        val hoje = agora.toLocalDate()
        tira(Regex("""\bdepois de amanha\b"""))?.let { data = hoje.plusDays(2) }
        if (data == null) tira(Regex("""\bamanha\b"""))?.let { data = hoje.plusDays(1) }
        if (data == null) tira(Regex("""\bhoje\b"""))?.let { data = hoje }
        if (data == null) {
            tira(Regex("""\b(\d{1,2})/(\d{1,2})(?:/(\d{2,4}))?\b"""))?.let { m ->
                val d = m.groupValues[1].toInt()
                val mo = m.groupValues[2].toInt()
                val ano = m.groupValues[3]
                val y = if (ano.isEmpty()) hoje.year else ano.toInt().let { if (it < 100) 2000 + it else it }
                runCatching { LocalDate.of(y, mo, d) }.getOrNull()?.let {
                    data = if (ano.isEmpty() && it.isBefore(hoje)) it.plusYears(1) else it
                }
            }
        }
        if (data == null) {
            val mesRx = meses.joinToString("|")
            tira(Regex("""\bdia\s+(\d{1,2})\s+de\s+($mesRx)\b"""))?.let { m ->
                val d = m.groupValues[1].toInt()
                val mo = meses.indexOf(m.groupValues[2]) + 1
                runCatching { LocalDate.of(hoje.year, mo, d) }.getOrNull()?.let {
                    data = if (it.isBefore(hoje)) it.plusYears(1) else it
                }
            }
        }
        if (data == null) {
            tira(Regex("""\bdia\s+(\d{1,2})\b"""))?.let { m ->
                val d = m.groupValues[1].toInt()
                var cand = runCatching { hoje.withDayOfMonth(d) }.getOrNull()
                if (cand != null && cand.isBefore(hoje)) cand = runCatching { hoje.plusMonths(1).withDayOfMonth(d) }.getOrNull()
                data = cand
            }
        }
        if (data == null) {
            for ((nome, dow) in diasSemana) {
                tira(Regex("""\b$nome(?:-feira)?\b(?:\s+(?:que vem|proxima))?""")) ?: continue
                var dias = (dow.value - hoje.dayOfWeek.value + 7) % 7
                if (dias == 0) dias = 7
                data = hoje.plusDays(dias.toLong())
                break
            }
        }

        // ---------- título ----------
        brancos(Regex("""\b(?:horus|jarvis|isis)\b"""))
        brancos(Regex("""\b(?:me\s+)?(?:lembr[ae]r?|lembre|avis[ae]r?|marc[ae]r?|agend[ae]r?|coloque|coloca|ponha|poe|salve|anote|anota|anotar|registre|registra|crie|cria|adicione|adiciona)\b"""))
        brancos(Regex("""\b(?:que|eu|tenho|tem|um|uma|na|no|minha|minhas|meu|meus|google|agenda|agendas|lembrete|pop-?up|para|pra|de|do|da|as|a|e|amanha|hoje|ate)\b"""))

        fun colapsa(x: String) = x.replace(Regex("""\s+"""), " ").trim()
        val alinhado = orig.length == t.length
        val brutoN = colapsa(t)
        val bruto = if (alinhado) colapsa(String(CharArray(t.length) { i -> if (t[i] == ' ') ' ' else orig[i] })) else brutoN
        fun cap(w: String) = w.replaceFirstChar { it.uppercase() }

        val com = Regex("""\bcom\s+(?:o\s+|a\s+)?([a-z][a-z ]{1,40}?)$""").find(brutoN)
        val titulo = when {
            com != null -> {
                val g = com.groups[1]!!.range
                val pessoa = bruto.substring(g.first, g.last + 1).split(" ").joinToString(" ") { cap(it) }
                val antes = bruto.substring(0, com.range.first).trim()
                (if (antes.isBlank()) "Compromisso" else cap(antes)) + " com " + pessoa
            }
            bruto.isNotBlank() -> {
                val palavras = bruto.split(" ")
                val sem = palavras.filter { normalizar(it) != "compromisso" }
                cap((if (sem.isNotEmpty()) sem else palavras).joinToString(" "))
            }
            else -> "Compromisso"
        }

        if (data == null && hora == null) return Resultado(faltou = "Me diga o dia e a hora. Exemplo: amanhã às 10h.")
        if (data == null) {
            val cand = LocalDateTime.of(hoje, hora!!)
            data = if (cand.isAfter(agora)) hoje else hoje.plusDays(1)
        }
        if (hora == null) return Resultado(faltou = "Que horas? Exemplo: às 10h ou 14h30.")
        return Resultado(compromisso = Compromisso(titulo, LocalDateTime.of(data, hora)))
    }

    /** Entende "um dia antes e 1 hora antes", "15 minutos", "na hora", "nenhum". */
    fun interpretarAvisos(texto: String, exigirAntes: Boolean = false): List<Int>? {
        val t = normalizar(texto)
        if (Regex("""\bnenhum|\bsem (?:aviso|lembrete)|\bnao precisa|\bso (?:o )?compromisso""").containsMatchIn(t)) return emptyList()
        if (exigirAntes && !Regex("""\bantes\b|\bna hora\b|\bvespera\b""").containsMatchIn(t)) return null
        val out = linkedSetOf<Int>()
        val num = mapOf("um" to 1, "uma" to 1, "dois" to 2, "duas" to 2, "tres" to 3)
        fun n(s: String): Int? = s.toIntOrNull() ?: num[s]
        Regex("""\b(\d+|um|uma|dois|duas|tres)\s*(?:dias?)\b""").findAll(t).forEach { m -> n(m.groupValues[1])?.let { out += it * 1440 } }
        Regex("""\b(\d+|um|uma|duas|dois|tres)\s*(?:horas?|h)\b""").findAll(t).forEach { m -> n(m.groupValues[1])?.let { out += it * 60 } }
        Regex("""\b(\d+)\s*(?:minutos?|min)\b""").findAll(t).forEach { m -> out += m.groupValues[1].toInt() }
        if (Regex("""\bmeia hora\b""").containsMatchIn(t)) out += 30
        if (Regex("""\bna hora\b|\bno horario\b|\bnessa hora\b""").containsMatchIn(t)) out += 0
        if (Regex("""\bvespera\b""").containsMatchIn(t)) out += 1440
        return if (out.isEmpty()) null else out.sortedDescending()
    }

    private val fmtData = DateTimeFormatter.ofPattern("EEEE, dd/MM 'às' HH:mm", Locale.forLanguageTag("pt-BR"))
    fun descrever(c: Compromisso): String = fmtData.format(c.inicio)
}

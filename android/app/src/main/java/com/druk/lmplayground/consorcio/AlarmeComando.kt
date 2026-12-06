package com.druk.lmplayground.consorcio

import java.text.Normalizer

sealed class AcaoRelogio {
    data class Alarme(val hora: Int, val minuto: Int, val rotulo: String) : AcaoRelogio()
    data class Timer(val segundos: Int, val rotulo: String) : AcaoRelogio()
    data class AbrirApp(val nome: String) : AcaoRelogio()
}

/** Entende alarme, timer e "abre o app…". Puro, sem Android. */
object AlarmeComando {

    private fun norm(s: String) =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    private val ABRIR = Regex("""^(horus[ ,]*)?(abre|abrir|abra|inicia|iniciar|inicie|executa|execute)( o| a| os| as)?( aplicativo| app| programa)?( do| da)? (.+)$""")
    private val TIMER_PAL = Regex("""\b(timer|temporizador|cronometro|contagem regressiva)\b""")
    private val ALARME_PAL = Regex("""\b(alarme|despertador|me acorda|me acorde|me desperta|me desperte|acorda eu)\b""")

    fun interpretar(texto: String): AcaoRelogio? {
        val n = norm(texto.trim().trimEnd('.', '!')).replace(Regex("\\s+"), " ").trim()
        if (n.isEmpty()) return null

        if (TIMER_PAL.containsMatchIn(n)) {
            val seg = duracao(n) ?: return null
            if (seg <= 0 || seg > 24 * 3600) return null
            return AcaoRelogio.Timer(seg, "Horus")
        }
        if (ALARME_PAL.containsMatchIn(n)) {
            val h = hora(n) ?: return null
            return AcaoRelogio.Alarme(h.first, h.second, "Horus")
        }
        ABRIR.matchEntire(n)?.let { m ->
            val nome = m.groupValues[6].trim()
            if (nome.isNotEmpty() && nome.split(" ").size <= 4) return AcaoRelogio.AbrirApp(nome)
        }
        return null
    }

    private fun numero(s: String): Int? = when (s) {
        "um", "uma" -> 1; "dois", "duas" -> 2; "tres" -> 3; "quatro" -> 4; "cinco" -> 5
        "seis" -> 6; "sete" -> 7; "oito" -> 8; "nove" -> 9; "dez" -> 10
        "quinze" -> 15; "vinte" -> 20; "trinta" -> 30
        else -> s.toIntOrNull()
    }

    /** Duração em segundos: "10 minutos", "1 hora e 30 minutos", "meia hora", "1h30", "90 segundos". */
    fun duracao(n: String): Int? {
        var total = 0
        var achou = false
        if (Regex("""\bmeia hora\b""").containsMatchIn(n)) { total += 1800; achou = true }
        Regex("""\b(\d+|um|uma|dois|duas|tres|quatro|cinco|seis|sete|oito|nove|dez|quinze|vinte|trinta) ?(horas?|h|minutos?|min|segundos?|seg|s)\b""")
            .findAll(n).forEach { m ->
                val v = numero(m.groupValues[1]) ?: return@forEach
                total += when {
                    m.groupValues[2].startsWith("h") -> v * 3600
                    m.groupValues[2].startsWith("m") -> v * 60
                    else -> v
                }
                achou = true
            }
        Regex("""\b(\d{1,2})h(\d{2})\b""").find(n)?.let { total += it.groupValues[1].toInt() * 3600 + it.groupValues[2].toInt() * 60; achou = true }
        return if (achou) total else null
    }

    /** Hora do dia: "6h30", "6:30", "6 e meia", "7 da noite", "as 5". */
    fun hora(n: String): Pair<Int, Int>? {
        val m = Regex("""\b(\d{1,2})(?:(?:h|:| horas?)(\d{2})?| e meia| e quinze| e quarenta e cinco)?(?: horas?)?\b(?: da (manha|tarde|noite|madrugada))?""")
            .findAll(n).firstOrNull { r ->
                val ctx = n.substring(maxOf(0, r.range.first - 8), r.range.first)
                Regex("""(as|a|para|pras|de|acorda|alarme|despertador) ?$""").containsMatchIn(ctx) || r.value.contains("h") || r.value.contains(":")
            } ?: return null
        var h = m.groupValues[1].toInt()
        var min = m.groupValues[2].takeIf { it.isNotEmpty() }?.toInt() ?: 0
        if (m.value.contains("e meia")) min = 30
        if (m.value.contains("e quinze")) min = 15
        if (m.value.contains("e quarenta e cinco")) min = 45
        when (m.groupValues[3]) {
            "tarde", "noite" -> if (h in 1..11) h += 12
            "madrugada" -> if (h == 12) h = 0
        }
        if (h > 23 || min > 59) return null
        return h to min
    }
}

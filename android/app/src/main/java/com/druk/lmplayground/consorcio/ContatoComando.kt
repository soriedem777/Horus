package com.druk.lmplayground.consorcio

import java.text.Normalizer

sealed class AcaoContato {
    data class Ligar(val alvo: String) : AcaoContato()
    data class Zap(val alvo: String, val texto: String) : AcaoContato()
    data class Sms(val alvo: String, val texto: String) : AcaoContato()
    data class Email(val alvo: String, val assunto: String, val texto: String) : AcaoContato()
}

/** Entende "liga para…", "manda zap para…", "manda e-mail para…". Puro, sem Android. */
object ContatoComando {

    private fun norm(s: String) =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    private val LIGAR = Regex("""^(horus[ ,]*)?(liga|ligar|ligue|telefona|telefone|chama|chamar|chame)( para| pra| pro)( o| a| os| as)? (.+)$""")
    private val MANDAR = Regex("""^(horus[ ,]*)?(manda|mande|mandar|envia|envie|enviar|escreve|escreva|escrever|fala|fale|avisa|avise)\b(.*?)\b(para|pra|pro)( o| a)? (.+)$""")
    private val DELIM = Regex("""(:|,| dizendo | falando | avisando | perguntando | contando | que | assunto )""")

    fun interpretar(texto: String): AcaoContato? {
        val bruto = texto.trim().trimEnd('.', '!')
        val n = norm(bruto).replace(Regex("\\s+"), " ").trim()
        if (n.isEmpty()) return null
        val b = if (norm(bruto).replace(Regex("\\s+"), " ").trim().length == bruto.replace(Regex("\\s+"), " ").trim().length)
            bruto.replace(Regex("\\s+"), " ").trim() else n

        LIGAR.matchEntire(n)?.let { m ->
            val alvo = pedaco(b, n, m.groups[5]!!.range.first)
            return AcaoContato.Ligar(alvo.trim())
        }
        val m = MANDAR.matchEntire(n) ?: return null
        val meio = m.groupValues[3]
        val canal = when {
            Regex("""\b(zap|whats|whatsapp|wpp|zapzap)\b""").containsMatchIn(meio) -> "zap"
            Regex("""\bsms\b""").containsMatchIn(meio) -> "sms"
            Regex("""\be-?mail\b""").containsMatchIn(meio) -> "email"
            Regex("""\b(mensagem|msg|recado)\b""").containsMatchIn(meio) -> "zap"
            else -> return null
        }
        val ini = m.groups[6]!!.range.first
        val resto = n.substring(ini)
        val d = DELIM.find(resto)
        val alvoN: String
        var corpoIni = -1
        var assunto = ""
        if (d != null) {
            alvoN = resto.substring(0, d.range.first)
            corpoIni = ini + d.range.last + 1
            if (d.value.trim() == "assunto") {
                val r2 = n.substring(corpoIni)
                val d2 = Regex("""(:| dizendo | falando | que )""").find(r2)
                if (d2 != null) {
                    assunto = pedaco(b, n, corpoIni).substring(0, d2.range.first).trim()
                    corpoIni += d2.range.last + 1
                } else {
                    assunto = pedaco(b, n, corpoIni).trim(); corpoIni = n.length
                }
            }
        } else alvoN = resto
        val alvo = pedaco(b, n, ini).substring(0, alvoN.length).trim()
        val corpo = (if (corpoIni in 0 until n.length) pedaco(b, n, corpoIni).trim() else "").replace(Regex("^(que|de que) ", RegexOption.IGNORE_CASE), "")
        return when (canal) {
            "zap" -> AcaoContato.Zap(alvo, corpo)
            "sms" -> AcaoContato.Sms(alvo, corpo)
            else -> AcaoContato.Email(alvo, assunto, corpo)
        }
    }

    private fun pedaco(b: String, n: String, de: Int) = if (b.length == n.length) b.substring(de) else n.substring(de)

    /** Número de telefone dentro do texto (com 8 a 13 dígitos), só dígitos; ou null. */
    fun numero(alvo: String): String? {
        val d = alvo.filter { it.isDigit() }
        return if (d.length in 8..13 && alvo.count { it.isLetter() } <= 2) d else null
    }

    fun emailDe(alvo: String): String? =
        Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""").find(alvo)?.value

    /** Põe o DDI do Brasil quando faltar. */
    fun paraZap(num: String): String = when {
        num.length in 10..11 -> "55$num"
        else -> num
    }
}

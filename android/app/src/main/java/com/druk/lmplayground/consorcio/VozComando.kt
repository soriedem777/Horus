package com.druk.lmplayground.consorcio

import java.text.Normalizer

enum class AcaoVoz { FALAR_LIGAR, FALAR_DESLIGAR, CALAR, ESCUTA_LIGAR, ESCUTA_DESLIGAR }

/** Comandos de voz (respostas faladas e modo escuta). Puro, sem Android. */
object VozComando {
    private fun norm(s: String) =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    private val FALAR_ON = Regex("""^(horus[ ,]*)?(fala|fale|falar|le|leia|ler|ativa|ative|liga|ligue|habilita|habilite)( as| minhas| suas| a| as suas)?( respostas| voz| a voz)( em voz alta| falada| faladas)?$|^(horus[ ,]*)?(pode )?(falar|responde|responda) (em voz alta|falando|por voz)$""")
    private val FALAR_OFF = Regex("""^(horus[ ,]*)?(nao fala|nao fale|para de falar as respostas|desliga|desligue|desativa|desative|silencia|silencie)( a| as| suas| minhas)?( respostas| voz| a voz)( faladas)?$|^(horus[ ,]*)?(modo silencioso|modo mudo|sem voz)$""")
    private val CALAR = Regex("""^(horus[ ,]*)?(para|pare|cala|cale|silencio|chega)( de falar| a boca)?( agora)?$|^(horus[ ,]*)?(para|pare) de falar$""")
    private val ESCUTA_ON = Regex("""^(horus[ ,]*)?(ativa|ative|liga|ligue|inicia|inicie|comeca|comece|entra no|modo)( o| a)?( modo)? (escuta|escutar|me escutar|me ouvir|ouvir|chamado)( ativa| ligado| ligada)?$|^(horus[ ,]*)?(fica|fique) (me )?(escutando|ouvindo)$""")
    private val ESCUTA_OFF = Regex("""^(horus[ ,]*)?(desativa|desative|desliga|desligue|para|pare|encerra|encerre|sai do|sair do)( o| a| de)?( modo)? (escuta|escutar|me escutar|me ouvir|ouvir|chamado)( ativa)?$|^(horus[ ,]*)?(para|pare) de (escutar|ouvir)$""")

    fun interpretar(texto: String): AcaoVoz? {
        val n = norm(texto.trim().trimEnd('.', '!', '?')).replace(Regex("\\s+"), " ").trim()
        if (n.isEmpty()) return null
        if (ESCUTA_OFF.matches(n)) return AcaoVoz.ESCUTA_DESLIGAR
        if (ESCUTA_ON.matches(n)) return AcaoVoz.ESCUTA_LIGAR
        if (FALAR_OFF.matches(n)) return AcaoVoz.FALAR_DESLIGAR
        if (FALAR_ON.matches(n)) return AcaoVoz.FALAR_LIGAR
        if (CALAR.matches(n)) return AcaoVoz.CALAR
        return null
    }

    private val CHAMADO = Regex("""^(h?[oó]r[uú]s|horos|oros|h?orus|o rus)\b[ ,.!?:-]*(.*)$""")

    /** Se a frase começa com "Horus", devolve o que vem depois ("" se só chamou). Senão, null. */
    fun chamado(frase: String): String? {
        val n = norm(frase.trim())
        val m = CHAMADO.matchEntire(n) ?: return null
        val resto = m.groupValues[2]
        val i = n.length - resto.length
        return frase.trim().let { if (it.length == n.length) it.substring(i).trim() else resto.trim() }
    }

    /** Tira marcas de formatação e emojis para a voz não ler "asterisco". */
    fun limparParaFala(t: String): String =
        t.replace(Regex("[*_#`>•📄✓—-]{1,}"), " ")
            .replace(Regex("""https?://\S+"""), " link ")
            .replace(Regex("\\s+"), " ").trim()
}

package com.druk.lmplayground.consorcio

import java.text.Normalizer

sealed class AcaoMemoria {
    data class Guardar(val fato: String) : AcaoMemoria()
    object Listar : AcaoMemoria()
    data class Esquecer(val alvo: String) : AcaoMemoria()
    object ApagarTudo : AcaoMemoria()
}

/** Entende pedidos de memória em português. Puro (sem Android), por isso testável. */
object MemoriaComando {

    private fun norm(s: String) =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    private val LISTAR = Regex(
        """^(horus[ ,]*)?(o que (voce )?(sabe|lembra|guardou|tem na memoria)( sobre (mim|a gente))?|(mostra|mostre|lista|liste|ver|veja) (a |minha )?memoria|minha memoria)\??$"""
    )
    private val TUDO = Regex(
        """^(horus[ ,]*)?(apaga|apague|limpa|limpe|esquece|esqueca|zera|zere)( toda| tudo| a| da)?( a)?( minha)? ?(memoria|tudo)( toda)?$"""
    )
    private val ESQUECER = Regex(
        """^(horus[ ,]*)?(esquece|esqueca|apaga|apague|remove|remova|tira|tire)( da memoria)?( que| o item| o numero| o n)? (.+)$"""
    )
    private val GUARDAR = Regex(
        """^(horus[ ,]*)?(guarda|guarde|memoriza|memorize|grava|grave|anota|anote)( isso)?( na memoria)?[:,]? ?(que )?(.+)$"""
    )
    private val LEMBRESE = Regex("""^(horus[ ,]*)?(lembre-se|lembra-se|lembrese|saiba|fique sabendo|fica sabendo)( que)?[:,]? ?(.+)$""")

    /** Texto de cadastro que não deve ir para a memória (cartão, senha...). */
    fun sensivel(fato: String): Boolean {
        val n = norm(fato)
        if (Regex("""\d(?:[ .-]?\d){12,}""").containsMatchIn(n)) return true
        return Regex("""\b(senha|password|cvv|cartao de credito|token)\b""").containsMatchIn(n)
    }

    fun interpretar(texto: String): AcaoMemoria? {
        val bruto = texto.trim().trimEnd('.', '!')
        val n = norm(bruto).replace(Regex("\\s+"), " ").trim()
        if (n.isEmpty()) return null
        if (LISTAR.matches(n)) return AcaoMemoria.Listar
        if (TUDO.matches(n)) return AcaoMemoria.ApagarTudo

        // "guarda ..." só vale com "na memória" ou "que", para não confundir com outros pedidos
        GUARDAR.matchEntire(n)?.let { m ->
            val temMem = m.groupValues[4].isNotEmpty()
            val temQue = m.groupValues[5].isNotEmpty()
            val verbo = m.groupValues[2]
            val forte = verbo.startsWith("memoriz") || (verbo.startsWith("anot") && temMem) || temMem || temQue
            if (forte) return AcaoMemoria.Guardar(recuperar(bruto, m.groups[6]!!.value))
        }
        LEMBRESE.matchEntire(n)?.let { return AcaoMemoria.Guardar(recuperar(bruto, it.groups[4]!!.value)) }

        ESQUECER.matchEntire(n)?.let { m ->
            val v = m.groupValues[2]
            val temMem = m.groupValues[3].isNotEmpty()
            val alvo = m.groups[5]!!.value.trim()
            // "apaga" sozinho é ambíguo (pode ser outra coisa): exige "da memória", ou verbo esquecer
            if (temMem || v.startsWith("esque")) return AcaoMemoria.Esquecer(recuperar(bruto, alvo))
        }
        return null
    }

    /** Devolve o final do texto original (com acentos e maiúsculas) que corresponde ao trecho normalizado. */
    private fun recuperar(bruto: String, trechoNorm: String): String {
        val b = bruto.trim()
        val bn = norm(b)
        if (bn.length == b.length) {
            val i = bn.lastIndexOf(trechoNorm)
            if (i >= 0) return b.substring(i).trim()
        }
        return trechoNorm.trim()
    }
}

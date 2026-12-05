package com.druk.lmplayground.consorcio

import java.text.Normalizer
import java.util.Locale

/** O que o usuário pediu, já entendido a partir do texto digitado ou falado. */
data class Pedido(
    val grupo: String? = null,
    val codigoCarta: String? = null,
    val credito: Double? = null,
    val valorEmMaos: Double? = null,
    val prazo: Int? = null,
    val embutidoPct: Double? = null,
    val proprioPct: Double? = null,
    val lanceMaximo: Boolean = false,
    val semLance: Boolean = false,
    val mesContemplacao: Int? = null,
    val cotas: Int? = null,
    val imovel: Boolean = false,
    val querLista: Boolean = false,
    val duvida: String? = null,
) {
    val temLance: Boolean
        get() = embutidoPct != null || proprioPct != null || lanceMaximo
}

/** Entende pedidos em português, sem usar IA (por isso é rápido e exato). */
object ConsorcioComando {

    private val separadores = Regex("""\s+e\s+|\s*[,;+]\s*|\s+mais\s+|\s+com\s+""")

    fun normalizar(s: String): String =
        Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("""\p{M}+"""), "")
            .replace(Regex("""\s*(?:por\s*cento|porcento|percento)"""), "%")

    fun interpretar(texto: String, grupos: List<Grupo>): Pedido {
        val t = normalizar(texto)
        val sb = StringBuilder(t)
        fun apagar(r: IntRange) {
            for (i in r) sb.setCharAt(i, ' ')
        }

        // grupo (aceita "grupo 7759", "grupo 7.759", "grupo 707", ou só "no 7759")
        var grupo: String? = null
        val conhecidos = grupos.map { it.numero }
        fun acha(n: String): String? {
            val d = n.replace(".", "")
            return conhecidos.firstOrNull { it == d || it.trimStart('0') == d.trimStart('0') }
        }
        Regex("""grupos?\s*(?:n[o.]*\s*)?(\d{1,2}\.?\d{3}|\d{3,4})\b""").find(t)?.let {
            grupo = acha(it.groupValues[1]) ?: it.groupValues[1].replace(".", "")
            apagar(it.range)
        }
        if (grupo == null) {
            for (m in Regex("""\b(?:no|na|do|da|de|em)\s+(\d{1,2}\.?\d{3}|\d{3,4})\b""").findAll(t)) {
                val g = acha(m.groupValues[1])
                if (g != null) {
                    grupo = g
                    apagar(m.range)
                    break
                }
            }
        }
        // o número do grupo, repetido em outro lugar da frase, nunca é valor em reais
        if (grupo != null) {
            for (m in Regex("""grupos?\s*(?:n[o.]*\s*)?(\d{1,2}\.?\d{3}|\d{3,4})\b|\b(\d{1,2}\.?\d{3}|\d{3,4})\b""").findAll(t)) {
                val n = m.groupValues[1].ifEmpty { m.groupValues[2] }
                if (acha(n) == grupo) apagar(m.range)
            }
        }

        // código da carta (ex.: a606, 6238) — só os que existem nas tabelas
        var codigo: String? = null
        val codigos = grupos.flatMap { g -> g.cartas.map { it.codigo.lowercase(Locale.ROOT) } }.distinct()
        for (c in codigos) {
            val m = Regex("""\b${Regex.escape(c)}\b""").find(sb.toString()) ?: continue
            if (codigo == null) codigo = c
            apagar(m.range)
        }

        // mês de contemplação
        var mes: Int? = null
        val rContemp = Regex("""contemplad[oa]\s*(?:no|em|na|do)?\s*(?:mes\s*)?(?:n[o.]*\s*)?(\d{1,3})\b""")
        val rMes = Regex("""\bmes\s*(?:n[o.]*\s*)?(\d{1,3})\b""")
        (rContemp.find(sb.toString()) ?: rMes.find(sb.toString()))?.let {
            mes = it.groupValues[1].toInt()
            apagar(it.range)
        }

        // prazo
        var prazo: Int? = null
        Regex("""prazo\s*(?:de|em)?\s*(\d{2,3})\b""").find(sb.toString())?.let {
            prazo = it.groupValues[1].toInt()
            apagar(it.range)
        }
        if (prazo == null) {
            Regex("""(\d{2,3})\s*(?:meses|parcelas|x)\b""").find(sb.toString())?.let {
                prazo = it.groupValues[1].toInt()
                apagar(it.range)
            }
        }

        // quantidade de cotas
        var cotas: Int? = null
        Regex("""(\d+)\s*cotas?\b""").find(sb.toString())?.let {
            cotas = it.groupValues[1].toInt()
            apagar(it.range)
        }

        // percentuais: cada um é ligado à sua própria "frase" (separada por e , + com)
        val lanceMax = Regex("""\bteto\b|lance maximo|maximo (?:do|de) lance|lance total maximo""").containsMatchIn(t)
        val semLance = Regex("""sem lance|so sorteio|somente sorteio|apenas sorteio""").containsMatchIn(t)
        var emb: Double? = null
        var prop: Double? = null
        var duvida: String? = null
        val seps = separadores.findAll(t).map { it.range }.toList()
        val pcts = Regex("""(\d+(?:[.,]\d+)?)\s*%""").findAll(t).toList()
        for ((idx, m) in pcts.withIndex()) {
            apagar(m.range)
            val valor = m.groupValues[1].replace(',', '.').toDouble() / 100.0
            val ini = (seps.lastOrNull { it.last < m.range.first }?.last ?: -1) + 1
            val fim = seps.firstOrNull { it.first > m.range.last }?.first ?: t.length
            val frase = t.substring(ini, fim)
            val kEmb = Regex("""embut|da cart|do credito""").findAll(frase).map { it.range.first + ini }.toList()
            val kProp = Regex("""bolso|propri|recurso|dinheiro""").findAll(frase).map { it.range.first + ini }.toList()
            fun dist(l: List<Int>) = l.minOfOrNull { if (it < m.range.first) m.range.first - it else it - m.range.last } ?: Int.MAX_VALUE
            val dE = dist(kEmb)
            val dP = dist(kProp)
            val ehEmb = dE < dP
            val ehProp = dP < dE
            when {
                ehEmb && !ehProp -> emb = valor
                ehProp && !ehEmb -> prop = valor
                lanceMax && !ehEmb && !ehProp -> Unit // é só o teto do grupo
                else -> if (duvida == null) {
                    duvida = "O lance de ${pct(valor)} é embutido (tirado da carta) ou recurso próprio " +
                        "(do bolso do cliente)? Me diga e eu simulo."
                }
            }
        }

        // valor em reais (o que sobrar depois de apagar grupo, prazo, %, etc.)
        val emMaos = Regex("""\bmaos?\b|liquid""").containsMatchIn(t)
        var valor: Double? = null
        val resto = sb.toString()
        val rNum = Regex("""(\d{1,3}(?:\.\d{3})+|\d+)(?:,(\d{1,2}))?\s*(milhoes|milhao|mil|k)?\b""")
        for (m in rNum.findAll(resto)) {
            val inteiro = m.groupValues[1].replace(".", "")
            val dec = m.groupValues[2]
            var v = (if (dec.isNotEmpty()) "$inteiro.$dec" else inteiro).toDouble()
            v *= when (m.groupValues[3]) {
                "mil", "k" -> 1_000.0
                "milhao", "milhoes" -> 1_000_000.0
                else -> 1.0
            }
            if (v >= 1000.0) {
                valor = v
                break
            }
        }
        // falado "385" querendo dizer 385 mil
        if (valor == null && Regex("""maos?|carta|credito|precisa|liquid""").containsMatchIn(t)) {
            Regex("""\b(\d{2,3})\b(?!\s*%)""").findAll(resto).firstOrNull()?.let {
                val n = it.groupValues[1].toInt()
                if (n in 10..999) valor = n * 1000.0
            }
        }

        return Pedido(
            grupo = grupo,
            codigoCarta = codigo,
            credito = if (emMaos) null else valor,
            valorEmMaos = if (emMaos) valor else null,
            prazo = prazo,
            embutidoPct = emb,
            proprioPct = prop,
            lanceMaximo = lanceMax && emb == null && prop == null,
            semLance = semLance,
            mesContemplacao = mes,
            cotas = cotas,
            imovel = Regex("""\bimovel\b|\bimoveis\b|\bapartamento\b|\bterreno\b|\bcasa\b""").containsMatchIn(t),
            querLista = Regex("""\blista|\blistar|\bprazos\b|\bopcoes\b|\bquais\b|\btabela""").containsMatchIn(t),
            duvida = duvida,
        )
    }

    private fun pct(v: Double): String {
        val p = v * 100.0
        return if (Math.abs(p - Math.round(p)) < 1e-9) "${Math.round(p)}%" else String.format(Locale.forLanguageTag("pt-BR"), "%.1f%%", p)
    }
}

package com.druk.lmplayground.consorcio

import java.util.Locale
import kotlin.math.abs

/** Uma carta de crédito de um grupo, com a parcela de cada prazo (já inclui taxa e seguro). */
data class Carta(
    val codigo: String,
    val descricao: String,
    val credito: Double,
    val parcelas: Map<Int, Double>,
)

/** Um grupo de consórcio e as regras de lance dele. */
data class Grupo(
    val numero: String,
    val tipo: String,
    val cartas: List<Carta>,
    val lanceMaximo: Double = 0.50,
    val embutidoMaximo: Double = 0.30,
    val proprioMaximo: Double = 0.20,
) {
    val prazos: List<Int>
        get() = cartas.flatMap { it.parcelas.keys }.distinct().sorted()
}

sealed class Simulacao {
    data class Ok(
        val grupo: Grupo,
        val carta: Carta,
        val prazo: Int,
        val mesContemplacao: Int,
        val embutidoPct: Double,
        val proprioPct: Double,
        val lanceEmbutido: Double,
        val lanceProprio: Double,
        val lanceTotal: Double,
        val valorLiquido: Double,
        val parcelaOriginal: Double,
        val parcelasRestantes: Int,
        val abatimento: Double,
        val novaParcela: Double,
    ) : Simulacao()

    data class Erro(val mensagem: String) : Simulacao()
}

/** Uma opção de carta (ou de várias cotas do mesmo grupo) para atingir um crédito. */
data class OpcaoCartas(
    val grupo: Grupo,
    val cartas: List<Carta>,
    val total: Double,
    val diferenca: Double,
)

object ConsorcioEngine {

    private const val EPS = 1e-6

    fun achaGrupo(grupos: List<Grupo>, numero: String): Grupo? =
        grupos.firstOrNull { it.numero == numero.trim() }

    fun achaCarta(grupo: Grupo, codigoOuCredito: String): Carta? {
        val porCodigo = grupo.cartas.firstOrNull { it.codigo.equals(codigoOuCredito.trim(), ignoreCase = true) }
        if (porCodigo != null) return porCodigo
        val valor = codigoOuCredito.trim().replace(".", "").replace(",", ".").toDoubleOrNull() ?: return null
        return grupo.cartas.firstOrNull { abs(it.credito - valor) < EPS }
    }

    /**
     * Regra do prompt:
     *  parcelas restantes = prazo - meses pagos (contemplado no início: prazo - 1)
     *  abatimento = lance total / parcelas restantes
     *  nova parcela = parcela original - abatimento
     * O lance é sempre sobre o crédito da carta; só o embutido reduz o valor em mãos.
     */
    fun simular(
        grupo: Grupo,
        carta: Carta,
        prazo: Int,
        embutidoPct: Double = 0.0,
        proprioPct: Double = 0.0,
        mesContemplacao: Int = 1,
    ): Simulacao {
        val parcelaOriginal = carta.parcelas[prazo]
            ?: return Simulacao.Erro(
                "Esse prazo não existe nesse grupo. Os prazos disponíveis são: " +
                    grupo.prazos.joinToString(", ") + "."
            )
        if (embutidoPct < 0.0 || proprioPct < 0.0) {
            return Simulacao.Erro("Os percentuais de lance não podem ser negativos.")
        }
        if (embutidoPct > grupo.embutidoMaximo + EPS) {
            return Simulacao.Erro(
                "O lance embutido máximo nesse grupo é ${pct(grupo.embutidoMaximo)}."
            )
        }
        if (proprioPct > grupo.proprioMaximo + EPS) {
            return Simulacao.Erro(
                "O recurso próprio máximo nesse grupo é ${pct(grupo.proprioMaximo)}."
            )
        }
        if (embutidoPct + proprioPct > grupo.lanceMaximo + EPS) {
            return Simulacao.Erro("O lance máximo nesse grupo é ${pct(grupo.lanceMaximo)}.")
        }
        if (mesContemplacao < 1 || mesContemplacao >= prazo) {
            return Simulacao.Erro("O mês de contemplação precisa estar entre 1 e ${prazo - 1}.")
        }

        val lanceEmbutido = carta.credito * embutidoPct
        val lanceProprio = carta.credito * proprioPct
        val lanceTotal = lanceEmbutido + lanceProprio
        val restantes = prazo - mesContemplacao
        val abatimento = if (lanceTotal > 0.0) lanceTotal / restantes else 0.0
        val novaParcela = parcelaOriginal - abatimento
        if (novaParcela <= 0.0) {
            return Simulacao.Erro("Com esse lance a parcela zeraria. Revise os valores.")
        }
        val ok = Simulacao.Ok(
            grupo = grupo,
            carta = carta,
            prazo = prazo,
            mesContemplacao = mesContemplacao,
            embutidoPct = embutidoPct,
            proprioPct = proprioPct,
            lanceEmbutido = lanceEmbutido,
            lanceProprio = lanceProprio,
            lanceTotal = lanceTotal,
            valorLiquido = carta.credito - lanceEmbutido,
            parcelaOriginal = parcelaOriginal,
            parcelasRestantes = restantes,
            abatimento = abatimento,
            novaParcela = novaParcela,
        )
        return conferir(ok)
    }

    /** Reconfirmação do cálculo (o "check final" do prompt). */
    private fun conferir(s: Simulacao.Ok): Simulacao {
        val lanceRefeito = s.abatimento * s.parcelasRestantes
        val liquidoRefeito = s.carta.credito - s.carta.credito * s.embutidoPct
        val parcelaRefeita = s.parcelaOriginal - s.abatimento
        val certo = abs(lanceRefeito - s.lanceTotal) < 0.01 &&
            abs(liquidoRefeito - s.valorLiquido) < 0.01 &&
            abs(parcelaRefeita - s.novaParcela) < 0.01 &&
            s.prazo in s.grupo.prazos
        return if (certo) s else Simulacao.Erro("A conferência do cálculo falhou. Refaça a simulação.")
    }

    /** crédito necessário = valor desejado em mãos ÷ (1 − % embutido). */
    fun creditoNecessario(valorEmMaos: Double, embutidoPct: Double): Double =
        valorEmMaos / (1.0 - embutidoPct)

    /** Prazo -> parcela de uma carta, ordenado por prazo. */
    fun prazosDaCarta(carta: Carta): List<Pair<Int, Double>> =
        carta.parcelas.entries.sortedBy { it.key }.map { it.key to it.value }

    /** Grupos que têm uma carta com exatamente esse crédito. */
    fun gruposComCredito(grupos: List<Grupo>, credito: Double): List<Pair<Grupo, Carta>> =
        grupos.flatMap { g ->
            g.cartas.filter { abs(it.credito - credito) < EPS }.map { g to it }
        }

    /**
     * Melhor combinação de cartas do MESMO grupo para atingir [alvo].
     * Critérios: menor diferença absoluta, preferir valor igual ou ligeiramente
     * maior, menor quantidade de cotas. [maxCotas] = 1 usa uma carta só.
     */
    fun melhoresCombinacoes(
        grupos: List<Grupo>,
        alvo: Double,
        maxCotas: Int = 1,
        limite: Int = 5,
    ): List<OpcaoCartas> {
        val todas = mutableListOf<OpcaoCartas>()
        for (g in grupos) {
            val cartas = g.cartas.sortedBy { it.credito }
            fun gera(inicio: Int, escolhidas: List<Carta>) {
                if (escolhidas.isNotEmpty()) {
                    val total = escolhidas.sumOf { it.credito }
                    todas += OpcaoCartas(g, escolhidas, total, abs(total - alvo))
                }
                if (escolhidas.size >= maxCotas) return
                for (i in inicio until cartas.size) gera(i, escolhidas + cartas[i])
            }
            gera(0, emptyList())
        }
        return todas
            .sortedWith(
                compareBy<OpcaoCartas> { it.diferenca }
                    .thenBy { if (it.total + EPS >= alvo) 0 else 1 }
                    .thenBy { it.cartas.size }
            )
            .take(limite)
    }

    // ---------- Formatação (padrão de resposta do usuário) ----------

    private val br: Locale = Locale.forLanguageTag("pt-BR")

    fun moeda(v: Double): String = "R$ " + String.format(br, "%,.2f", v)

    private fun pct(v: Double): String {
        val p = v * 100.0
        return if (abs(p - Math.round(p)) < 1e-9) "${Math.round(p)}%"
        else String.format(br, "%.1f%%", p)
    }

    fun formatar(s: Simulacao): String = when (s) {
        is Simulacao.Erro -> s.mensagem
        is Simulacao.Ok -> formatarOk(s)
    }

    private fun formatarOk(s: Simulacao.Ok): String {
        val sb = StringBuilder()
        sb.append("Simulação: carta de ").append(moeda(s.carta.credito))
            .append(" (Cód. ").append(s.carta.codigo).append(") – Grupo ")
            .append(s.grupo.numero).append("\n\n")
        sb.append("Prazo total: ").append(s.prazo).append(" meses (")
        if (s.mesContemplacao == 1) {
            sb.append("1ª parcela + ").append(s.parcelasRestantes).append(" parcelas restantes)\n")
        } else {
            sb.append("contemplado no mês ").append(s.mesContemplacao).append("; ")
                .append(s.parcelasRestantes).append(" parcelas restantes)\n")
        }
        sb.append("Crédito antes da contemplação: ").append(moeda(s.carta.credito)).append("\n")
        if (s.lanceTotal > 0.0) {
            sb.append("\nComposição do lance (")
                .append(pct(s.embutidoPct + s.proprioPct)).append(" total):\n")
            if (s.embutidoPct > 0.0) {
                sb.append("Lance embutido (").append(pct(s.embutidoPct)).append("): ")
                    .append(moeda(s.lanceEmbutido)).append("\n")
            }
            if (s.proprioPct > 0.0) {
                sb.append("Recurso próprio (").append(pct(s.proprioPct)).append("): ")
                    .append(moeda(s.lanceProprio)).append("\n")
            }
            sb.append("Lance total: ").append(moeda(s.lanceTotal)).append("\n")
            sb.append("\nValor líquido em mãos após contemplação: ")
                .append(moeda(s.valorLiquido)).append("\n")
            sb.append("\nFluxo de parcelas:\n")
            sb.append(if (s.mesContemplacao == 1) "Antes da contemplação (1º mês): " else "Antes da contemplação: ")
                .append(moeda(s.parcelaOriginal)).append("\n")
            sb.append("Após a contemplação (").append(s.parcelasRestantes)
                .append(" meses restantes): ").append(moeda(s.novaParcela))
        } else {
            sb.append("\nSem lance. Parcela: ").append(moeda(s.parcelaOriginal))
        }
        return sb.toString()
    }
}

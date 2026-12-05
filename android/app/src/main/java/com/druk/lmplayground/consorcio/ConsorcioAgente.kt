package com.druk.lmplayground.consorcio

import kotlin.math.abs

/**
 * Recebe o que o usuário escreveu e devolve a resposta pronta para copiar e enviar ao cliente.
 * Só usa as tabelas e as regras do prompt: o regulamento NÃO entra aqui (só em perguntas explícitas).
 */
object ConsorcioAgente {

    private const val PERGUNTA_LANCE = "Você pretende dar lance ou entrar só no sorteio?"
    private const val AJUDA =
        "Me diga o que você precisa. Exemplos:\n" +
            "• grupo 6907 carta 140 mil 90 meses 30% embutido\n" +
            "• preciso de 100 mil na mão com 30% embutido\n" +
            "• lista os prazos da carta de 100 mil\n" +
            "• carta 48 mil 80 meses 30% embutido e 20% do bolso\n" +
            "• carta A606 70 meses 30% embutido contemplado no mês 5"

    fun responder(texto: String, grupos: List<Grupo> = ConsorcioGrupos.padrao): String {
        val p = ConsorcioComando.interpretar(texto, grupos)
        p.duvida?.let { return it }

        val ehImovel = p.imovel || (p.grupo == null && (p.prazo ?: 0) >= 150)
        var alvo = grupos.filter { it.tipo != "imovel" }
        if (ehImovel) {
            alvo = grupos.filter { it.tipo == "imovel" }
            if (alvo.isEmpty()) {
                return "Ainda não tenho tabelas de grupos de imóvel cadastradas. " +
                    "Anexe as tabelas (por exemplo, dos grupos 0707 e 0714) para eu simular."
            }
        }
        if (p.grupo != null) {
            val g = ConsorcioEngine.achaGrupo(grupos, p.grupo)
                ?: return "Esse grupo não existe nas tabelas que tenho. Os grupos disponíveis são: " +
                    grupos.joinToString(", ") { it.numero } + "."
            alvo = listOf(g)
        }

        if (p.grupo != null && p.querLista && p.credito == null && p.codigoCarta == null && p.valorEmMaos == null) {
            val g = alvo.first()
            return "Grupo ${g.numero} – prazos: ${g.prazos.joinToString(", ")} meses\n\n" +
                g.cartas.joinToString("\n") { c ->
                    "• ${c.codigo} – ${ConsorcioEngine.moeda(c.credito)}: " +
                        c.parcelas.entries.sortedBy { it.key }.joinToString(" | ") { "${it.key}x ${ConsorcioEngine.moeda(it.value)}" }
                }
        }
        if (p.valorEmMaos != null) return emMaos(p, p.valorEmMaos, alvo)
        if (p.cotas != null && p.cotas > 1 && p.credito != null) return combinacao(p, p.credito, p.cotas, alvo)

        if (p.codigoCarta == null && p.credito == null) {
            if (p.grupo != null || p.temLance || p.prazo != null) return faltaCarta(p, alvo)
            return AJUDA
        }

        val achados = mutableListOf<Pair<Grupo, Carta>>()
        for (g in alvo) {
            val c = when {
                p.codigoCarta != null -> g.cartas.firstOrNull { it.codigo.equals(p.codigoCarta, true) }
                else -> g.cartas.firstOrNull { abs(it.credito - p.credito!!) < 0.5 }
            }
            if (c != null) achados += g to c
        }
        if (achados.isEmpty()) return semCarta(p, alvo)

        val blocos = achados.map { (g, c) -> blocoCarta(p, g, c) }
        val rodape = if (!p.temLance && !p.semLance) "\n\n$PERGUNTA_LANCE" else ""
        return blocos.joinToString("\n\n———\n\n") + rodape
    }

    private fun faltaCarta(p: Pedido, alvo: List<Grupo>): String {
        val sb = StringBuilder("Entendi o pedido, só falta eu saber a carta.\n")
        if (p.temLance) sb.append("Lance: ")
            .append(listOfNotNull(
                p.embutidoPct?.let { "${(it * 100).toInt()}% embutido" },
                p.proprioPct?.let { "${(it * 100).toInt()}% do bolso" },
                if (p.lanceMaximo) "teto do grupo" else null,
            ).joinToString(" + ")).append("\n")
        sb.append("\nQual o crédito da carta (ou o valor que o cliente quer na mão)? Cartas disponíveis:\n")
        for (g in alvo.take(3)) {
            sb.append("\nGrupo ${g.numero} (prazos ${g.prazos.joinToString(", ")}):\n")
            sb.append(g.cartas.joinToString(", ") { ConsorcioEngine.moeda(it.credito) })
            sb.append("\n")
        }
        if (alvo.size > 3) sb.append("\n(e mais ${alvo.size - 3} grupos; diga o número do grupo)\n")
        if (p.prazo == null) sb.append("\nTambém me diga o prazo em meses.")
        return sb.toString().trimEnd()
    }

    private fun lanceDoGrupo(p: Pedido, g: Grupo): Pair<Double, Double> {
        val emb = p.embutidoPct ?: if (p.lanceMaximo) g.embutidoMaximo else 0.0
        val prop = p.proprioPct ?: if (p.lanceMaximo) g.proprioMaximo else 0.0
        return emb to prop
    }

    private fun blocoCarta(p: Pedido, g: Grupo, c: Carta): String {
        val (emb, prop) = lanceDoGrupo(p, g)
        if (p.prazo != null) {
            val s = ConsorcioEngine.simular(g, c, p.prazo, emb, prop, p.mesContemplacao ?: 1)
            return if (s is Simulacao.Erro) "Grupo ${g.numero}: ${s.mensagem}" else ConsorcioEngine.formatar(s)
        }
        val sb = StringBuilder()
        sb.append("Grupo ${g.numero} – carta ${c.codigo} (${ConsorcioEngine.moeda(c.credito)}):\n")
        val temLance = emb + prop > 0.0
        for ((prazo, parcela) in ConsorcioEngine.prazosDaCarta(c)) {
            sb.append("• $prazo meses: ${ConsorcioEngine.moeda(parcela)}")
            if (temLance) {
                val s = ConsorcioEngine.simular(g, c, prazo, emb, prop, p.mesContemplacao ?: 1)
                if (s is Simulacao.Ok) sb.append(" → após contemplação ${ConsorcioEngine.moeda(s.novaParcela)}")
            }
            sb.append("\n")
        }
        sb.append("Qual prazo você quer simular?")
        return sb.toString()
    }

    private fun semCarta(p: Pedido, alvo: List<Grupo>): String {
        val sb = StringBuilder()
        if (p.codigoCarta != null) {
            sb.append("Essa carta não existe nesse grupo específico. Posso te mostrar as opções reais disponíveis.\n")
        } else {
            sb.append("Esse valor não existe nesse grupo específico. Posso te mostrar as opções reais disponíveis.\n")
        }
        for (g in alvo) {
            sb.append("\nGrupo ${g.numero} (prazos: ${g.prazos.joinToString(", ")}):\n")
            sb.append(g.cartas.sortedBy { it.credito }.joinToString(" | ") {
                "${it.codigo} ${ConsorcioEngine.moeda(it.credito)}"
            })
        }
        return sb.toString()
    }

    private fun combinar(cartas: List<Carta>): Carta {
        if (cartas.size == 1) return cartas[0]
        val prazos = cartas.map { it.parcelas.keys }.reduce { a, b -> a.intersect(b) }
        return Carta(
            codigo = cartas.joinToString(" + ") { it.codigo },
            descricao = "Junção de ${cartas.size} cotas",
            credito = cartas.sumOf { it.credito },
            parcelas = prazos.associateWith { pz -> cartas.sumOf { it.parcelas.getValue(pz) } },
        )
    }

    private fun emMaos(p: Pedido, valor: Double, alvo: List<Grupo>): String {
        val maxCotas = p.cotas ?: 1
        val todas = mutableListOf<Triple<OpcaoCartas, Double, Double>>() // opção, emb, prop
        for (g in alvo) {
            val (emb, prop) = lanceDoGrupo(p, g)
            val necessario = ConsorcioEngine.creditoNecessario(valor, emb)
            for (o in ConsorcioEngine.melhoresCombinacoes(listOf(g), necessario, maxCotas, 3)) {
                todas += Triple(o, emb, prop)
            }
        }
        if (todas.isEmpty()) return semCarta(p, alvo)
        val melhores = todas
            .sortedWith(compareBy({ abs(it.first.total * (1 - it.second) - valor) }, { it.first.cartas.size }))
            .take(3)

        val sb = StringBuilder()
        sb.append("Para você receber aproximadamente ${ConsorcioEngine.moeda(valor)} na mão")
        if (!p.temLance) sb.append(" (sem lance embutido, o crédito é igual ao valor em mãos)")
        sb.append(":\n")
        melhores.forEachIndexed { i, (o, emb, _) ->
            sb.append("\nOpção ${i + 1} – Grupo ${o.grupo.numero}\n")
            if (o.cartas.size == 1) {
                sb.append("Carta: " + ConsorcioEngine.moeda(o.total) + " (" + o.cartas[0].codigo + ")\n")
            } else {
                sb.append("Cartas: " + o.cartas.joinToString(" + ") { ConsorcioEngine.moeda(it.credito) } +
                    " = " + ConsorcioEngine.moeda(o.total) + " (" + o.cartas.joinToString(", ") { it.codigo } + ")\n")
            }
            sb.append("Após lance embutido: valor liberado aproximado: " +
                ConsorcioEngine.moeda(o.total * (1 - emb)) + "\n")
        }
        if (p.prazo != null) {
            val (o, emb, prop) = melhores.first()
            val s = ConsorcioEngine.simular(o.grupo, combinar(o.cartas), p.prazo, emb, prop, p.mesContemplacao ?: 1)
            sb.append("\nSimulação da Opção 1:\n")
            sb.append(if (s is Simulacao.Erro) s.mensagem else ConsorcioEngine.formatar(s))
        } else {
            sb.append("\nQual prazo você quer simular?")
        }
        if (!p.temLance && !p.semLance) sb.append("\n\n$PERGUNTA_LANCE")
        return sb.toString().trimEnd()
    }

    private fun combinacao(p: Pedido, credito: Double, cotas: Int, alvo: List<Grupo>): String {
        val opcoes = ConsorcioEngine.melhoresCombinacoes(alvo, credito, cotas, 60)
            .filter { it.cartas.size == cotas && abs(it.total - credito) < 0.5 }
            .take(3)
        if (opcoes.isEmpty()) {
            return "Não encontrei uma combinação de $cotas cotas do mesmo grupo que some " +
                "${ConsorcioEngine.moeda(credito)}. Posso te mostrar as opções reais disponíveis."
        }
        val blocos = opcoes.map { o ->
            val c = combinar(o.cartas)
            "Junção de $cotas cotas – ${o.cartas.joinToString(" + ") { it.codigo }}\n" + blocoCarta(p, o.grupo, c)
        }
        val rodape = if (!p.temLance && !p.semLance) "\n\n$PERGUNTA_LANCE" else ""
        return blocos.joinToString("\n\n———\n\n") + rodape
    }
}

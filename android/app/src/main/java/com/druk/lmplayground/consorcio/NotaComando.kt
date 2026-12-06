package com.druk.lmplayground.consorcio

import java.text.Normalizer

sealed class AcaoNota {
    data class AddNota(val texto: String) : AcaoNota()
    data class AddTarefa(val texto: String) : AcaoNota()
    object ListarTarefas : AcaoNota()
    object ListarNotas : AcaoNota()
    data class Concluir(val n: Int) : AcaoNota()
    data class ApagarTarefa(val n: Int) : AcaoNota()
    data class ApagarNota(val n: Int) : AcaoNota()
    object LimparFeitas : AcaoNota()
}

/** Entende pedidos de notas e tarefas. Puro (sem Android). */
object NotaComando {

    private fun norm(s: String) =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    private val NOTA = Regex("""^(horus[ ,]*)?(anota|anote|escreve|escreva|salva|salve|cria|crie|faz|faca|nova|novo)( uma| a| um)?( nova)?( nota)?( que| isso)?[:,]? ?(.+)$""")
    private val TAREFA = Regex("""^(horus[ ,]*)?(adiciona|adicione|acrescenta|acrescente|coloca|coloque|bota|inclui|inclua|cria|crie|nova|novo|anota|anote)( uma| um| a)?( nova)? tarefa( que| de)?[:,]? ?(.+)$""")
    private val TAREFA_FIM = Regex("""^(horus[ ,]*)?(adiciona|adicione|acrescenta|acrescente|coloca|coloque|bota|inclui|inclua) (.+) (na|nas|a|as|na minha|nas minhas) (lista de )?tarefas?$""")
    private val TAREFA_DOIS_PONTOS = Regex("""^tarefa[:,] ?(.+)$""")
    private val LISTA_T = Regex("""^(horus[ ,]*)?((quais (sao )?)?(minhas |as |a )?tarefas( pendentes)?|(mostra|mostre|lista|liste|ver|veja)( as| minhas| a)?( lista de)? tarefas( pendentes)?|lista de tarefas|o que (ainda )?falta fazer)\??$""")
    private val LISTA_N = Regex("""^(horus[ ,]*)?((quais (sao )?)?(minhas |as )?notas|(mostra|mostre|lista|liste|ver|veja)( as| minhas)? notas)\??$""")
    private val CONCLUIR = Regex("""^(horus[ ,]*)?(conclui|conclua|concluir|terminei|finalizei|completei|ja fiz|marca|marque|risca|risque|feito)( a| o)?( tarefa)?( numero| n)? ?(\d+)( como (feita|concluida|pronta))?$""")
    private val APAGAR = Regex("""^(horus[ ,]*)?(apaga|apague|exclui|exclua|remove|remova|deleta|delete|tira|tire)( a| as| o| os)? (tarefa|nota)( numero| n)? ?(\d+)$""")
    private val LIMPAR = Regex("""^(horus[ ,]*)?(apaga|apague|limpa|limpe|remove|remova)( a| as| o| os)? (tarefas (feitas|concluidas|prontas)|feitas)$""")

    fun interpretar(texto: String): AcaoNota? {
        val bruto = texto.trim().trimEnd('.', '!').replace(Regex("\\s+"), " ")
        val n = norm(bruto).trim()
        if (n.isEmpty()) return null
        val mesmo = bruto.length == n.length
        fun orig(g: MatchGroup) = if (mesmo) bruto.substring(g.range.first, g.range.last + 1).trim() else g.value.trim()

        LIMPAR.matchEntire(n)?.let { return AcaoNota.LimparFeitas }
        LISTA_T.matchEntire(n)?.let { return AcaoNota.ListarTarefas }
        LISTA_N.matchEntire(n)?.let { return AcaoNota.ListarNotas }
        CONCLUIR.matchEntire(n)?.let { m ->
            val verbo = m.groupValues[2]
            val temTarefa = m.groupValues[4].isNotEmpty()
            if (temTarefa || verbo in listOf("conclui", "conclua", "concluir", "terminei", "finalizei", "completei", "ja fiz", "feito"))
                return AcaoNota.Concluir(m.groupValues[6].toInt())
        }
        APAGAR.matchEntire(n)?.let { m ->
            val k = m.groupValues[6].toInt()
            return if (m.groupValues[4] == "tarefa") AcaoNota.ApagarTarefa(k) else AcaoNota.ApagarNota(k)
        }
        TAREFA.matchEntire(n)?.let { m -> return AcaoNota.AddTarefa(orig(m.groups[6]!!)) }
        TAREFA_FIM.matchEntire(n)?.let { m -> return AcaoNota.AddTarefa(orig(m.groups[3]!!)) }
        TAREFA_DOIS_PONTOS.matchEntire(n)?.let { m -> return AcaoNota.AddTarefa(orig(m.groups[1]!!)) }
        NOTA.matchEntire(n)?.let { m ->
            val verbo = m.groupValues[2]
            val temNota = m.groupValues[5].isNotEmpty()
            if (temNota || verbo == "anota" || verbo == "anote") return AcaoNota.AddNota(orig(m.groups[7]!!))
        }
        return null
    }
}

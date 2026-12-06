package com.druk.lmplayground.consorcio

import java.text.Normalizer

sealed class AcaoAgente {
    data class Criar(val nome: String, val instrucoes: String) : AcaoAgente()
    data class Usar(val nome: String, val explicito: Boolean) : AcaoAgente()
    object Listar : AcaoAgente()
    object Qual : AcaoAgente()
    object SemAgente : AcaoAgente()
    data class Apagar(val nome: String) : AcaoAgente()
}

/** Comandos para criar, trocar e apagar agentes por assunto. Puro (sem Android). */
object AgenteComando {
    fun norm(s: String) =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").trim()

    private val CRIAR = Regex("""^(horus[ ,]*)?(cria|crie|criar|monta|monte|adiciona|adicione|edita|edite|editar|atualiza|atualize)( um| uma| o| a)?( novo| nova)? (agente|perfil|assistente)( chamado| de| para| do nome)? ?(.+?)\s*[:;] ?(.+)$""")
    private val CRIAR_SEM = Regex("""^(horus[ ,]*)?(cria|crie|criar|monta|monte|adiciona|adicione)( um| uma| o| a)?( novo| nova)? (agente|perfil|assistente)( chamado| de| para| do nome)? (.+)$""")
    private val USAR = Regex("""^(horus[ ,]*)?(usa|use|usar|ativa|ative|troca para|troque para|muda para|mude para|vira|vire|modo|entra no modo)( o| a)?( agente| perfil| modo)? (.+)$""")
    private val LISTAR = Regex("""^(horus[ ,]*)?(meus agentes|(mostra|mostre|lista|liste|ver|veja)( os| meus)? agentes|quais (sao )?(os )?(meus )?agentes( eu tenho| tem)?|agentes)\??$""")
    private val QUAL = Regex("""^(horus[ ,]*)?(qual (e )?(o )?agente ?(eu )?(estou usando|atual|ativo|esta ativo)|agente (atual|ativo)|com qual agente (estou|voce esta) (falando|usando))\??$""")
    private val SEM = Regex("""^(horus[ ,]*)?(sem agente|agente padrao|volta (ao|para o) (normal|padrao)|desativa( o)? agente|desative( o)? agente|modo normal|usa o padrao)$""")
    private val APAGAR = Regex("""^(horus[ ,]*)?(apaga|apague|remove|remova|exclui|exclua|deleta|delete)( o| a)? (agente|perfil) (.+)$""")

    fun interpretar(texto: String): AcaoAgente? {
        val bruto = texto.trim().trimEnd('.', '!').replace(Regex("\\s+"), " ")
        val n = norm(bruto)
        if (n.isEmpty()) return null
        val mesmo = bruto.length == n.length
        fun orig(g: MatchGroup) = if (mesmo) bruto.substring(g.range.first, g.range.last + 1).trim() else g.value.trim()

        if (SEM.matches(n)) return AcaoAgente.SemAgente
        if (QUAL.matches(n)) return AcaoAgente.Qual
        if (LISTAR.matches(n)) return AcaoAgente.Listar
        APAGAR.matchEntire(n)?.let { return AcaoAgente.Apagar(orig(it.groups[5]!!)) }
        CRIAR.matchEntire(n)?.let { return AcaoAgente.Criar(orig(it.groups[7]!!), orig(it.groups[8]!!)) }
        CRIAR_SEM.matchEntire(n)?.let { return AcaoAgente.Criar(orig(it.groups[7]!!), "") }
        USAR.matchEntire(n)?.let { m ->
            val temPalavra = m.groupValues[4].isNotEmpty()
            val nome = orig(m.groups[5]!!)
            if (nome.split(" ").size <= 5) return AcaoAgente.Usar(nome, temPalavra)
        }
        return null
    }
}

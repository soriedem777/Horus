package com.druk.lmplayground.consorcio

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Agentes por assunto: cada um é um "jeito de trabalhar" que você cria, troca, edita e apaga. */
object AgentesHorus {
    private const val ARQUIVO = "agentes_horus.json"
    private const val MAX_INSTR = 700
    private const val MAX_AGENTES = 20
    private val trava = Any()

    data class Agente(val nome: String, val instrucoes: String)
    private data class Estado(val ativo: String?, val agentes: List<Agente>)

    private val PADROES = listOf(
        Agente(
            "Vendedor de consórcio",
            "Você ajuda um vendedor de consórcio da Primo Rossi ABC. Explique com clareza e honestidade, sem enganar o cliente. " +
                "Nunca invente valores, prazos, taxas ou regras: se não tiver o dado, diga que precisa conferir. Respostas curtas, em português do Brasil."
        ),
        Agente("Secretário", "Você é um secretário pessoal. Seja objetivo, organize tarefas e prazos e responda em poucas linhas, em português."),
        Agente("Professor", "Você é um professor paciente. Explique passo a passo, com palavras simples e exemplos do dia a dia, em português."),
    )

    private fun arq(c: Context) = File(c.filesDir, ARQUIVO)

    private fun ler(c: Context): Estado = synchronized(trava) {
        val f = arq(c)
        if (!f.exists()) return Estado(null, PADROES)
        try {
            val o = JSONObject(f.readText())
            val a = o.getJSONArray("agentes")
            Estado(
                o.optString("ativo", "").ifEmpty { null },
                (0 until a.length()).map { val x = a.getJSONObject(it); Agente(x.getString("n"), x.getString("i")) }
            )
        } catch (e: Exception) {
            Estado(null, PADROES)
        }
    }

    private fun gravar(c: Context, e: Estado) = synchronized(trava) {
        val a = JSONArray()
        e.agentes.forEach { a.put(JSONObject().put("n", it.nome).put("i", it.instrucoes)) }
        arq(c).writeText(JSONObject().put("ativo", e.ativo ?: "").put("agentes", a).toString())
    }

    private fun achar(e: Estado, nome: String): Agente? {
        val q = AgenteComando.norm(nome)
        return e.agentes.firstOrNull { AgenteComando.norm(it.nome) == q }
            ?: e.agentes.firstOrNull { AgenteComando.norm(it.nome).contains(q) && q.length >= 3 }
    }

    fun tratar(c: Context, texto: String): String? {
        val acao = AgenteComando.interpretar(texto) ?: return null
        val e = ler(c)
        return when (acao) {
            AcaoAgente.Listar -> "Seus agentes:\n" + e.agentes.joinToString("\n") { (if (it.nome == e.ativo) "▶ " else "• ") + it.nome } +
                "\n\nPara usar: \"usa o agente Secretário\". Para criar: \"cria agente Nome: instruções\". Para voltar ao normal: \"sem agente\"."
            AcaoAgente.Qual -> e.ativo?.let { "Agente ativo: $it." } ?: "Nenhum agente ativo. Estou no modo normal."
            AcaoAgente.SemAgente -> { gravar(c, e.copy(ativo = null)); "Pronto. Voltei ao modo normal, sem agente." }
            is AcaoAgente.Usar -> {
                val ag = achar(e, acao.nome)
                if (ag == null) { if (acao.explicito) "Não achei o agente \"${acao.nome}\". Diga \"meus agentes\" para ver a lista." else null }
                else { gravar(c, e.copy(ativo = ag.nome)); "Agente ativo: ${ag.nome}. A partir de agora respondo nesse jeito. Para voltar ao normal, diga \"sem agente\"." }
            }
            is AcaoAgente.Apagar -> {
                val ag = achar(e, acao.nome)
                if (ag == null) "Não achei o agente \"${acao.nome}\"."
                else {
                    gravar(c, Estado(if (e.ativo == ag.nome) null else e.ativo, e.agentes - ag))
                    "Apaguei o agente ${ag.nome}."
                }
            }
            is AcaoAgente.Criar -> {
                val nome = acao.nome.trim().take(40)
                if (acao.instrucoes.isBlank())
                    return "Para criar, diga o nome e as instruções, assim:\n\"cria agente $nome: explique com clareza e seja breve\"."
                if (MemoriaComando.sensivel(acao.instrucoes)) return "Não coloco senha nem dados de cartão nas instruções."
                val existente = achar(e, nome)
                val sem = e.agentes.filter { it != existente }
                if (existente == null && e.agentes.size >= MAX_AGENTES) return "Você já tem $MAX_AGENTES agentes. Apague algum antes de criar outro."
                val novo = Agente(existente?.nome ?: nome, acao.instrucoes.trim().take(MAX_INSTR))
                gravar(c, e.copy(agentes = sem + novo, ativo = e.ativo))
                (if (existente != null) "Atualizei o agente ${novo.nome}." else "Criei o agente ${novo.nome}.") +
                    " Para usar, diga \"usa o agente ${novo.nome}\"."
            }
        }
    }

    /** Acrescenta o jeito do agente ativo ao que vai para a IA (a tela mostra só o seu texto). */
    fun comPerfil(c: Context, conteudo: String): String {
        val e = ler(c)
        val ag = e.agentes.firstOrNull { it.nome == e.ativo } ?: return conteudo
        return "[Agente ativo: ${ag.nome}. Siga estas instruções: ${ag.instrucoes}]\n\n$conteudo"
    }
}

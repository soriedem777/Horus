package com.druk.lmplayground.consorcio

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Notas e tarefas guardadas só no celular. */
object NotasHorus {
    private const val ARQUIVO = "notas_horus.json"
    private const val MAX = 300
    private val trava = Any()

    data class Item(val id: Long, val tarefa: Boolean, val texto: String, val feita: Boolean)

    private fun arq(c: Context) = File(c.filesDir, ARQUIVO)

    private fun ler(c: Context): List<Item> = synchronized(trava) {
        val f = arq(c)
        if (!f.exists()) return emptyList()
        try {
            val a = JSONArray(f.readText())
            (0 until a.length()).map {
                val o = a.getJSONObject(it)
                Item(o.getLong("id"), o.getBoolean("tarefa"), o.getString("t"), o.optBoolean("feita", false))
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun gravar(c: Context, itens: List<Item>) = synchronized(trava) {
        val a = JSONArray()
        itens.forEach { a.put(JSONObject().put("id", it.id).put("tarefa", it.tarefa).put("t", it.texto).put("feita", it.feita)) }
        arq(c).writeText(a.toString())
    }

    private fun pendentes(todos: List<Item>) = todos.filter { it.tarefa && !it.feita }
    private fun notas(todos: List<Item>) = todos.filter { !it.tarefa }

    fun tratar(c: Context, texto: String): String? {
        val acao = NotaComando.interpretar(texto) ?: return null
        val todos = ler(c)
        return when (acao) {
            is AcaoNota.AddNota -> {
                if (MemoriaComando.sensivel(acao.texto)) return semDadosSensiveis()
                gravar(c, (todos + Item(System.nanoTime(), false, acao.texto.take(500), false)).takeLast(MAX))
                "Anotado: ${acao.texto}\n\nPara ver, diga \"minhas notas\"."
            }
            is AcaoNota.AddTarefa -> {
                if (MemoriaComando.sensivel(acao.texto)) return semDadosSensiveis()
                gravar(c, (todos + Item(System.nanoTime(), true, acao.texto.take(300), false)).takeLast(MAX))
                "Tarefa adicionada: ${acao.texto}\n\nVocê tem ${pendentes(todos).size + 1} pendente(s). Diga \"minhas tarefas\" para ver."
            }
            AcaoNota.ListarTarefas -> {
                val p = pendentes(todos)
                val feitas = todos.filter { it.tarefa && it.feita }.takeLast(5)
                if (p.isEmpty() && feitas.isEmpty()) "Você não tem tarefas. Diga, por exemplo: \"adiciona tarefa: mandar contrato\"."
                else buildString {
                    if (p.isEmpty()) append("Nenhuma tarefa pendente. Parabéns!\n")
                    else {
                        append("Tarefas pendentes:\n")
                        p.forEachIndexed { i, t -> append("${i + 1}. ${t.texto}\n") }
                        append("\nPara concluir, diga \"conclui a tarefa 1\".")
                    }
                    if (feitas.isNotEmpty()) {
                        append("\n\nFeitas recentemente:\n")
                        feitas.forEach { append("✓ ${it.texto}\n") }
                    }
                }.trim()
            }
            AcaoNota.ListarNotas -> {
                val n = notas(todos)
                if (n.isEmpty()) "Você não tem notas. Diga, por exemplo: \"anota: cliente prefere ligação\"."
                else "Suas notas:\n" + n.mapIndexed { i, x -> "${i + 1}. ${x.texto}" }.joinToString("\n") +
                    "\n\nPara apagar, diga \"apaga a nota 1\"."
            }
            is AcaoNota.Concluir -> {
                val p = pendentes(todos)
                if (acao.n !in 1..p.size) "Não existe a tarefa ${acao.n}. Você tem ${p.size} pendente(s)."
                else {
                    val alvo = p[acao.n - 1]
                    gravar(c, todos.map { if (it.id == alvo.id) it.copy(feita = true) else it })
                    "Feito! Concluí: ${alvo.texto}"
                }
            }
            is AcaoNota.ApagarTarefa -> {
                val p = pendentes(todos)
                if (acao.n !in 1..p.size) "Não existe a tarefa ${acao.n}. Você tem ${p.size} pendente(s)."
                else {
                    val alvo = p[acao.n - 1]
                    gravar(c, todos.filter { it.id != alvo.id })
                    "Apaguei a tarefa: ${alvo.texto}"
                }
            }
            is AcaoNota.ApagarNota -> {
                val n = notas(todos)
                if (acao.n !in 1..n.size) "Não existe a nota ${acao.n}. Você tem ${n.size}."
                else {
                    val alvo = n[acao.n - 1]
                    gravar(c, todos.filter { it.id != alvo.id })
                    "Apaguei a nota: ${alvo.texto}"
                }
            }
            AcaoNota.LimparFeitas -> {
                val q = todos.count { it.tarefa && it.feita }
                gravar(c, todos.filterNot { it.tarefa && it.feita })
                if (q == 0) "Não havia tarefas feitas para apagar." else "Apaguei $q tarefa(s) feita(s)."
            }
        }
    }

    private fun semDadosSensiveis() =
        "Não guardo senha, número de cartão ou dados de banco. Por segurança, isso fica só com você."
}

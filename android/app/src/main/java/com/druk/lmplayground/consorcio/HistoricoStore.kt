package com.druk.lmplayground.consorcio

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class ItemHistorico(val id: Long, val quando: Long, val pedido: String, val resposta: String)

/** Histórico guardado só no armazenamento privado do app. Pode ser apagado. */
object Historico {
    private const val ARQUIVO = "historico_agente.json"
    private const val MAXIMO = 200
    private val trava = Any()

    private fun arq(c: Context) = File(c.filesDir, ARQUIVO)

    fun listar(c: Context): List<ItemHistorico> {
        synchronized(trava) {
            val f = arq(c)
            if (!f.exists()) return emptyList<ItemHistorico>()
            return try {
                val a = JSONArray(f.readText())
                val saida = ArrayList<ItemHistorico>()
                for (i in 0 until a.length()) {
                    val o = a.getJSONObject(i)
                    saida.add(ItemHistorico(o.getLong("id"), o.getLong("q"), o.getString("p"), o.getString("r")))
                }
                saida
            } catch (e: Exception) {
                emptyList<ItemHistorico>()
            }
        }
    }

    private fun gravar(c: Context, itens: List<ItemHistorico>) {
        val a = JSONArray()
        itens.forEach {
            a.put(JSONObject().put("id", it.id).put("q", it.quando).put("p", it.pedido).put("r", it.resposta))
        }
        arq(c).writeText(a.toString())
    }

    /** Devolve a lista nova (mais recente primeiro). */
    fun adicionar(c: Context, pedido: String, resposta: String): List<ItemHistorico> = synchronized(trava) {
        val agora = System.currentTimeMillis()
        val novo = ItemHistorico(agora, agora, pedido, resposta)
        val lista = (listOf(novo) + listar(c).filter { it.id != agora }).take(MAXIMO)
        gravar(c, lista)
        lista
    }

    fun apagar(c: Context, id: Long): List<ItemHistorico> = synchronized(trava) {
        val lista = listar(c).filter { it.id != id }
        gravar(c, lista)
        lista
    }

    fun apagarTudo(c: Context): List<ItemHistorico> = synchronized(trava) {
        arq(c).delete()
        emptyList()
    }
}

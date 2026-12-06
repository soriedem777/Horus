package com.druk.lmplayground.consorcio

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Memória do Horus: fatos que VOCÊ mandou guardar. Fica só no celular e você apaga quando quiser. */
object MemoriaHorus {
    private const val ARQUIVO = "memoria_horus.json"
    private const val MAX_ITENS = 100
    private const val MAX_FATO = 300
    private const val MAX_BLOCO = 1500
    private val trava = Any()
    private var aguardandoApagar = false

    data class Fato(val id: Long, val texto: String)

    private fun arq(c: Context) = File(c.filesDir, ARQUIVO)

    fun listar(c: Context): List<Fato> = synchronized(trava) {
        val f = arq(c)
        if (!f.exists()) return emptyList()
        try {
            val a = JSONArray(f.readText())
            (0 until a.length()).map { val o = a.getJSONObject(it); Fato(o.getLong("id"), o.getString("t")) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun gravar(c: Context, itens: List<Fato>) = synchronized(trava) {
        val a = JSONArray()
        itens.forEach { a.put(JSONObject().put("id", it.id).put("t", it.texto)) }
        arq(c).writeText(a.toString())
    }

    fun tratar(c: Context, texto: String): String? {
        val t = texto.trim()
        if (aguardandoApagar) {
            aguardandoApagar = false
            val n = t.lowercase().trim('.', '!', ' ')
            if (n == "sim" || n == "confirmo" || n == "pode apagar" || n == "apaga") {
                gravar(c, emptyList())
                return "Pronto. Apaguei toda a memória."
            }
            if (n == "nao" || n == "não" || n == "cancela") return "Certo, não apaguei nada."
        }
        val acao = MemoriaComando.interpretar(t) ?: return null
        return when (acao) {
            is AcaoMemoria.Guardar -> guardar(c, acao.fato)
            AcaoMemoria.Listar -> mostrar(c)
            AcaoMemoria.ApagarTudo -> {
                if (listar(c).isEmpty()) "A memória já está vazia."
                else { aguardandoApagar = true; "Quer mesmo apagar TODA a memória (${listar(c).size} itens)? Responda sim ou não." }
            }
            is AcaoMemoria.Esquecer -> esquecer(c, acao.alvo)
        }
    }

    private fun guardar(c: Context, fato: String): String {
        val f = fato.trim().trimEnd('.').take(MAX_FATO)
        if (f.length < 3) return "O que você quer que eu guarde?"
        if (MemoriaComando.sensivel(f))
            return "Não guardo senha, número de cartão ou dados de banco. Por segurança, isso fica só com você."
        val itens = listar(c)
        if (itens.any { it.texto.equals(f, true) }) return "Isso eu já tenho guardado."
        val novo = (itens + Fato(System.currentTimeMillis(), f)).takeLast(MAX_ITENS)
        gravar(c, novo)
        return "Guardei: $f\n\nPara ver tudo, diga \"o que você sabe sobre mim\". Para apagar, diga \"esquece o 1\"."
    }

    private fun mostrar(c: Context): String {
        val itens = listar(c)
        if (itens.isEmpty()) return "Ainda não guardei nada. Diga, por exemplo: \"guarda que meu cliente João prefere 90 meses\"."
        return "Isto é o que guardei:\n" + itens.mapIndexed { i, f -> "${i + 1}. ${f.texto}" }.joinToString("\n") +
            "\n\nPara apagar um, diga \"esquece o 2\". Para apagar tudo, \"apaga a memória\"."
    }

    private fun esquecer(c: Context, alvo: String): String {
        val itens = listar(c)
        if (itens.isEmpty()) return "A memória já está vazia."
        var limpo = alvo.trim().trimEnd('.')
        while (Regex("^(o|a|item|numero|número|n)\\s+", RegexOption.IGNORE_CASE).containsMatchIn(limpo))
            limpo = limpo.replace(Regex("^(o|a|item|numero|número|n)\\s+", RegexOption.IGNORE_CASE), "")
        val num = limpo.toIntOrNull()
        if (num != null) {
            if (num !in 1..itens.size) return "Não existe o item $num. Tenho ${itens.size} itens."
            val tirar = itens[num - 1]
            gravar(c, itens - tirar)
            return "Esqueci: ${tirar.texto}"
        }
        val achados = itens.filter { it.texto.contains(limpo, true) }
        return when {
            achados.isEmpty() -> "Não achei nada com \"$limpo\" na memória."
            achados.size > 1 -> "Achei ${achados.size} itens parecidos. Diga o número:\n" +
                achados.joinToString("\n") { "${itens.indexOf(it) + 1}. ${it.texto}" }
            else -> { gravar(c, itens - achados[0]); "Esqueci: ${achados[0].texto}" }
        }
    }

    /** Acrescenta a memória ao que vai para a IA (a conversa na tela continua só com o seu texto). */
    fun comMemoria(c: Context, conteudo: String): String {
        val itens = listar(c)
        if (itens.isEmpty()) return conteudo
        val sb = StringBuilder()
        for (f in itens.reversed()) {
            val linha = "- ${f.texto}\n"
            if (sb.length + linha.length > MAX_BLOCO) break
            sb.append(linha)
        }
        return "[Fatos que o usuário pediu para você lembrar; use só se ajudarem na resposta]\n$sb\n[Mensagem do usuário]\n$conteudo"
    }
}

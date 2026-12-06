package com.druk.lmplayground.consorcio

import java.text.Normalizer
import kotlin.math.ln

sealed class AcaoBiblioteca {
    object Importar : AcaoBiblioteca()
    object Listar : AcaoBiblioteca()
    data class Apagar(val n: Int) : AcaoBiblioteca()
    data class Consultar(val pergunta: String, val explicito: Boolean) : AcaoBiblioteca()
}

data class Trecho(val doc: String, val texto: String)
data class Achado(val doc: String, val texto: String, val pontos: Double)

/** Comandos e busca por palavras na biblioteca de documentos. Puro (sem Android). */
object BibliotecaBusca {

    private fun norm(s: String) =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    private val IMPORTAR = Regex("""^(horus[ ,]*)?(importa|importar|importe|adiciona|adicionar|adicione|carrega|carregar|carregue|coloca|coloque|salva|salve|guarda|guarde)( um| o| mais um| outro)?( novo)?( documento| arquivo| pdf| regulamento| contrato| manual)( na| a| para a| pra| no| para o)?( biblioteca| meus documentos)?$""")
    private val LISTAR = Regex("""^(horus[ ,]*)?(minha biblioteca|biblioteca|(quais|que) (sao )?(os )?(meus )?documentos( eu)?( tenho| tem| guardados)?|(mostra|mostre|lista|liste|ver|veja)( a| minha| os| meus)? (biblioteca|documentos))\??$""")
    private val APAGAR = Regex("""^(horus[ ,]*)?(apaga|apague|remove|remova|exclui|exclua|deleta|delete|tira|tire)( o| a)? (documento|arquivo)( numero| n)? ?(\d+)$""")
    private val CONSULTA = Regex(
        """^(horus[ ,]*)?(o cliente (esta |ta )?(perguntou|pergunta|perguntando|quer saber|quer entender|duvida|tem duvida)( sobre| se| que| de| a respeito de)?|(consulta|consulte|consultar|pesquisa|pesquise|procura|procure|busca|busque)( no| na| nos| nas| o| a)? ?(regulamento|biblioteca|documentos?|contrato|manual)( sobre| se| que| de| a respeito de)?|(no|segundo o|conforme o|de acordo com o) (regulamento|contrato|manual)|o que (diz|fala|dizem|fala o|diz o) (o |a )?(regulamento|contrato|manual|documento)( sobre| a respeito de| de)?)[:, ]*(.+)$"""
    )

    fun interpretar(texto: String): AcaoBiblioteca? {
        val bruto = texto.trim().trimEnd('.', '!').replace(Regex("\\s+"), " ")
        val n = norm(bruto).trim()
        if (n.isEmpty()) return null
        if (IMPORTAR.matches(n)) return AcaoBiblioteca.Importar
        if (LISTAR.matches(n)) return AcaoBiblioteca.Listar
        APAGAR.matchEntire(n)?.let { return AcaoBiblioteca.Apagar(it.groupValues[6].toInt()) }
        CONSULTA.matchEntire(n)?.let { m ->
            val pergunta = m.groupValues[m.groupValues.size - 1].trim()
            val explicito = !n.startsWith("o cliente") && !n.startsWith("horus o cliente")
            if (pergunta.length >= 3) return AcaoBiblioteca.Consultar(pergunta, explicito)
        }
        return null
    }

    // ---------- busca ----------
    private val PARADAS = setOf(
        "a", "o", "as", "os", "um", "uma", "uns", "umas", "de", "do", "da", "dos", "das", "em", "no", "na", "nos", "nas",
        "e", "ou", "que", "se", "com", "por", "para", "pra", "pro", "ao", "aos", "eu", "ele", "ela", "meu", "minha",
        "seu", "sua", "qual", "quais", "como", "quando", "onde", "quanto", "quanta", "isso", "essa", "esse", "esta", "este",
        "foi", "ser", "sao", "tem", "ter", "mais", "muito", "sobre", "ja", "nao", "sim", "mas", "me", "te", "lhe", "vai", "vou",
        "pode", "posso", "podem", "fazer", "faz", "acontece", "acontecer", "diz", "fala", "regulamento", "cliente",
    )

    fun palavras(s: String): List<String> =
        norm(s).split(Regex("[^a-z0-9]+")).filter { it.length >= 3 && it !in PARADAS }.map { radical(it) }

    /** Radical simples (primeiras letras) para casar multa/multas, contemplado/contemplação. */
    private fun radical(p: String) = if (p.length > 6) p.substring(0, 6) else if (p.length > 4 && p.endsWith("s")) p.dropLast(1) else p

    /** Corta o texto do documento em trechos de uns 800 caracteres, respeitando parágrafos. */
    fun trechos(doc: String, texto: String, alvo: Int = 800): List<Trecho> {
        val paragrafos = texto.replace("\r", "").split(Regex("\\n{2,}|\\n(?=\\s*(Art\\.|Artigo|Cl[aá]usula|CAP[IÍ]TULO|Se[cç][aã]o|\\d+[.)] ))"))
            .map { it.trim() }.filter { it.isNotEmpty() }
        val saida = mutableListOf<Trecho>()
        val atual = StringBuilder()
        fun fecha() { if (atual.isNotBlank()) saida += Trecho(doc, atual.toString().trim()); atual.setLength(0) }
        for (p in paragrafos) {
            val partes = if (p.length > alvo * 2) p.chunked(alvo) else listOf(p)
            for (parte in partes) {
                if (atual.isNotEmpty() && atual.length + parte.length > alvo) fecha()
                if (atual.isNotEmpty()) atual.append('\n')
                atual.append(parte)
            }
        }
        fecha()
        return saida
    }

    fun buscar(pergunta: String, todos: List<Trecho>, max: Int = 3): List<Achado> {
        val q = palavras(pergunta).distinct()
        if (q.isEmpty() || todos.isEmpty()) return emptyList()
        val tokens = todos.map { palavras(it.texto) }
        val n = todos.size.toDouble()
        val idf = q.associateWith { w -> ln(1.0 + n / (1.0 + tokens.count { w in it })) }
        val minimo = if (q.size >= 3) 2 else 1
        val res = mutableListOf<Achado>()
        for ((i, t) in todos.withIndex()) {
            val cont = tokens[i].groupingBy { it }.eachCount()
            val casou = q.filter { (cont[it] ?: 0) > 0 }
            if (casou.size < minimo) continue
            val pontos = casou.sumOf { (1.0 + ln(cont[it]!!.toDouble())) * idf[it]!! }
            res += Achado(t.doc, t.texto, pontos)
        }
        return res.sortedByDescending { it.pontos }.take(max)
    }
}

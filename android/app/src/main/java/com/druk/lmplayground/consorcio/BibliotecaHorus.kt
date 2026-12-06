package com.druk.lmplayground.consorcio

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.druk.lmplayground.rag.DocumentExtractionException
import com.druk.lmplayground.rag.DocumentTextExtractors
import java.io.File

/** Tela transparente: você escolhe PDFs/textos e eles entram na biblioteca do Horus. */
class ImportarDocActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val escolher = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNullOrEmpty()) { finish(); return@registerForActivityResult }
            Toast.makeText(this, "Lendo documento(s)…", Toast.LENGTH_SHORT).show()
            val app = applicationContext
            Thread {
                var ok = 0
                val erros = mutableListOf<String>()
                for (u in uris) {
                    val r = BibliotecaHorus.importar(app, u)
                    if (r == null) ok++ else erros += r
                }
                runOnUiThread {
                    val msg = if (erros.isEmpty()) "Biblioteca: $ok documento(s) adicionado(s)."
                    else "Biblioteca: $ok adicionado(s). Problemas: " + erros.joinToString("; ")
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    finish()
                }
            }.start()
        }
        escolher.launch(DocumentTextExtractors.OPENABLE_MIME_TYPES)
    }
}

/** Biblioteca de documentos (regulamentos etc.). Fica no celular; só é consultada quando você pede. */
object BibliotecaHorus {
    private val trava = Any()
    private val SEM_CALCULO = Regex("""\d{3,}|simul|embutid""")

    private fun pasta(c: Context) = File(c.filesDir, "biblioteca").also { it.mkdirs() }

    fun documentos(c: Context): List<File> =
        (pasta(c).listFiles { f -> f.extension == "txt" } ?: emptyArray()).sortedBy { it.name.lowercase() }

    private fun nomeBonito(f: File) = f.nameWithoutExtension

    /** Devolve null se deu certo, ou o motivo do erro. */
    fun importar(c: Context, uri: Uri): String? {
        return try {
            var nome = "documento"
            c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) nome = it.getString(0) ?: nome
            }
            val mime = c.contentResolver.getType(uri)
            val ext = DocumentTextExtractors.forDocument(mime, nome) ?: return "$nome: formato não suportado"
            val texto = ext.extract(c, uri)
            if (texto.isBlank()) return "$nome: sem texto (PDF escaneado?)"
            val base = nome.substringBeforeLast('.').replace(Regex("[^\\p{L}\\p{N} ._-]"), "").trim().ifEmpty { "documento" }
            synchronized(trava) {
                var alvo = File(pasta(c), "$base.txt")
                var k = 2
                while (alvo.exists()) { alvo = File(pasta(c), "$base ($k).txt"); k++ }
                alvo.writeText(texto)
            }
            null
        } catch (e: DocumentExtractionException) {
            when (e.reason) {
                DocumentExtractionException.Reason.ENCRYPTED -> "arquivo com senha"
                DocumentExtractionException.Reason.NO_TEXT -> "sem texto (PDF escaneado?)"
                DocumentExtractionException.Reason.TOO_LARGE -> "arquivo grande demais"
                else -> "não consegui ler o arquivo"
            }
        } catch (e: Exception) {
            "não consegui ler o arquivo"
        }
    }

    fun tratar(c: Context, texto: String): String? {
        val acao = BibliotecaBusca.interpretar(texto) ?: return null
        val docs = documentos(c)
        return when (acao) {
            AcaoBiblioteca.Importar -> {
                try {
                    c.startActivity(Intent(c, ImportarDocActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    "Escolha o(s) arquivo(s) (PDF, Word, TXT…). Depois me peça, por exemplo: \"o cliente perguntou: o que acontece se atrasar a parcela?\""
                } catch (e: Exception) {
                    "Não consegui abrir o seletor de arquivos."
                }
            }
            AcaoBiblioteca.Listar ->
                if (docs.isEmpty()) "A biblioteca está vazia. Diga \"importar documento\" para adicionar o regulamento."
                else "Sua biblioteca:\n" + docs.mapIndexed { i, f -> "${i + 1}. ${nomeBonito(f)} (${f.length() / 1024} KB de texto)" }.joinToString("\n") +
                    "\n\nPara apagar, diga \"apaga o documento 2\"."
            is AcaoBiblioteca.Apagar ->
                if (acao.n !in 1..docs.size) "Não existe o documento ${acao.n}. Você tem ${docs.size}."
                else { val f = docs[acao.n - 1]; f.delete(); "Apaguei da biblioteca: ${nomeBonito(f)}" }
            is AcaoBiblioteca.Consultar -> {
                val ehCalculo = SEM_CALCULO.containsMatchIn(texto.lowercase())
                if (!acao.explicito && ehCalculo) return null // parece simulação de consórcio: deixa para os motores exatos
                if (docs.isEmpty()) {
                    return if (acao.explicito) "A biblioteca está vazia. Diga \"importar documento\" para adicionar o regulamento." else null
                }
                val todos = docs.flatMap { f -> BibliotecaBusca.trechos(nomeBonito(f), f.readText()) }
                val achados = BibliotecaBusca.buscar(acao.pergunta, todos, 3)
                if (achados.isEmpty()) {
                    if (acao.explicito) "Não achei nada sobre isso nos documentos. Tente outras palavras (ex.: multa, atraso, transferência, desistência)."
                    else null
                } else {
                    "Trechos dos documentos sobre \"${acao.pergunta}\":\n\n" +
                        achados.joinToString("\n\n———\n\n") { "📄 ${it.doc}\n${it.texto.take(900)}" } +
                        "\n\nConfira sempre o texto acima antes de responder ao cliente."
                }
            }
        }
    }
}

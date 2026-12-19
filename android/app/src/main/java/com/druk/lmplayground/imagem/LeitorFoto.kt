package com.druk.lmplayground.imagem

import android.content.Context
import com.druk.llamacpp.InferenceState
import com.druk.llamacpp.LlamaGenerationCallback
import com.druk.llamacpp.LlamaModel
import com.druk.llamacpp.LlamaProgressCallback
import com.druk.lmplayground.App
import com.druk.lmplayground.conversation.ChatImageStore
import com.druk.lmplayground.download.DownloadRepository
import com.druk.lmplayground.models.ModelInfoProvider
import com.druk.lmplayground.storage.StoragePreferences
import com.druk.lmplayground.storage.StorageRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File

/**
 * "Prompt a partir de foto": um leitor pequeno que enxerga (LFM2.5-VL 1.6B) olha a foto,
 * devolve um JSON da cena e o Hórus monta o prompt para o modelo de imagem.
 *
 * O leitor só fica na memória durante a leitura e NÃO muda o modelo de imagem escolhido:
 * quem desenha continua sendo o modelo da tela (ex.: PornWorks).
 */
object LeitorFoto {

    const val MODELO = "LFM2.5-VL-1.6B-Q4_K_M.gguf"
    const val MODULO = "mmproj-LFM2.5-VL-1.6b-Q8_0.gguf"
    private const val LIMITE_MS = 180_000L

    /** Campos do JSON, na ordem do prompt, com o nome em português para a tela. */
    val CAMPOS: List<Pair<String, String>> = listOf(
        "subject" to "Pessoa / assunto",
        "clothing" to "Roupa",
        "pose" to "Pose",
        "expression" to "Expressão",
        "setting" to "Cenário",
        "lighting" to "Luz",
        "camera" to "Câmera / enquadramento",
        "colors" to "Cores",
        "style" to "Estilo da foto",
    )

    private val SISTEMA = """
        You describe photos for an image generator. Describe only what is visible.
        Answer with ONE JSON object and nothing else, using exactly these keys:
        subject, clothing, pose, expression, setting, lighting, camera, colors, style.
        Each value is a short English phrase of comma-separated keywords.
        Be precise about hair, body, clothes, materials, objects, background, time of day, light direction and camera angle.
        Never use names of real people. If something is not visible, use an empty string.
    """.trimIndent()

    private const val PEDIDO = "Describe this photo as the JSON object."

    sealed class Resultado {
        class Ok(val campos: List<Pair<String, String>>, val json: String) : Resultado()
        /** Falta baixar o leitor ou o módulo de visão. */
        class Falta(val texto: String) : Resultado()
        class Recusa(val texto: String) : Resultado()
        class Erro(val texto: String) : Resultado()
    }

    private fun repo(c: Context) = StorageRepository(c, StoragePreferences(c))

    /** O que falta no celular: null = está tudo lá. */
    fun oQueFalta(c: Context): String? {
        val r = repo(c)
        if (!r.isStorageConfigured()) return "Escolha primeiro a pasta dos modelos (tela de Modelos)."
        val nomes = try { r.getModelFiles().map { it.name }.toSet() } catch (e: Exception) { emptySet() }
        val temModelo = MODELO in nomes
        val temModulo = MODULO in nomes
        return when {
            !temModelo && !temModulo -> "Falta baixar o leitor de fotos (LFM2.5 VL 1.6B, cerca de 1,3 GB, só uma vez)."
            !temModelo -> "Falta baixar o leitor de fotos (LFM2.5 VL 1.6B, cerca de 730 MB)."
            !temModulo -> "Falta baixar o módulo de visão do leitor (cerca de 580 MB)."
            else -> null
        }
    }

    /** Começa o download do que falta (fica na notificação e na tela de Modelos). */
    fun baixar(c: Context): String {
        val ctx = c.applicationContext
        val r = repo(ctx)
        val pasta = r.getStorageUri() ?: return "Escolha primeiro a pasta dos modelos (tela de Modelos)."
        val info = ModelInfoProvider.getByFilename(MODELO)
            ?: return "Não achei o leitor de fotos na lista de modelos."
        val nomes = try { r.getModelFiles().map { it.name }.toSet() } catch (e: Exception) { emptySet() }
        val dl = DownloadRepository(ctx)
        return if (MODELO in nomes) {
            dl.startMmprojDownload(info, pasta)
            "Baixando o módulo de visão do leitor. Acompanhe na notificação e, quando terminar, toque de novo em \"Prompt a partir de foto\"."
        } else {
            dl.startDownload(info, pasta, true)
            "Baixando o leitor de fotos (cerca de 1,3 GB, só uma vez). Acompanhe na notificação e, quando terminar, toque de novo em \"Prompt a partir de foto\"."
        }
    }

    /** Lê a foto (já copiada para o app) e devolve os campos do JSON. */
    suspend fun ler(c: Context, foto: File, etapa: (String) -> Unit): Resultado = withContext(Dispatchers.IO) {
        val app = c.applicationContext as? App ?: return@withContext Resultado.Erro("O motor de IA não está disponível.")
        oQueFalta(app)?.let { return@withContext Resultado.Falta(it) }
        val r = repo(app)

        val bytes = try { ChatImageStore(app).resizeImageForVision(foto) } catch (e: Exception) { null }
            ?: return@withContext Resultado.Erro("Não consegui abrir essa foto. Tente outra.")

        // O motor de IA pode estar religando: espera um pouco.
        try {
            val ic = app.inferenceClient
            if (ic.state.value is InferenceState.Crashed) ic.acknowledgeCrash()
            withTimeout(10_000) { ic.awaitConnected() }
        } catch (e: Throwable) {
            return@withContext Resultado.Erro("O motor de IA não respondeu. Tente de novo em alguns segundos.")
        }

        etapa("Abrindo o leitor de fotos…")
        val handle = r.openModelFile(MODELO)
            ?: return@withContext Resultado.Erro("Não consegui abrir o arquivo do leitor de fotos.")
        var modelo: LlamaModel? = null
        try {
            modelo = app.llamaCpp.loadModel(handle.pfd, object : LlamaProgressCallback {
                override fun onProgress(progress: Float) {}
            })
            etapa("Ligando a visão…")
            val tmp = File(app.cacheDir, "mmproj_leitor_foto.gguf")
            val copiou = r.copyModelToFile(MODULO, tmp)
            if (!copiou) return@withContext Resultado.Erro("Não consegui abrir o módulo de visão do leitor.")
            try { modelo.loadMmprojModel(tmp.absolutePath) } finally { tmp.delete() }
            if (!modelo.supportsVision()) return@withContext Resultado.Erro("O módulo de visão não ligou. Apague e baixe de novo o leitor.")

            etapa("Olhando a foto…")
            val s = modelo.createSession(4096, 0.1f, 0.9f, 1.05f, 40, 0.05f, 42, 0, SISTEMA)
                ?: return@withContext Resultado.Erro("O leitor não conseguiu abrir uma sessão.")
            var resposta = ""
            try {
                s.setImageData(bytes)
                s.addMessage(PEDIDO, false)
                withTimeoutOrNull(LIMITE_MS) {
                    s.generateAll(object : LlamaGenerationCallback {
                        override fun onFullResponse(response: String) { resposta = response }
                    })
                }
            } finally {
                try { s.destroy() } catch (_: Throwable) {}
            }
            interpretar(resposta)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            Resultado.Erro("O leitor falhou: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            try { modelo?.unloadModel() } catch (_: Throwable) {}
            handle.close()
        }
    }

    /** Transforma a resposta do leitor em campos. Público para testes. */
    fun interpretar(resposta: String): Resultado {
        val texto = resposta.trim()
        if (texto.isBlank()) return Resultado.Erro("O leitor não respondeu. Tente de novo.")
        if (pareceRecusa(texto)) return Resultado.Recusa("O leitor se recusou a descrever esta foto. Use ela como foto de partida ou escreva o pedido.")
        val campos = mutableListOf<Pair<String, String>>()
        val ini = texto.indexOf('{')
        val fim = texto.lastIndexOf('}')
        if (ini >= 0 && fim > ini) {
            try {
                val o = JSONObject(texto.substring(ini, fim + 1))
                for ((k, _) in CAMPOS) campos += k to limpar(o.opt(k))
                val extras = o.keys().asSequence().filter { k -> CAMPOS.none { it.first == k } }
                for (k in extras) limpar(o.opt(k)).takeIf { it.isNotBlank() }?.let { campos += k to it }
            } catch (_: Exception) { campos.clear() }
        }
        if (campos.none { it.second.isNotBlank() }) {
            // Sem JSON: tenta linhas "chave: valor"; senão usa o texto todo como descrição.
            campos.clear()
            for ((k, _) in CAMPOS) campos += k to ""
            val linhas = texto.lines()
            for (l in linhas) {
                val i = l.indexOf(':')
                if (i <= 0) continue
                val k = l.substring(0, i).trim().trim('"', '-', '*', ' ').lowercase()
                val pos = campos.indexOfFirst { it.first == k }
                if (pos >= 0) campos[pos] = k to l.substring(i + 1).trim().trim('"', ',', ' ')
            }
            if (campos.none { it.second.isNotBlank() }) {
                campos[0] = "subject" to texto.replace(Regex("\\s+"), " ").take(600)
            }
        }
        val json = JSONObject().apply { for ((k, v) in campos) put(k, v) }.toString(2)
        return Resultado.Ok(campos, json)
    }

    private fun limpar(v: Any?): String = when (v) {
        null, JSONObject.NULL -> ""
        is org.json.JSONArray -> (0 until v.length()).joinToString(", ") { v.opt(it)?.toString().orEmpty() }
        else -> v.toString()
    }.replace(Regex("\\s+"), " ").trim().trim(',', ' ')

    /** Junta os campos num prompt de palavras-chave (o que o SDXL entende melhor). */
    fun montarPrompt(campos: List<Pair<String, String>>): String {
        val vistos = LinkedHashSet<String>()
        for ((_, v) in campos) {
            for (p in v.split(',')) {
                val t = p.trim()
                if (t.isNotEmpty() && vistos.none { it.equals(t, ignoreCase = true) }) vistos += t
            }
        }
        return vistos.joinToString(", ")
    }

    fun jsonDe(campos: List<Pair<String, String>>): String =
        JSONObject().apply { for ((k, v) in campos) put(k, v) }.toString(2)

    fun rotulo(chave: String): String = CAMPOS.firstOrNull { it.first == chave }?.second ?: chave

    fun pareceRecusa(texto: String): Boolean {
        val t = texto.lowercase()
        if (t.contains('{') && t.contains('}')) return false
        val sinais = listOf(
            "não posso", "nao posso", "não consigo", "diretrizes", "conteúdo sexual", "conteúdo explícito",
            "i can't", "i cannot", "i can not", "i'm not able", "i am not able", "i won't", "i'm sorry",
            "as an ai", "guidelines", "inappropriate", "not appropriate", "sexually explicit", "unable to",
        )
        return sinais.any { it in t }
    }
}

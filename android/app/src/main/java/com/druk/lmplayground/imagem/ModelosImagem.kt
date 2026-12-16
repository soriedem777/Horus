package com.druk.lmplayground.imagem

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.druk.lmplayground.storage.StorageDocuments
import com.druk.lmplayground.storage.StoragePreferences
import java.io.BufferedInputStream
import java.io.File
import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream

/** Que papel um arquivo da pasta de modelos tem na geração de imagem. */
enum class TipoArquivoImagem(val rotulo: String) {
    /** Modelo completo (difusão + texto + VAE num arquivo só): SD 1.5, SD 2, SDXL... */
    COMPLETO("Modelo completo"),
    /** Só a parte de difusão (Flux, SD3, unet GGUF): precisa de codificador de texto e VAE. */
    DIFUSAO("Só difusão"),
    VAE("VAE"),
    LORA("LoRA"),
    CODIFICADOR("Codificador de texto"),
    AMPLIADOR("Ampliador"),
    /** PhotoMaker: mantém o rosto das fotos de referência em modelos SDXL. */
    FOTOMAKER("PhotoMaker (rosto)"),
}

/** Um arquivo de imagem encontrado na pasta de modelos. */
data class ModeloImagem(
    val nome: String,
    val tamanhoBytes: Long,
    val uri: Uri,
    val tipo: TipoArquivoImagem = TipoArquivoImagem.COMPLETO,
    /** De onde veio: pasta de modelos, pasta extra ou arquivo escolhido. */
    val origem: String = "Pasta de modelos",
    /** Escolhido sozinho no armazenamento (pode "esquecer"). */
    val avulso: Boolean = false,
    /** Tipo definido por você, não pela detecção. */
    val tipoManual: Boolean = false,
) {
    private val baixo get() = nome.lowercase()

    /** Modelos "turbo"/"lightning"/"lcm" geram bem com poucos passos e CFG baixo. */
    val rapido: Boolean
        get() = listOf("turbo", "lightning", "lcm", "hyper", "schnell", "flash").any { it in baixo }

    /** Para que serve este codificador (chave de opção do stable-diffusion.cpp). */
    val chaveCodificador: String
        get() = when {
            "mmproj" in baixo -> "llm_vision_path"
            "clip_g" in baixo || "clip-g" in baixo || "clipg" in baixo -> "clip_g_path"
            "clip_l" in baixo || "clip-l" in baixo || "clipl" in baixo -> "clip_l_path"
            "t5" in baixo -> "t5xxl_path"
            else -> "llm_path"
        }

    /**
     * Quantas fotos de referência o modelo aceita para manter a mesma pessoa
     * (0 = não aceita; modelos comuns só redesenham e mudam o rosto).
     */
    val maxReferencias: Int
        get() = when {
            "kontext" in baixo -> 1
            "klein" in baixo || "flux2" in baixo || "flux.2" in baixo || "flux-2" in baixo -> 6
            ("qwen" in baixo && "edit" in baixo) -> 3
            "edit" in baixo -> 2
            else -> 0
        }

    /** Família provável, para escolher o tamanho padrão. */
    val ehGrande: Boolean
        get() = listOf("xl", "flux", "sd3", "sd_3", "chroma", "qwen", "z_image", "zimage").any { it in baixo }
}

/** Tudo o que serve para gerar imagem, separado por tipo. */
data class ArquivosImagem(val todos: List<ModeloImagem>) {
    val modelos get() = todos.filter { it.tipo == TipoArquivoImagem.COMPLETO || it.tipo == TipoArquivoImagem.DIFUSAO }
    val vaes get() = todos.filter { it.tipo == TipoArquivoImagem.VAE }
    val loras get() = todos.filter { it.tipo == TipoArquivoImagem.LORA }
    val codificadores get() = todos.filter { it.tipo == TipoArquivoImagem.CODIFICADOR }
    val ampliadores get() = todos.filter { it.tipo == TipoArquivoImagem.AMPLIADOR }
    val fotomakers get() = todos.filter { it.tipo == TipoArquivoImagem.FOTOMAKER }
    val bytesTotal get() = todos.sumOf { it.tamanhoBytes }
}

/**
 * Procura arquivos de imagem na mesma pasta dos modelos de conversa.
 *
 * - `.safetensors`, `.ckpt`, `.pth`, `.bin`: o nome decide (vae, lora,
 *   esrgan/upscale, clip/t5...). Sem pista no nome = modelo completo.
 * - `.gguf`: lê o cabeçalho. Modelos de conversa têm `general.architecture`
 *   de texto e ficam de fora. Sem arquitetura = convertido pelo
 *   stable-diffusion.cpp (completo). Arquitetura de imagem (flux, sdxl...) =
 *   só a parte de difusão (padrão do ComfyUI-GGUF).
 */
object ModelosImagem {

    private const val PREFS = "modelos_imagem_v2"
    private const val GGUF_NAO_IMAGEM = "-"
    private const val GGUF_SEM_ARQ = "*"

    private val ARQUITETURAS_IMAGEM = setOf(
        "sd1", "sd2", "sdxl", "sd3", "flux", "flux2", "chroma", "aura", "auraflow",
        "hidream", "lumina2", "cosmos", "ltxv", "hyvid", "wan", "qwen_image",
        "stable-diffusion", "stable_diffusion", "z_image", "zimage",
    )
    private val ARQUITETURAS_CODIFICADOR = setOf("t5", "t5encoder", "clip", "clip_l", "clip_g", "umt5")

    /** Formatos que o motor lê: GGUF, safetensors, checkpoints do PyTorch e ESRGAN. */
    val EXTENSOES = listOf(".gguf", ".safetensors", ".sft", ".ckpt", ".pth", ".pt", ".bin")
    private val EXT_PESOS = EXTENSOES - ".gguf"

    // Arquivos e pastas escolhidos fora da pasta de modelos.
    private const val PREFS_EXTERNOS = "imagem_externos"
    private const val K_ARQUIVOS = "arquivos"
    private const val K_PASTAS = "pastas"
    private const val K_TIPO = "tipo_"

    fun arquivosExternos(c: Context): Set<String> =
        c.getSharedPreferences(PREFS_EXTERNOS, Context.MODE_PRIVATE).getStringSet(K_ARQUIVOS, emptySet()) ?: emptySet()

    fun pastasExternas(c: Context): Set<String> =
        c.getSharedPreferences(PREFS_EXTERNOS, Context.MODE_PRIVATE).getStringSet(K_PASTAS, emptySet()) ?: emptySet()

    private fun salvarConjunto(c: Context, chave: String, valores: Set<String>) {
        c.getSharedPreferences(PREFS_EXTERNOS, Context.MODE_PRIVATE).edit().putStringSet(chave, valores).apply()
    }

    fun adicionarArquivo(c: Context, uri: Uri) = salvarConjunto(c, K_ARQUIVOS, arquivosExternos(c) + uri.toString())
    fun adicionarPasta(c: Context, uri: Uri) = salvarConjunto(c, K_PASTAS, pastasExternas(c) + uri.toString())

    /** Tira da lista (não apaga o arquivo). */
    fun esquecer(c: Context, m: ModeloImagem) {
        salvarConjunto(c, K_ARQUIVOS, arquivosExternos(c) - m.uri.toString())
        c.getSharedPreferences(PREFS_EXTERNOS, Context.MODE_PRIVATE).edit().remove(K_TIPO + m.uri).apply()
    }

    fun esquecerPasta(c: Context, uri: String) = salvarConjunto(c, K_PASTAS, pastasExternas(c) - uri)

    /** Você diz o tipo do arquivo (vale mais que a detecção automática). */
    fun definirTipo(c: Context, m: ModeloImagem, tipo: TipoArquivoImagem?) {
        val e = c.getSharedPreferences(PREFS_EXTERNOS, Context.MODE_PRIVATE).edit()
        if (tipo == null) e.remove(K_TIPO + m.uri) else e.putString(K_TIPO + m.uri, tipo.name)
        e.apply()
    }

    private fun tipoEscolhido(c: Context, uri: Uri): TipoArquivoImagem? =
        c.getSharedPreferences(PREFS_EXTERNOS, Context.MODE_PRIVATE).getString(K_TIPO + uri, null)
            ?.let { runCatching { TipoArquivoImagem.valueOf(it) }.getOrNull() }

    /** Onde ficam os modelos baixados em peças (o motor lê a pasta direto). */
    fun pastaPecas(c: Context): File =
        File(c.getExternalFilesDir(null) ?: c.filesDir, "modelos_em_pecas").apply { mkdirs() }

    const val MARCA_PRONTO = "horus_pronto"

    /** Modelos de arquivo único baixados pelo próprio Hórus (o motor lê direto daqui). */
    fun pastaInterna(c: Context): File =
        File(c.getExternalFilesDir(null) ?: c.filesDir, "modelos_internos").apply { mkdirs() }

    fun extensaoAceita(nome: String): Boolean = EXTENSOES.any { nome.lowercase().endsWith(it) }

    /**
     * Arquivos de dentro de um modelo dividido em pastas (formato "diffusers"
     * do Hugging Face): sozinhos não geram imagem. Retorna a explicação, ou
     * null se o nome não parece um pedaço.
     */
    fun explicacaoPedaco(nome: String): String? {
        val n = nome.lowercase()
        val pedaco = n.startsWith("diffusion_pytorch_model") || n == "model.safetensors" ||
            Regex("""^model-\d{5}-of-\d{5}\.safetensors$""").matches(n) || n == "pytorch_model.bin" ||
            Regex("""^diffusion_pytorch_model-\d{5}-of-\d{5}""").containsMatchIn(n)
        if (!pedaco) return null
        return "\"$nome\" é só um pedaço de um modelo dividido em pastas (unet, vae, text_encoder) no " +
            "Hugging Face. Sozinho ele não gera imagem. Na página do modelo, baixe o arquivo único " +
            ".safetensors que fica fora das pastas (ex.: \"nome-do-modelo.safetensors\"), ou uma versão " +
            "\"single file\" ou GGUF do mesmo modelo."
    }

    fun listar(context: Context): ArquivosImagem {
        val cache = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val achados = linkedMapOf<String, ModeloImagem>()

        fun avaliar(f: DocumentFile, origem: String, avulso: Boolean) {
            if (f.isDirectory) return
            val nome = f.name ?: return
            if (!extensaoAceita(nome)) return
            val tamanho = f.length()
            if (tamanho < 1L * 1024 * 1024) return
            val escolhido = tipoEscolhido(context, f.uri)
            val tipo = escolhido ?: classificar(context, f, nome, tamanho, cache) ?: run {
                // Arquivo que você escolheu de propósito: mostra mesmo sem reconhecer.
                if (avulso) TipoArquivoImagem.COMPLETO else null
            } ?: return
            val chave = "$nome|$tamanho"
            if (chave !in achados) {
                achados[chave] = ModeloImagem(nome, tamanho, f.uri, tipo, origem = origem, avulso = avulso,
                    tipoManual = escolhido != null)
            }
        }

        // 1) Pasta de modelos do Hórus
        StoragePreferences(context).modelStorageUri?.let { tree ->
            StorageDocuments.fromStorageUri(context, tree)?.listFiles()?.forEach { avaliar(it, "Pasta de modelos", false) }
        }
        // 2) Pastas extras que você adicionou
        for (p in pastasExternas(context)) {
            val d = try { DocumentFile.fromTreeUri(context, Uri.parse(p)) } catch (_: Throwable) { null } ?: continue
            val rotulo = "Pasta: " + (d.name ?: "extra")
            try { d.listFiles().forEach { avaliar(it, rotulo, false) } } catch (_: Throwable) {}
        }
        // 3) Modelos baixados em peças (formato diffusers), já juntos numa pasta do app
        pastaPecas(context).listFiles()?.filter { it.isDirectory }?.forEach { dir ->
            val unet = File(dir, "unet/diffusion_pytorch_model.safetensors")
            if (!File(dir, MARCA_PRONTO).exists() || !unet.exists()) return@forEach
            val tamanho = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            val nome = dir.name.substringAfter("__") + " (peças)"
            achados["pecas|" + dir.name] = ModeloImagem(nome, tamanho, Uri.fromFile(dir), TipoArquivoImagem.COMPLETO,
                origem = "Baixado em peças", avulso = false)
        }
        // 3b) Modelos de arquivo único baixados para a pasta interna (ex.: modelo do livro)
        pastaInterna(context).listFiles()?.filter { it.isFile }?.forEach { f ->
            val nome = f.name
            if (!extensaoAceita(nome) || f.length() < 1L * 1024 * 1024) return@forEach
            if (File(f.parentFile, "$nome.part").exists()) return@forEach
            // Reconhece pelo nome (PhotoMaker, VAE, LoRA...) como nas outras pastas;
            // antes tudo daqui virava "Modelo completo" e o PhotoMaker aparecia como modelo.
            val tipo = tipoEscolhido(context, Uri.fromFile(f))
                ?: pistaDoNome(nome.lowercase())
                ?: TipoArquivoImagem.COMPLETO
            achados["interno|$nome"] = ModeloImagem(nome, f.length(), Uri.fromFile(f), tipo,
                origem = "Baixado pelo Hórus", avulso = false)
        }
        // 4) Arquivos avulsos escolhidos no armazenamento
        for (a in arquivosExternos(context)) {
            val f = try { DocumentFile.fromSingleUri(context, Uri.parse(a)) } catch (_: Throwable) { null } ?: continue
            if (!f.exists()) continue
            avaliar(f, "Arquivo escolhido", true)
        }
        return ArquivosImagem(achados.values.sortedBy { it.nome.lowercase() })
    }

    private fun classificar(
        context: Context,
        f: DocumentFile,
        nome: String,
        tamanho: Long,
        cache: android.content.SharedPreferences,
    ): TipoArquivoImagem? {
        val baixo = nome.lowercase()
        return when {
            EXT_PESOS.any { baixo.endsWith(it) } -> tipoPeloNome(baixo, tamanho)
            baixo.endsWith(".gguf") && baixo.contains("mmproj") ->
                // Visão do Qwen2.5-VL, usada pelo Qwen Image Edit.
                if ("qwen2.5-vl" in baixo || "qwen2_5_vl" in baixo || "qwen2.5_vl" in baixo || "qwen25vl" in baixo)
                    TipoArquivoImagem.CODIFICADOR else null
            baixo.endsWith(".gguf") -> {
                val chave = "$nome|$tamanho"
                val arq = cache.getString(chave, null) ?: run {
                    val r = try {
                        context.contentResolver.openInputStream(f.uri)?.use { arquiteturaGguf(it) }
                    } catch (_: Throwable) {
                        null
                    } ?: GGUF_NAO_IMAGEM
                    cache.edit().putString(chave, r).apply()
                    r
                }
                when {
                    // Modelos de texto que servem de codificador (FLUX.2 usa Qwen3 ou Mistral; Qwen Image usa Qwen2.5-VL).
                    arq != GGUF_SEM_ARQ && arq !in ARQUITETURAS_IMAGEM && arq !in ARQUITETURAS_CODIFICADOR &&
                        ehCodificadorDeTexto(baixo) -> TipoArquivoImagem.CODIFICADOR
                    arq == GGUF_NAO_IMAGEM -> null
                    arq in ARQUITETURAS_CODIFICADOR -> TipoArquivoImagem.CODIFICADOR
                    arq == GGUF_SEM_ARQ -> pistaDoNome(baixo) ?: TipoArquivoImagem.COMPLETO
                    arq in ARQUITETURAS_IMAGEM -> pistaDoNome(baixo)?.takeIf { it != TipoArquivoImagem.COMPLETO }
                        ?: TipoArquivoImagem.DIFUSAO
                    else -> null
                }
            }
            else -> null
        }
    }

    /**
     * Só os modelos de texto que os geradores de imagem usam como codificador:
     * Qwen3 4B/8B (FLUX.2 Klein), Qwen2.5-VL (Qwen Image) e Mistral Small
     * (FLUX.2 dev). Outros modelos de conversa (ex.: Qwen3 0.6B) ficam de fora.
     */
    private fun ehCodificadorDeTexto(n: String): Boolean =
        !n.contains("embed") && !n.contains("image") &&
            // Qwen3.5 / Qwen3.6 são modelos de conversa, não o Qwen3 que o Klein usa.
            !Regex("""qwen3[._]\d""").containsMatchIn(n) && (
            Regex("""qwen3.*?(^|[^0-9.])(4b|8b)""").containsMatchIn(n) ||
                Regex("""qwen2[._-]?5[._-]?vl""").containsMatchIn(n) ||
                "mistral-small" in n || "mistral_small" in n
            )

    private fun pistaDoNome(n: String): TipoArquivoImagem? = when {
        "photomaker" in n || "photo_maker" in n || "photo-maker" in n -> TipoArquivoImagem.FOTOMAKER
        "esrgan" in n || "upscal" in n || "ampliad" in n || Regex("""(^|[^0-9])[24]x[_\-.]|x[24]plus""").containsMatchIn(n) ->
            TipoArquivoImagem.AMPLIADOR
        "lora" in n -> TipoArquivoImagem.LORA
        "vae" in n || n.startsWith("ae.") || "_ae." in n || "-ae." in n || "taesd" in n -> TipoArquivoImagem.VAE
        "clip_l" in n || "clip_g" in n || "clip-l" in n || "clip-g" in n || "t5xxl" in n || "umt5" in n ||
            "text_encoder" in n || "t5-v1" in n || "t5_v1" in n -> TipoArquivoImagem.CODIFICADOR
        "unet" in n || "flux" in n || "sd3" in n || "sd3.5" in n || "chroma" in n || "diffusion_model" in n ||
            "klein" in n || "kontext" in n || "qwen_image" in n || "qwen-image" in n || "z_image" in n || "z-image" in n ->
            TipoArquivoImagem.DIFUSAO
        else -> null
    }

    private fun tipoPeloNome(n: String, tamanho: Long): TipoArquivoImagem {
        pistaDoNome(n)?.let { return it }
        // Arquivos pequenos sem pista no nome quase sempre são LoRA.
        return if (tamanho < 400L * 1024 * 1024) TipoArquivoImagem.LORA else TipoArquivoImagem.COMPLETO
    }

    /** Para os testes: true se o GGUF serve para gerar imagem. */
    internal fun ggufEhImagem(entrada: InputStream): Boolean {
        val a = arquiteturaGguf(entrada)
        return a == GGUF_SEM_ARQ || a in ARQUITETURAS_IMAGEM
    }

    /**
     * Lê só o começo do GGUF. Retorna a arquitetura, "*" se não tiver
     * nenhuma, ou "-" se não for GGUF / passar do limite de leitura.
     */
    private fun arquiteturaGguf(entrada: InputStream): String {
        val dados = DataInputStream(BufferedInputStream(entrada, 64 * 1024))
        val leitor = LeitorLE(dados, limite = 32L * 1024 * 1024)
        return try {
            val magic = leitor.bytes(4)
            if (String(magic, Charsets.US_ASCII) != "GGUF") return GGUF_NAO_IMAGEM
            val versao = leitor.u32()
            if (versao < 2) return GGUF_NAO_IMAGEM
            leitor.u64() // número de tensores
            val nKv = leitor.u64()
            for (i in 0 until nKv) {
                val chave = leitor.texto()
                val tipo = leitor.u32().toInt()
                if (chave == "general.architecture" && tipo == TIPO_STRING) {
                    return leitor.texto().lowercase()
                }
                leitor.pular(tipo)
            }
            GGUF_SEM_ARQ
        } catch (_: LimiteExcedido) {
            GGUF_NAO_IMAGEM
        } catch (_: EOFException) {
            GGUF_NAO_IMAGEM
        }
    }

    private const val TIPO_STRING = 8
    private const val TIPO_ARRAY = 9

    private class LimiteExcedido : RuntimeException()

    private class LeitorLE(private val d: DataInputStream, private val limite: Long) {
        private var lidos = 0L

        private fun conta(n: Long) {
            lidos += n
            if (lidos > limite || n < 0) throw LimiteExcedido()
        }

        fun bytes(n: Int): ByteArray {
            conta(n.toLong())
            val b = ByteArray(n)
            d.readFully(b)
            return b
        }

        fun u32(): Long {
            conta(4)
            val b = ByteArray(4); d.readFully(b)
            return (b[0].toLong() and 0xff) or ((b[1].toLong() and 0xff) shl 8) or
                ((b[2].toLong() and 0xff) shl 16) or ((b[3].toLong() and 0xff) shl 24)
        }

        fun u64(): Long {
            val baixo = u32()
            val alto = u32()
            return baixo or (alto shl 32)
        }

        fun texto(): String {
            val n = u64()
            if (n < 0 || n > 1_000_000) throw LimiteExcedido()
            return String(bytes(n.toInt()), Charsets.UTF_8)
        }

        fun descartar(n: Long) {
            conta(n)
            var falta = n
            while (falta > 0) {
                val s = d.skip(falta)
                if (s <= 0) {
                    d.readByte()
                    falta -= 1
                } else {
                    falta -= s
                }
            }
        }

        private fun tamanhoFixo(tipo: Int): Int = when (tipo) {
            0, 1, 7 -> 1
            2, 3 -> 2
            4, 5, 6 -> 4
            10, 11, 12 -> 8
            else -> -1
        }

        fun pular(tipo: Int) {
            when (tipo) {
                TIPO_STRING -> { val n = u64(); descartar(n) }
                TIPO_ARRAY -> {
                    val sub = u32().toInt()
                    val n = u64()
                    if (sub == TIPO_STRING) {
                        for (i in 0 until n) { val k = u64(); descartar(k) }
                    } else {
                        val t = tamanhoFixo(sub)
                        if (t < 0) throw LimiteExcedido()
                        descartar(n * t)
                    }
                }
                else -> {
                    val t = tamanhoFixo(tipo)
                    if (t < 0) throw LimiteExcedido()
                    descartar(t.toLong())
                }
            }
        }
    }

    /** Apaga um arquivo da pasta de modelos (ou a pasta de um modelo em peças). */
    fun apagar(context: Context, m: ModeloImagem): Boolean = try {
        if (m.uri.scheme == "file" && File(m.uri.path ?: "").isDirectory) {
            return File(m.uri.path!!).deleteRecursively()
        }
        androidx.documentfile.provider.DocumentFile.fromSingleUri(context, m.uri)?.delete() == true ||
            android.provider.DocumentsContract.deleteDocument(context.contentResolver, m.uri)
    } catch (_: Throwable) {
        false
    }
}

package com.druk.lmplayground.imagem

import android.content.Context
import android.os.Bundle
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/**
 * Drivers da placa de vídeo (GPU) para o motor de imagem.
 *
 * O celular já vem com um driver Vulkan (o "do sistema"). Em GPUs Adreno
 * (Snapdragon) dá para usar outro driver sem root, pelo libadrenotools: o
 * Turnip (Mesa, código aberto) ou um driver Qualcomm mais novo, tirado de
 * outros aparelhos. São os mesmos pacotes .zip que Winlator, Yuzu e GameHub
 * usam (meta.json + a biblioteca .so).
 *
 * Os drivers ficam em files/drivers_gpu/<id>/ (área privada do app: o
 * Android só deixa carregar .so de lá).
 */
data class DriverGpu(
    val id: String,
    val nome: String,
    val versao: String,
    val descricao: String,
    val biblioteca: String,
    val pasta: File,
    val origem: String,
)

/** Resultado do teste de um driver (ou do processador). */
data class ResultadoTeste(
    val id: String,
    val nome: String,
    val status: Status,
    val gflops: Double = 0.0,
    /** Diferença para a conta feita no processador (0,01 = 1%). -1 = não conferido. */
    val erroRelativo: Double = -1.0,
    val gpu: String = "",
    val driverInfo: String = "",
    val mensagem: String = "",
    val quando: Long = System.currentTimeMillis(),
) {
    enum class Status { OK, ERRADO, FALHOU, TRAVOU, NAO_CARREGOU }

    val utilizavel: Boolean get() = status == Status.OK

    fun resumo(): String = when (status) {
        Status.OK -> String.format(java.util.Locale.US, "%.1f GFLOPS", gflops).replace('.', ',')
        Status.ERRADO -> "calcula errado (imagem sairia estragada)"
        Status.FALHOU -> "não funcionou" + if (mensagem.isNotBlank()) ": $mensagem" else ""
        Status.TRAVOU -> "travou o motor"
        Status.NAO_CARREGOU -> "não carregou neste celular (usou o do sistema)"
    }

    fun paraJson(): JSONObject = JSONObject()
        .put("id", id).put("nome", nome).put("status", status.name).put("gflops", gflops)
        .put("erro", erroRelativo).put("gpu", gpu).put("driverInfo", driverInfo)
        .put("mensagem", mensagem).put("quando", quando)

    companion object {
        fun deJson(o: JSONObject) = ResultadoTeste(
            id = o.optString("id"), nome = o.optString("nome"),
            status = runCatching { Status.valueOf(o.optString("status")) }.getOrDefault(Status.FALHOU),
            gflops = o.optDouble("gflops", 0.0), erroRelativo = o.optDouble("erro", -1.0),
            gpu = o.optString("gpu"), driverInfo = o.optString("driverInfo"),
            mensagem = o.optString("mensagem"), quando = o.optLong("quando"),
        )
    }
}

/** Um driver disponível para baixar no GitHub. */
data class DriverOnline(
    val repo: String,
    val tag: String,
    val titulo: String,
    val arquivo: String,
    val url: String,
    val tamanho: Long,
    val publicado: String,
    val pontos: Int,
    val familia: String,
) {
    /** Nome curto para mostrar. */
    val rotulo: String get() = arquivo.removeSuffix(".zip")
}

object DriversGpu {

    const val ID_SISTEMA = "sistema"
    const val ID_CPU = "cpu"
    const val ESCOLHA_AUTO = "auto"

    /** Para o serviço do motor: qual driver carregar. */
    const val K_DRIVER_PASTA = "driver_pasta"
    const val K_DRIVER_NOME = "driver_nome"
    const val K_TURBO = "turbo_gpu"

    /** Repositórios do GitHub com drivers no formato do adrenotools. */
    val REPOSITORIOS = listOf(
        "The412Banner/Banners-Turnip",
        "K11MCH1/AdrenoToolsDrivers",
    )

    fun pasta(ctx: Context): File = File(ctx.filesDir, "drivers_gpu").apply { mkdirs() }

    /** Pasta para onde o driver redireciona os arquivos que ele grava (cache de shaders). */
    fun pastaRedirecionar(ctx: Context): File = File(pasta(ctx), ".arquivos").apply { mkdirs() }

    private fun arquivoTestes(ctx: Context) = File(pasta(ctx), "testes.json")

    fun listar(ctx: Context): List<DriverGpu> =
        pasta(ctx).listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }
            ?.mapNotNull { ler(it) }?.sortedBy { it.nome.lowercase() } ?: emptyList()

    fun porId(ctx: Context, id: String): DriverGpu? =
        File(pasta(ctx), id).takeIf { it.isDirectory }?.let { ler(it) }

    private fun ler(dir: File): DriverGpu? {
        val meta = File(dir, "meta.json")
        val json = runCatching { JSONObject(meta.readText()) }.getOrNull()
        val lib = json?.optString("libraryName")?.takeIf { it.isNotBlank() && File(dir, it).exists() }
            ?: acharBiblioteca(dir) ?: return null
        val origem = runCatching { File(dir, ".origem").readText().trim() }.getOrDefault("")
        return DriverGpu(
            id = dir.name,
            nome = json?.optString("name")?.takeIf { it.isNotBlank() } ?: dir.name,
            versao = json?.optString("driverVersion").orEmpty(),
            descricao = json?.optString("description").orEmpty(),
            biblioteca = lib,
            pasta = dir,
            origem = origem,
        )
    }

    private fun acharBiblioteca(dir: File): String? {
        val sos = dir.listFiles()?.map { it.name }?.filter { it.endsWith(".so") } ?: return null
        return sos.firstOrNull { it.startsWith("vulkan.") }
            ?: sos.firstOrNull { it.startsWith("libvulkan") }
            ?: sos.singleOrNull()
    }

    /**
     * Instala um pacote .zip de driver (o mesmo formato do Winlator/Yuzu).
     * Os arquivos vão todos para a mesma pasta (sem subpastas).
     */
    fun importarZip(ctx: Context, entrada: InputStream, nomeSugerido: String, origem: String = ""): DriverGpu {
        val base = nomeSugerido.removeSuffix(".zip").replace(Regex("[^A-Za-z0-9._-]"), "_").take(60)
            .ifBlank { "driver" }
        var id = base
        var n = 2
        while (File(pasta(ctx), id).exists()) id = "${base}_${n++}"
        val tmp = File(pasta(ctx), ".instalando_$id")
        tmp.deleteRecursively()
        tmp.mkdirs()
        try {
            var total = 0L
            ZipInputStream(entrada.buffered()).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    if (e.isDirectory) continue
                    val nome = e.name.substringAfterLast('/').substringAfterLast('\\')
                    if (nome.isBlank() || nome.startsWith(".")) continue
                    val destino = File(tmp, nome)
                    destino.outputStream().use { saida ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            val lidos = zip.read(buf)
                            if (lidos < 0) break
                            total += lidos
                            if (total > 400L * 1024 * 1024) throw IllegalStateException("Pacote grande demais para ser um driver.")
                            saida.write(buf, 0, lidos)
                        }
                    }
                }
            }
            if (acharBibliotecaOuMeta(tmp) == null) {
                throw IllegalStateException(
                    "Esse .zip não parece um driver de GPU (falta a biblioteca .so / meta.json). " +
                        "Use os pacotes de driver do Winlator/Yuzu (Turnip ou Qualcomm)."
                )
            }
            if (origem.isNotBlank()) File(tmp, ".origem").writeText(origem)
            // Bibliotecas só leitura (o Android exige para código carregado depois).
            tmp.listFiles()?.filter { it.name.endsWith(".so") }?.forEach { it.setReadOnly() }
            val final = File(pasta(ctx), id)
            if (!tmp.renameTo(final)) throw IllegalStateException("Não consegui guardar o driver.")
            return ler(final) ?: throw IllegalStateException("O driver foi guardado, mas não consegui ler o meta.json.")
        } catch (t: Throwable) {
            tmp.deleteRecursively()
            throw t
        }
    }

    private fun acharBibliotecaOuMeta(dir: File): String? {
        val json = runCatching { JSONObject(File(dir, "meta.json").readText()) }.getOrNull()
        return json?.optString("libraryName")?.takeIf { it.isNotBlank() && File(dir, it).exists() }
            ?: acharBiblioteca(dir)
    }

    fun remover(ctx: Context, d: DriverGpu) {
        d.pasta.deleteRecursively()
        val r = lerTestes(ctx).toMutableMap()
        r.remove(d.id)
        salvarTestes(ctx, r)
    }

    // ---------- resultados dos testes ----------

    fun lerTestes(ctx: Context): Map<String, ResultadoTeste> = runCatching {
        val o = JSONObject(arquivoTestes(ctx).readText())
        o.keys().asSequence().associateWith { ResultadoTeste.deJson(o.getJSONObject(it)) }
    }.getOrDefault(emptyMap())

    fun salvarTestes(ctx: Context, r: Map<String, ResultadoTeste>) {
        val o = JSONObject()
        r.forEach { (k, v) -> o.put(k, v.paraJson()) }
        runCatching { arquivoTestes(ctx).writeText(o.toString()) }
    }

    /**
     * O melhor driver de placa de vídeo pelos testes (o mais rápido entre os
     * que calcularam certo). null = nenhum testado.
     */
    fun melhorGpu(testes: Map<String, ResultadoTeste>, instalados: Set<String>): ResultadoTeste? =
        testes.values.filter { it.utilizavel && it.id != ID_CPU && (it.id == ID_SISTEMA || it.id in instalados) }
            .maxByOrNull { it.gflops }

    /**
     * Qual driver usar, pela escolha guardada. null = o do sistema.
     */
    fun resolver(ctx: Context, escolha: String): DriverGpu? {
        val id = if (escolha == ESCOLHA_AUTO) {
            melhorGpu(lerTestes(ctx), listar(ctx).map { it.id }.toSet())?.id ?: ID_SISTEMA
        } else {
            escolha
        }
        if (id == ID_SISTEMA || id == ID_CPU) return null
        return porId(ctx, id)
    }

    /** Coloca no pedido do motor o driver a carregar. */
    fun colocarNoPedido(b: Bundle, d: DriverGpu?, turbo: Boolean) {
        b.putString(K_DRIVER_PASTA, d?.pasta?.absolutePath ?: "")
        b.putString(K_DRIVER_NOME, d?.biblioteca ?: "")
        b.putBoolean(K_TURBO, turbo)
    }

    // ---------- GitHub ----------

    /** Número do modelo da Adreno no nome da GPU ("Adreno (TM) 710" -> 710), ou null. */
    fun modeloAdreno(gpu: String): Int? =
        Regex("adreno[^0-9]*(\\d{3})", RegexOption.IGNORE_CASE).find(gpu)?.groupValues?.get(1)?.toIntOrNull()

    /** Adreno 710/720/722 (Snapdragon 6 Gen 1, 7s Gen 2, 7 Gen 4...): ainda fora da Mesa oficial. */
    private fun adrenoEspecial(m: Int) = m in setOf(710, 720, 722, 732, 735)

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        c.setRequestProperty("User-Agent", "Horus-IA")
        c.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            if (c.responseCode == 403) throw IllegalStateException("O GitHub limitou as consultas por agora. Tente de novo em uma hora.")
            if (c.responseCode !in 200..299) throw IllegalStateException("O GitHub respondeu ${c.responseCode}.")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    /**
     * Lista os drivers dos repositórios, com nota de compatibilidade para a
     * GPU deste celular (maior = melhor). Os que não servem ficam de fora.
     */
    fun catalogo(gpu: String): List<DriverOnline> {
        val modelo = modeloAdreno(gpu) ?: return emptyList()
        val lista = mutableListOf<DriverOnline>()
        var falha: Throwable? = null
        for (repo in REPOSITORIOS) {
            val texto = try {
                get("https://api.github.com/repos/$repo/releases?per_page=30")
            } catch (t: Throwable) {
                falha = t
                continue
            }
            val releases = JSONArray(texto)
            for (i in 0 until releases.length()) {
                val r = releases.getJSONObject(i)
                val tag = r.optString("tag_name")
                val titulo = r.optString("name").ifBlank { tag }
                val publicado = r.optString("published_at")
                val assets = r.optJSONArray("assets") ?: continue
                for (j in 0 until assets.length()) {
                    val a = assets.getJSONObject(j)
                    val nome = a.optString("name")
                    if (!nome.endsWith(".zip", ignoreCase = true)) continue
                    val (pontos, familia) = pontuar(repo, tag, titulo, nome, modelo)
                    if (pontos <= 0) continue
                    lista += DriverOnline(
                        repo = repo, tag = tag, titulo = titulo, arquivo = nome,
                        url = a.optString("browser_download_url"), tamanho = a.optLong("size"),
                        publicado = publicado, pontos = pontos, familia = familia,
                    )
                }
            }
        }
        if (lista.isEmpty() && falha != null) throw falha!!
        // Melhor nota primeiro; empate: mais novo primeiro.
        return lista.sortedWith(compareByDescending<DriverOnline> { it.pontos }.thenByDescending { it.publicado })
    }

    private fun pontuar(repo: String, tag: String, titulo: String, arquivo: String, modelo: Int): Pair<Int, String> {
        val a = arquivo.lowercase()
        val t = "$tag $titulo".lowercase()
        val qualcomm = Regex("^v\\d{3}").containsMatchIn(tag.lowercase()) || "qualcomm" in t || "qualcomm" in a
        val a8xx = "a8xx" in a || "8xx" in a || "gen8" in a
        val teste710 = "710" in a || "720" in a
        val gmem = "gmem" in a
        val banners = repo.startsWith("The412Banner")
        return when {
            modelo >= 800 -> when {
                a8xx -> 90 to "Turnip A8xx"
                else -> 0 to ""
            }
            adrenoEspecial(modelo) -> when {
                a8xx -> 0 to ""
                qualcomm -> 70 to "Qualcomm"
                banners && teste710 -> 100 to "Turnip A710/720"
                !banners && gmem -> 90 to "Turnip Gmem"
                !banners && teste710 -> 90 to "Turnip A710/720"
                !banners && ("710" in t || "720" in t) -> 75 to "Turnip"
                else -> 40 to "Turnip"
            }
            modelo >= 700 -> when {
                a8xx || teste710 -> 0 to ""
                qualcomm -> 75 to "Qualcomm"
                banners -> 90 to "Turnip"
                gmem -> 60 to "Turnip Gmem"
                else -> 80 to "Turnip"
            }
            modelo >= 600 -> when {
                a8xx || teste710 -> 0 to ""
                qualcomm -> if ("7xx" in t && "6xx" !in t) 0 to "" else 50 to "Qualcomm"
                banners -> 90 to "Turnip"
                else -> 80 to "Turnip"
            }
            else -> 0 to ""
        }
    }

    /** Até 3 recomendados, de famílias diferentes (para comparar no teste). */
    fun recomendados(catalogo: List<DriverOnline>, quantos: Int = 3): List<DriverOnline> {
        val escolhidos = mutableListOf<DriverOnline>()
        val familias = mutableSetOf<String>()
        fun pegar(d: DriverOnline?) {
            if (d != null && escolhidos.size < quantos && familias.add(d.familia)) escolhidos += d
        }
        // O melhor Turnip, o melhor Qualcomm (tecnologias diferentes) e depois variedade.
        pegar(catalogo.firstOrNull { it.familia != "Qualcomm" })
        pegar(catalogo.firstOrNull { it.familia == "Qualcomm" })
        catalogo.forEach { pegar(it) }
        return escolhidos
    }

    /** Já baixado? (mesmo arquivo do mesmo repositório) */
    fun instalado(ctx: Context, d: DriverOnline): DriverGpu? =
        listar(ctx).firstOrNull { it.origem == "${d.repo}/${d.tag}/${d.arquivo}" }

    /** Baixa e instala. [progresso] recebe (baixado, total). */
    fun baixar(ctx: Context, d: DriverOnline, progresso: (Long, Long) -> Unit): DriverGpu {
        instalado(ctx, d)?.let { return it }
        val tmp = File(ctx.cacheDir, "driver_download.zip")
        tmp.delete()
        val c = URL(d.url).openConnection() as HttpURLConnection
        c.connectTimeout = 20_000
        c.readTimeout = 60_000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "Horus-IA")
        try {
            if (c.responseCode !in 200..299) throw IllegalStateException("Download falhou (código ${c.responseCode}).")
            val total = c.contentLengthLong.takeIf { it > 0 } ?: d.tamanho
            var feito = 0L
            c.inputStream.use { entrada ->
                tmp.outputStream().use { saida ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        val n = entrada.read(buf)
                        if (n < 0) break
                        saida.write(buf, 0, n)
                        feito += n
                        progresso(feito, total)
                    }
                }
            }
        } finally {
            c.disconnect()
        }
        try {
            return tmp.inputStream().use { importarZip(ctx, it, d.rotulo, "${d.repo}/${d.tag}/${d.arquivo}") }
        } finally {
            tmp.delete()
        }
    }
}

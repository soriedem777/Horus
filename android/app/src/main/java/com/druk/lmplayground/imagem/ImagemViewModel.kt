package com.druk.lmplayground.imagem

import android.app.ActivityManager
import android.app.Application
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/** Estado de uma geração em andamento. */
sealed interface EstadoGeracao {
    data object Parado : EstadoGeracao
    data object LiberandoConversa : EstadoGeracao
    data object CarregandoModelo : EstadoGeracao
    data class Gerando(val passo: Long, val total: Long, val imagem: Int, val lote: Int) : EstadoGeracao
    data object Finalizando : EstadoGeracao
    data class Ampliando(val feito: Long, val total: Long) : EstadoGeracao
    /** Copiando o modelo para a área do app (só na primeira vez). */
    data class Copiando(val feito: Long, val total: Long) : EstadoGeracao
}

enum class Formato(val rotulo: String) { QUADRADO("Quadrado"), RETRATO("Retrato"), PAISAGEM("Paisagem") }

/** Tempo máximo do "Melhorar pedido", incluindo religar o modelo de conversa. */
private const val LIMITE_MELHORIA_MS = 120_000L

class ImagemViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("imagem_tela", Context.MODE_PRIVATE)

    // ---------- arquivos ----------
    var arquivos by mutableStateOf(ArquivosImagem(emptyList()))
        private set
    var procurando by mutableStateOf(false)
        private set
    var modeloEscolhido by mutableStateOf<ModeloImagem?>(null)
        private set
    var vaeEscolhido by mutableStateOf<ModeloImagem?>(null)
    val codificadoresEscolhidos = mutableStateListOf<ModeloImagem>()
    /** nome da LoRA -> peso */
    val lorasEscolhidas = mutableStateMapOf<String, Float>()
    var ampliadorEscolhido by mutableStateOf<ModeloImagem?>(null)

    // ---------- ajustes ----------
    var prompt by mutableStateOf(prefs.getString("prompt", "") ?: "")
    var negativo by mutableStateOf(prefs.getString("negativo", NEGATIVO_PADRAO) ?: NEGATIVO_PADRAO)
    var tamanho by mutableStateOf(prefs.getInt("tamanho", 512))
    var formato by mutableStateOf(
        runCatching { Formato.valueOf(prefs.getString("formato", "QUADRADO") ?: "QUADRADO") }.getOrDefault(Formato.QUADRADO)
    )
    var passos by mutableStateOf(prefs.getInt("passos", 20))
    var cfg by mutableStateOf(prefs.getFloat("cfg", 7f))
    var semente by mutableStateOf(prefs.getLong("semente", -1L))
    var metodo by mutableStateOf(prefs.getString("metodo", "euler_a") ?: "euler_a")
    var threads by mutableStateOf(prefs.getInt("threads", threadsPadrao()))
    var lote by mutableStateOf(prefs.getInt("lote", 1))
    var usarGpu by mutableStateOf(prefs.getBoolean("gpu", false))
    var economizarMemoria by mutableStateOf(prefs.getBoolean("economizar_memoria", true))
    var forca by mutableStateOf(prefs.getFloat("forca", 0.6f))
    var fotoPartida by mutableStateOf<File?>(null)
        private set

    // ---------- pessoa de referência ----------
    private val pastaRefs = File(app.filesDir, "referencias").apply { mkdirs() }
    /** Fotos da pessoa, por posição. Ficam guardadas no app até você tirar. */
    val referencias = androidx.compose.runtime.mutableStateMapOf<PosicaoReferencia, File>().apply {
        PosicaoReferencia.entries.forEach { p ->
            val f = File(pastaRefs, p.name.lowercase() + ".jpg")
            if (f.exists()) put(p, f)
        }
    }
    var usarReferencias by mutableStateOf(prefs.getBoolean("usar_referencias", false))
    var autorizacaoReferencias by mutableStateOf(prefs.getBoolean("autorizacao_referencias", false))

    fun definirReferencia(pos: PosicaoReferencia, uri: Uri) {
        viewModelScope.launch {
            val destino = File(pastaRefs, pos.name.lowercase() + ".jpg")
            val ok = withContext(Dispatchers.IO) {
                val tmp = copiarFoto(uri) ?: return@withContext false
                destino.delete()
                tmp.renameTo(destino) || run { tmp.copyTo(destino, overwrite = true); tmp.delete(); true }
            }
            if (ok) {
                referencias.remove(pos)
                referencias[pos] = destino
                usarReferencias = true
            } else {
                aviso = "Não consegui abrir essa imagem. Tente outra, ou segure o dedo no quadrado para escolher de arquivos."
            }
        }
    }

    fun removerReferencia(pos: PosicaoReferencia) {
        referencias.remove(pos)?.delete()
        if (referencias.isEmpty()) usarReferencias = false
    }

    private val referenciasAtivas: Boolean get() = usarReferencias && referencias.isNotEmpty()

    // ---------- realismo ----------
    var estilo by mutableStateOf(
        runCatching { EstiloImagem.valueOf(prefs.getString("estilo", "LIVRE") ?: "LIVRE") }.getOrDefault(EstiloImagem.LIVRE)
    )
    /** Agenda de ruído ("" = a do modelo). "karras" é a preferida para foto. */
    var agenda by mutableStateOf(prefs.getString("agenda", "") ?: "")
    /** Segunda passada em resolução maior (hires fix): mais detalhe fino. */
    var altaDefinicao by mutableStateOf(prefs.getBoolean("alta_definicao", false))
    var escalaHd by mutableStateOf(prefs.getFloat("escala_hd", 1.5f))
    var forcaHd by mutableStateOf(prefs.getFloat("forca_hd", 0.45f))

    // BuildConfig direto: não carrega a biblioteca nativa no processo do app.
    val gpuDisponivel: Boolean get() = com.druk.imagem.BuildConfig.COM_VULKAN

    // ---------- drivers da placa de vídeo ----------
    /** "auto" (o melhor testado), "sistema" ou o id de um driver baixado. */
    var driverEscolha by mutableStateOf(prefs.getString("driver_gpu", DriversGpu.ESCOLHA_AUTO) ?: DriversGpu.ESCOLHA_AUTO)
        private set
    var turboGpu by mutableStateOf(prefs.getBoolean("turbo_gpu", false))
    val driversInstalados = mutableStateListOf<DriverGpu>()
    val testesDrivers = mutableStateMapOf<String, ResultadoTeste>()
    /** Nome da placa de vídeo (do último teste), ex.: "Adreno (TM) 710". */
    var nomeGpu by mutableStateOf(prefs.getString("gpu_nome", "") ?: "")
        private set
    /** Texto do que está sendo feito agora com os drivers (null = nada). */
    var trabalhoDrivers by mutableStateOf<String?>(null)
        private set
    val catalogoDrivers = mutableStateListOf<DriverOnline>()
    var avisoDrivers by mutableStateOf<String?>(null)
    private var reiniciandoMotor = false

    // ---------- andamento e resultados ----------
    var estado by mutableStateOf<EstadoGeracao>(EstadoGeracao.Parado)
        private set
    var erro by mutableStateOf<String?>(null)
    var aviso by mutableStateOf<String?>(null)
    var previa by mutableStateOf<Bitmap?>(null)
        private set
    val resultados = mutableStateListOf<File>()
    var resultado by mutableStateOf<File?>(null)
        private set
    var infoResultado by mutableStateOf<String?>(null)
        private set
    val galeria = mutableStateListOf<File>()

    /** Texto do aviso de memória esperando confirmação ("Gerar mesmo assim"). */
    var avisoMemoria by mutableStateOf<String?>(null)
        private set

    var melhorando by mutableStateOf(false)
        private set

    /** Tarefa do "Melhorar pedido" em andamento (para o botão Cancelar). */
    private var tarefaMelhoria: kotlinx.coroutines.Job? = null

    /** O que a tela está fazendo agora, para avisar quando um toque for ignorado. */
    fun motivoOcupado(): String = when {
        melhorando -> "Espere: o Hórus está melhorando o pedido (ou toque em Cancelar)."
        else -> when (val e = estado) {
            EstadoGeracao.LiberandoConversa -> "Espere: liberando a memória do modelo de conversa."
            EstadoGeracao.CarregandoModelo -> "Espere: carregando o modelo de imagem."
            is EstadoGeracao.Gerando -> "Espere: gerando a imagem (ou toque em Cancelar)."
            EstadoGeracao.Finalizando -> "Espere: finalizando a imagem."
            is EstadoGeracao.Ampliando -> "Espere: ampliando a imagem."
            is EstadoGeracao.Copiando -> "Espere: copiando o modelo para o app (só na primeira vez)."
            EstadoGeracao.Parado -> ""
        }
    }

    /** Toque num botão com a tela ocupada: explica em vez de não fazer nada. */
    fun avisarOcupado() {
        aviso = motivoOcupado().ifBlank { null }
    }

    fun cancelarMelhoria() {
        tarefaMelhoria?.cancel()
    }
    var promptAnterior by mutableStateOf<String?>(null)
        private set

    val ocupado: Boolean get() = estado != EstadoGeracao.Parado || melhorando

    val largura: Int get() = dimensoes().first
    val altura: Int get() = dimensoes().second

    private var servico: Messenger? = null
    private var ligado = false
    private val pendentes = mutableListOf<Pair<Int, Bundle>>()
    private var gerarDepoisDeProcurar = false

    private val respostas = Messenger(object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            val d = msg.data
            when (msg.what) {
                ImagemService.MSG_PROGRESSO -> {
                    if (estado == EstadoGeracao.Parado) return
                    val feito = d.getLong(ImagemService.K_FEITO)
                    val total = d.getLong(ImagemService.K_TOTAL)
                    estado = when (d.getInt(ImagemService.K_ETAPA)) {
                        1 -> EstadoGeracao.CarregandoModelo
                        2 -> EstadoGeracao.Gerando(feito, total, d.getInt(ImagemService.K_INDICE, 1), d.getInt(ImagemService.K_LOTE, 1))
                        3 -> EstadoGeracao.Finalizando
                        4 -> EstadoGeracao.Ampliando(feito, total)
                        5 -> EstadoGeracao.Copiando(feito, total)
                        else -> estado
                    }
                }
                ImagemService.MSG_PREVIA -> {
                    if (estado == EstadoGeracao.Parado) return
                    val caminho = d.getString(ImagemService.K_ARQUIVO_PREVIA) ?: return
                    previa = BitmapFactory.decodeFile(caminho)
                }
                ImagemService.MSG_OCIOSO -> {
                    // Nada em andamento (já terminou): para de esperar.
                    if (estado != EstadoGeracao.Parado) {
                        estado = EstadoGeracao.Parado
                        previa = null
                        recuperarTrabalho()
                        carregarGaleria()
                    }
                }
                ImagemService.MSG_PRONTO -> {
                    try { ImagemService.arquivoProntoFora(getApplication()).delete() } catch (_: Throwable) {}
                    estado = EstadoGeracao.Parado
                    previa = null
                    val caminhos = d.getStringArrayList(ImagemService.K_CAMINHOS) ?: arrayListOf()
                    val novos = caminhos.map { File(it) }
                    resultados.clear()
                    resultados.addAll(novos)
                    resultado = novos.firstOrNull()
                    val qtd = if (novos.size > 1) "${novos.size} imagens prontas" else "Pronta"
                    infoResultado = "$qtd em ${d.getLong(ImagemService.K_SEGUNDOS)} s"
                    carregarGaleria()
                    atualizarCopias()
                }
                ImagemService.MSG_REINICIAR -> {
                    // O motor estava com outro driver: religa e manda de novo.
                    val pedido = d.getBundle(ImagemService.K_PEDIDO) ?: return
                    val tipo = d.getInt(ImagemService.K_PEDIDO_TIPO, ImagemService.MSG_GERAR)
                    reiniciandoMotor = true
                    desligar()
                    viewModelScope.launch {
                        kotlinx.coroutines.delay(900)
                        reiniciandoMotor = false
                        mandar(tipo, pedido)
                    }
                }
                ImagemService.MSG_ERRO -> {
                    estado = EstadoGeracao.Parado
                    previa = null
                    erro = explicarErro(d.getString(ImagemService.K_MENSAGEM))
                }
            }
        }
    })

    private val conexao = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            servico = Messenger(binder)
            val fila = pendentes.toList()
            pendentes.clear()
            fila.forEach { (oQue, dados) -> enviar(oQue, dados) }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            servico = null
            if (ligado) {
                try { getApplication<Application>().unbindService(this) } catch (_: Throwable) {}
            }
            ligado = false
            if (reiniciandoMotor) return
            if (estado != EstadoGeracao.Parado) {
                estado = EstadoGeracao.Parado
                previa = null
                erro = "O motor de imagem fechou de repente (provavelmente faltou memória). " +
                    "Tente um tamanho menor, menos imagens de uma vez ou um modelo mais leve."
            }
        }
    }

    init {
        ImagemModo.telasAbertas.incrementAndGet()
        atualizarDrivers()
        procurarModelos()
        carregarGaleria()
        atualizarCopias()
        recuperarTrabalho()
        // Pedido vindo da conversa ou da voz.
        viewModelScope.launch {
            ImagemModo.pedidoPendente.collect { pedido ->
                if (pedido != null) {
                    ImagemModo.pedidoPendente.value = null
                    prompt = pedido
                    promptAnterior = null
                    if (procurando || modeloEscolhido == null) gerarDepoisDeProcurar = true
                    else melhorarEGerar()
                }
            }
        }
    }

    /**
     * A tela abriu de novo: se uma imagem ainda está sendo feita (a tela tinha
     * fechado no meio), volta a acompanhar; se ficou pronta com a tela
     * fechada, mostra o resultado.
     */
    private fun recuperarTrabalho() {
        val app = getApplication<Application>()
        val pronta = ImagemService.arquivoProntoFora(app)
        if (pronta.exists()) {
            try {
                val linhas = pronta.readLines().filter { it.isNotBlank() }
                pronta.delete()
                val segundos = linhas.lastOrNull()?.toLongOrNull()
                val novos = (if (segundos != null) linhas.dropLast(1) else linhas).map { File(it) }.filter { it.exists() }
                if (novos.isNotEmpty()) {
                    resultados.clear()
                    resultados.addAll(novos)
                    resultado = novos.first()
                    infoResultado = "Ficou pronta enquanto você estava fora" + (segundos?.let { " ($it s)" } ?: "")
                }
            } catch (_: Throwable) {}
        }
        if (ImagemService.trabalhando(app)) {
            estado = EstadoGeracao.CarregandoModelo
            mandar(ImagemService.MSG_REGISTRAR, Bundle())
        }
    }

    /** Junta ao erro técnico do motor uma explicação em português. */
    private fun explicarErro(msg: String?): String? {
        if (msg == null) return null
        val dica = when {
            "cannot load component" in msg || "cannot identify model family" in msg ->
                "O motor não conseguiu montar o modelo. Causas comuns: o arquivo é só um pedaço de um modelo " +
                    "dividido em pastas, faltam partes (VAE ou codificador de texto, em \"Partes do modelo\"), " +
                    "o download veio incompleto, ou faltou memória (tente sem a placa de vídeo, 1 imagem, tamanho menor)."
            "unknown format" in msg || "invalid model source" in msg ->
                "O arquivo não está num formato que o motor lê, ou está corrompido/incompleto."
            "out of memory" in msg.lowercase() || "failed to allocate" in msg.lowercase() ->
                "Faltou memória. Tente um tamanho menor, 1 imagem por vez, sem alta definição, ou um modelo mais leve."
            "vulkan" in msg.lowercase() ->
                "Problema com a placa de vídeo. Desligue \"Usar a placa de vídeo\" e tente de novo."
            else -> null
        }
        return if (dica == null) msg else "$dica\n\nDetalhe técnico: $msg"
    }

    // ---------- modelos ----------

    fun procurarModelos() {
        if (procurando) return
        procurando = true
        viewModelScope.launch {
            val lista = withContext(Dispatchers.IO) {
                try { ModelosImagem.listar(getApplication()) } catch (_: Throwable) { ArquivosImagem(emptyList()) }
            }
            arquivos = lista
            val ultimo = prefs.getString("modelo", null)
            modeloEscolhido = lista.modelos.firstOrNull { it.nome == ultimo }
                ?: modeloEscolhido?.let { m -> lista.modelos.firstOrNull { it.nome == m.nome } }
                ?: lista.modelos.firstOrNull()
            vaeEscolhido = lista.vaes.firstOrNull { it.nome == prefs.getString("vae", null) }
            val cods = prefs.getStringSet("codificadores", emptySet()) ?: emptySet()
            codificadoresEscolhidos.clear()
            codificadoresEscolhidos.addAll(lista.codificadores.filter { it.nome in cods })
            if (modeloEscolhido?.tipo == TipoArquivoImagem.DIFUSAO) completarPartes()
            val loras = prefs.getStringSet("loras", emptySet()) ?: emptySet()
            val nomesLora = lista.loras.map { it.nome }.toSet()
            lorasEscolhidas.keys.toList().filter { it !in nomesLora }.forEach { lorasEscolhidas.remove(it) }
            lista.loras.filter { it.nome in loras }.forEach { l ->
                if (l.nome !in lorasEscolhidas) lorasEscolhidas[l.nome] = prefs.getFloat("lora_" + l.nome, 0.8f)
            }
            ampliadorEscolhido = lista.ampliadores.firstOrNull { it.nome == prefs.getString("ampliador", null) }
                ?: lista.ampliadores.firstOrNull()
            procurando = false
            if (gerarDepoisDeProcurar) {
                gerarDepoisDeProcurar = false
                if (modeloEscolhido == null) {
                    erro = "Pedido recebido, mas não achei nenhum modelo de imagem na pasta de modelos."
                } else {
                    melhorarEGerar()
                }
            }
        }
    }

    // ---------- arquivos do armazenamento e download por link ----------

    /** Arquivo de modelo escolhido em qualquer lugar do celular (Downloads, cartão...). */
    fun adicionarArquivo(uri: Uri) {
        val ctx = getApplication<Application>()
        val nome = androidx.documentfile.provider.DocumentFile.fromSingleUri(ctx, uri)?.name ?: ""
        if (nome.isNotEmpty() && !ModelosImagem.extensaoAceita(nome)) {
            erro = "\"$nome\" não é um formato de modelo que o motor lê. Aceitos: " +
                ModelosImagem.EXTENSOES.joinToString(", ") + "."
            return
        }
        ModelosImagem.adicionarArquivo(ctx, uri)
        aviso = "Adicionei $nome. Se o tipo estiver errado, ajuste em \"Gerenciar arquivos\"."
        procurarModelos()
    }

    /** Pasta inteira com modelos (todos os arquivos de modelo dela entram na lista). */
    fun adicionarPasta(uri: Uri) {
        ModelosImagem.adicionarPasta(getApplication(), uri)
        aviso = "Pasta adicionada. Procurando modelos nela…"
        procurarModelos()
    }

    /** Apaga um modelo baixado em peças (libera o espaço). */
    fun apagarModeloPecas(m: ModeloImagem) {
        if (ocupado) return
        desligar()
        viewModelScope.launch {
            withContext(Dispatchers.IO) { ModelosImagem.apagar(getApplication(), m) }
            if (modeloEscolhido?.uri == m.uri) modeloEscolhido = null
            aviso = "Apaguei ${m.nome}."
            procurarModelos()
        }
    }

    fun esquecer(m: ModeloImagem) {
        ModelosImagem.esquecer(getApplication(), m)
        if (modeloEscolhido?.uri == m.uri) modeloEscolhido = null
        procurarModelos()
    }

    fun esquecerPasta(uri: String) {
        ModelosImagem.esquecerPasta(getApplication(), uri)
        procurarModelos()
    }

    /** Espaço usado pelas cópias internas dos modelos. */
    var bytesCopias by mutableStateOf(0L)
        private set

    fun atualizarCopias() {
        viewModelScope.launch {
            bytesCopias = withContext(Dispatchers.IO) {
                ImagemService.pastaCopias(getApplication()).listFiles()?.sumOf { it.length() } ?: 0L
            }
        }
    }

    /** Apaga as cópias internas (na próxima geração elas são feitas de novo, se precisar). */
    fun limparCopias() {
        if (ocupado) return
        desligar()
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                ImagemService.pastaCopias(getApplication()).listFiles()?.forEach { it.delete() }
            }
            aviso = "Cópias internas apagadas."
            atualizarCopias()
        }
    }

    val pastasExtras: List<String> get() = ModelosImagem.pastasExternas(getApplication()).toList()

    fun definirTipo(m: ModeloImagem, tipo: TipoArquivoImagem?) {
        ModelosImagem.definirTipo(getApplication(), m, tipo)
        procurarModelos()
    }

    /** Texto do download por link em andamento (null = nenhum). */
    var downloadTexto by mutableStateOf<String?>(null)
        private set
    var downloadFracao by mutableStateOf<Float?>(null)
        private set
    private var downloadNome: String? = null

    /**
     * Baixa um modelo por link direto (Hugging Face, Civitai, etc.) para a
     * pasta de modelos, com notificação de progresso.
     */
    fun baixarPorLink(link: String, nomeDado: String, destino: Uri? = null) {
        val ctx = getApplication<Application>()
        val pasta = destino ?: com.druk.lmplayground.storage.StoragePreferences(ctx).modelStorageUri
            ?: run { erro = "Escolha primeiro a pasta de modelos (Configurações → Modelos)."; return }
        var url = link.trim()
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            erro = "Cole um link que comece com https://"
            return
        }
        // Página do Hugging Face (/blob/) -> arquivo direto (/resolve/).
        if ("huggingface.co" in url && "/blob/" in url) url = url.replace("/blob/", "/resolve/")
        val doLink = try {
            java.net.URLDecoder.decode(Uri.parse(url).lastPathSegment ?: "", "UTF-8")
        } catch (_: Throwable) {
            ""
        }
        var nome = nomeDado.trim().ifBlank { doLink }
        if (!ModelosImagem.extensaoAceita(nome)) {
            if (nomeDado.isBlank() && doLink.isNotBlank() && "." !in doLink) {
                nome = "$doLink.safetensors" // ex.: links da Civitai sem nome de arquivo
            } else if (nomeDado.isNotBlank() && "." !in nomeDado) {
                nome = nomeDado.trim() + ".safetensors"
            } else {
                erro = "Não sei o formato desse arquivo. Escreva o nome com a extensão (ex.: meu-modelo.safetensors ou .gguf)."
                return
            }
        }
        nome = nome.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        val trabalho = "imagem_download_$nome"
        val dados = androidx.work.Data.Builder()
            .putString(com.druk.lmplayground.download.DownloadWorker.KEY_URL, url)
            .putString(com.druk.lmplayground.download.DownloadWorker.KEY_FILENAME, nome)
            .putString(com.druk.lmplayground.download.DownloadWorker.KEY_MODEL_NAME, nome)
            .putString(com.druk.lmplayground.download.DownloadWorker.KEY_STORAGE_URI, pasta.toString())
            .putString(com.druk.lmplayground.download.DownloadWorker.KEY_WORK_NAME, trabalho)
            .build()
        val pedido = androidx.work.OneTimeWorkRequestBuilder<com.druk.lmplayground.download.DownloadWorker>()
            .setInputData(dados)
            .setConstraints(
                androidx.work.Constraints.Builder().setRequiredNetworkType(androidx.work.NetworkType.CONNECTED).build()
            )
            .addTag(com.druk.lmplayground.download.DownloadWorker.TAG_MODEL_DOWNLOAD)
            .addTag(nome)
            .build()
        val wm = androidx.work.WorkManager.getInstance(ctx)
        wm.enqueueUniqueWork(trabalho, androidx.work.ExistingWorkPolicy.KEEP, pedido)
        downloadNome = nome
        downloadTexto = "Baixando $nome…"
        downloadFracao = null
        viewModelScope.launch {
            wm.getWorkInfosForUniqueWorkFlow(trabalho).collect { lista ->
                val info = lista.firstOrNull() ?: return@collect
                when (info.state) {
                    androidx.work.WorkInfo.State.SUCCEEDED -> {
                        downloadTexto = null
                        downloadFracao = null
                        aviso = "$nome baixado! Já aparece na lista de modelos."
                        procurarModelos()
                    }
                    androidx.work.WorkInfo.State.FAILED, androidx.work.WorkInfo.State.CANCELLED -> {
                        downloadTexto = null
                        downloadFracao = null
                        val motivo = info.outputData.getString(com.druk.lmplayground.download.DownloadWorker.KEY_ERROR)
                        erro = "O download de $nome não terminou" + (motivo?.let { ": $it" } ?: ".") +
                            " Alguns sites pedem login (ex.: modelos fechados no Hugging Face ou na Civitai): " +
                            "nesse caso baixe pelo navegador e use \"Escolher arquivo\"."
                    }
                    androidx.work.WorkInfo.State.ENQUEUED -> if (info.runAttemptCount > 0) {
                        // A tentativa anterior falhou (rede ou pasta) e o download espera para tentar de novo.
                        downloadFracao = null
                        downloadTexto = "O download de $nome falhou e vai tentar de novo " +
                            "(tentativa ${info.runAttemptCount + 1}). Confira a internet. Se continuar, " +
                            "toque em Cancelar download, baixe pelo navegador e use \"Escolher arquivo\"."
                    }
                    else -> {
                        val p = info.progress
                        val baixado = p.getLong(com.druk.lmplayground.download.DownloadWorker.KEY_BYTES_DOWNLOADED, 0L)
                        val total = p.getLong(com.druk.lmplayground.download.DownloadWorker.KEY_TOTAL_BYTES, 0L)
                        downloadFracao = if (total > 0) baixado.toFloat() / total else null
                        downloadTexto = "Baixando $nome: " + tamanhoLegivel(baixado) +
                            (if (total > 0) " de " + tamanhoLegivel(total) else "")
                    }
                }
            }
        }
    }

    // ---------- procurar o arquivo completo numa página do Hugging Face ----------

    /** Arquivo completo encontrado na página de um modelo. */
    data class ArquivoRepo(val nome: String, val tamanho: Long, val url: String, val aviso: String?)

    var procurandoRepo by mutableStateOf(false)
        private set
    var arquivosRepo by mutableStateOf<List<ArquivoRepo>?>(null)
        private set
    var erroRepo by mutableStateOf<String?>(null)
        private set

    /** Uma peça de um modelo dividido em pastas, e para onde ela vai. */
    data class Peca(val pasta: String, val arquivoRepo: String, val nomeLocal: String, val tamanho: Long)

    /** Peças do modelo (unet, vae, text_encoder, text_encoder_2), se a página tiver. */
    var pecasRepo by mutableStateOf<List<Peca>?>(null)
        private set
    var repoAtual by mutableStateOf<String?>(null)
        private set

    /** "owner/nome" a partir de um link de página do Hugging Face (ou do próprio "owner/nome"). */
    private fun repoDoLink(link: String): String? {
        var t = link.trim().substringBefore('?').removeSuffix("/")
        t = t.removePrefix("https://").removePrefix("http://").removePrefix("www.")
        t = t.removePrefix("huggingface.co/").removePrefix("hf.co/")
        val partes = t.split('/').filter { it.isNotBlank() }
        if (partes.size < 2) return null
        if (partes[0] in setOf("datasets", "spaces")) return null
        if (partes[0].startsWith("http")) return null
        return partes[0] + "/" + partes[1]
    }

    /** O link é de um arquivo (para baixar direto) ou de uma página de modelo? */
    fun ehLinkDeArquivo(link: String): Boolean {
        val l = link.lowercase().substringBefore('?')
        return "/resolve/" in l || "/blob/" in l || ModelosImagem.extensaoAceita(l)
    }

    /**
     * Lista os arquivos completos (um arquivo só, na raiz) da página do modelo.
     * Os pedaços dentro das pastas unet, vae, text_encoder ficam de fora.
     */
    fun procurarNoRepo(link: String) {
        val repo = repoDoLink(link) ?: run {
            erroRepo = "Não entendi o link. Cole o endereço da página do modelo, ex.: huggingface.co/dono/modelo"
            return
        }
        procurandoRepo = true
        erroRepo = null
        arquivosRepo = null
        viewModelScope.launch {
            val resultado = withContext(Dispatchers.IO) {
                try {
                    val url = java.net.URL("https://huggingface.co/api/models/$repo/tree/main")
                    val con = url.openConnection() as java.net.HttpURLConnection
                    con.connectTimeout = 15000
                    con.readTimeout = 20000
                    con.setRequestProperty("User-Agent", "HorusIA")
                    val codigo = con.responseCode
                    if (codigo == 401 || codigo == 403) {
                        return@withContext Result.failure<List<ArquivoRepo>>(IllegalStateException(
                            "Esse modelo pede login no Hugging Face. Baixe pelo navegador e use \"Escolher arquivo\"."))
                    }
                    if (codigo == 404) {
                        return@withContext Result.failure<List<ArquivoRepo>>(IllegalStateException("Não achei o modelo \"$repo\"."))
                    }
                    val texto = con.inputStream.bufferedReader().use { it.readText() }
                    val arr = org.json.JSONArray(texto)
                    val lista = mutableListOf<ArquivoRepo>()
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        if (o.optString("type") != "file") continue
                        val caminho = o.optString("path")
                        if ('/' in caminho) continue
                        if (!ModelosImagem.extensaoAceita(caminho)) continue
                        val tamanho = o.optJSONObject("lfs")?.optLong("size") ?: o.optLong("size")
                        if (tamanho < 50L * 1024 * 1024) continue
                        val baixo = caminho.lowercase()
                        val aviso = when {
                            ModelosImagem.explicacaoPedaco(caminho) != null -> "pedaço, não serve sozinho"
                            "inpaint" in baixo -> "versão para editar partes da foto (não é a comum)"
                            "fp32" in baixo -> "versão pesada (fp32); prefira a fp16 se houver"
                            else -> null
                        }
                        lista += ArquivoRepo(caminho, tamanho, "https://huggingface.co/$repo/resolve/main/" +
                            caminho.split('/').joinToString("/") { Uri.encode(it) }, aviso)
                    }
                    Result.success(lista.sortedWith(compareBy<ArquivoRepo> { it.aviso != null }.thenBy { it.tamanho }))
                        .also { pecasEncontradas = buscarPecas(repo) }
                } catch (t: Throwable) {
                    Result.failure(IllegalStateException("Não consegui consultar o Hugging Face: ${t.message ?: t.javaClass.simpleName}"))
                }
            }
            procurandoRepo = false
            repoAtual = repo
            pecasRepo = pecasEncontradas
            pecasEncontradas = null
            resultado.onSuccess { l ->
                arquivosRepo = l
                if (l.isEmpty() && pecasRepo.isNullOrEmpty()) {
                    erroRepo = "Não achei nada que o Hórus consiga usar nessa página. Se for um ControlNet, LoRA de " +
                        "outro formato ou um modelo dividido em muitas partes, procure uma versão \"single file\" ou GGUF."
                }
            }.onFailure { erroRepo = it.message }
        }
    }

    fun limparBuscaRepo() {
        arquivosRepo = null
        erroRepo = null
        pecasRepo = null
        repoAtual = null
    }

    @Volatile private var pecasEncontradas: List<Peca>? = null

    /**
     * Procura as peças de um modelo em formato "diffusers": unet (a que
     * desenha), vae (cores) e text_encoder/text_encoder_2 (leem o pedido).
     * Prefere as versões fp16 (metade do tamanho). Retorna null se não for
     * um modelo em peças que o motor saiba juntar.
     */
    private fun buscarPecas(repo: String): List<Peca>? = try {
        val pecas = mutableListOf<Peca>()
        for (pasta in listOf("unet", "vae", "text_encoder", "text_encoder_2")) {
            val url = java.net.URL("https://huggingface.co/api/models/$repo/tree/main/$pasta")
            val con = url.openConnection() as java.net.HttpURLConnection
            con.connectTimeout = 15000
            con.readTimeout = 20000
            con.setRequestProperty("User-Agent", "HorusIA")
            if (con.responseCode != 200) {
                if (pasta == "unet") return null else continue
            }
            val arr = org.json.JSONArray(con.inputStream.bufferedReader().use { it.readText() })
            val arquivos = (0 until arr.length()).map { arr.getJSONObject(it) }
                .filter { it.optString("type") == "file" }
                .map { it.optString("path") to (it.optJSONObject("lfs")?.optLong("size") ?: it.optLong("size")) }
            val base = if (pasta == "unet" || pasta == "vae") "diffusion_pytorch_model" else "model"
            val escolhido = arquivos.firstOrNull { it.first == "$pasta/$base.fp16.safetensors" }
                ?: arquivos.firstOrNull { it.first == "$pasta/$base.safetensors" }
            if (escolhido == null) {
                if (pasta == "unet") return null else continue
            }
            pecas += Peca(pasta, escolhido.first, "$base.safetensors", escolhido.second)
        }
        // Precisa pelo menos de unet + vae + um codificador de texto.
        if (pecas.any { it.pasta == "vae" } && pecas.any { it.pasta.startsWith("text_encoder") }) pecas else null
    } catch (_: Throwable) {
        null
    }

    /** Baixa todas as peças, uma depois da outra, e junta numa pasta que o motor lê. */
    fun baixarPecas() {
        val repo = repoAtual ?: return
        val pecas = pecasRepo ?: return
        val ctx = getApplication<Application>()
        val destino = java.io.File(ModelosImagem.pastaPecas(ctx), repo.replace('/', '_').let { d ->
            d.substringBefore('_') + "__" + d.substringAfter('_')
        })
        val total = pecas.sumOf { it.tamanho }
        val livre = android.os.StatFs(ModelosImagem.pastaPecas(ctx).absolutePath).availableBytes
        if (livre < total + 300L * 1024 * 1024) {
            erro = "Falta espaço: as peças somam ${gb(total)} e há ${gb(livre)} livres."
            return
        }
        java.io.File(destino, ModelosImagem.MARCA_PRONTO).delete()
        val wm = androidx.work.WorkManager.getInstance(ctx)
        val trabalho = "imagem_pecas_" + destino.name
        var cadeia: androidx.work.WorkContinuation? = null
        pecas.forEach { p ->
            val pasta = java.io.File(destino, p.pasta).apply { mkdirs() }
            val nomeTela = destino.name.substringAfter("__") + " · " + p.pasta
            val dados = androidx.work.Data.Builder()
                .putString(com.druk.lmplayground.download.DownloadWorker.KEY_URL,
                    "https://huggingface.co/$repo/resolve/main/" + p.arquivoRepo.split('/').joinToString("/") { Uri.encode(it) })
                .putString(com.druk.lmplayground.download.DownloadWorker.KEY_FILENAME, p.nomeLocal)
                .putString(com.druk.lmplayground.download.DownloadWorker.KEY_MODEL_NAME, nomeTela)
                .putString(com.druk.lmplayground.download.DownloadWorker.KEY_STORAGE_URI, Uri.fromFile(pasta).toString())
                .putString(com.druk.lmplayground.download.DownloadWorker.KEY_WORK_NAME, trabalho)
                .build()
            val pedido = androidx.work.OneTimeWorkRequestBuilder<com.druk.lmplayground.download.DownloadWorker>()
                .setInputData(dados)
                .setConstraints(androidx.work.Constraints.Builder().setRequiredNetworkType(androidx.work.NetworkType.CONNECTED).build())
                .addTag(com.druk.lmplayground.download.DownloadWorker.TAG_MODEL_DOWNLOAD)
                .addTag("peca_" + p.pasta)
                .build()
            cadeia = cadeia?.then(pedido) ?: wm.beginUniqueWork(trabalho, androidx.work.ExistingWorkPolicy.REPLACE, pedido)
        }
        cadeia?.enqueue() ?: return
        val nomeModelo = destino.name.substringAfter("__")
        downloadNome = null
        downloadTrabalho = trabalho
        downloadTexto = "Baixando $nomeModelo em ${pecas.size} peças (${gb(total)})…"
        downloadFracao = null
        aviso = "Baixando as ${pecas.size} peças de $nomeModelo. Quando terminar, ele aparece na lista como \"$nomeModelo (peças)\"."
        viewModelScope.launch {
            wm.getWorkInfosForUniqueWorkFlow(trabalho).collect { lista ->
                if (lista.isEmpty()) return@collect
                val falhou = lista.firstOrNull { it.state == androidx.work.WorkInfo.State.FAILED || it.state == androidx.work.WorkInfo.State.CANCELLED }
                when {
                    lista.all { it.state == androidx.work.WorkInfo.State.SUCCEEDED } -> {
                        withContext(Dispatchers.IO) { java.io.File(destino, ModelosImagem.MARCA_PRONTO).writeText(repo) }
                        downloadTexto = null
                        downloadFracao = null
                        downloadTrabalho = null
                        aviso = "$nomeModelo pronto! Já aparece na lista de modelos."
                        procurarModelos()
                    }
                    falhou != null -> {
                        downloadTexto = null
                        downloadFracao = null
                        downloadTrabalho = null
                        val motivo = falhou.outputData.getString(com.druk.lmplayground.download.DownloadWorker.KEY_ERROR)
                        erro = "O download das peças de $nomeModelo parou" + (motivo?.let { ": $it" } ?: ".") +
                            " Toque em Procurar e em \"Baixar em peças\" de novo para continuar."
                    }
                    else -> {
                        val feitas = lista.count { it.state == androidx.work.WorkInfo.State.SUCCEEDED }
                        val rodando = lista.firstOrNull { it.state == androidx.work.WorkInfo.State.RUNNING }
                        val baixado = rodando?.progress?.getLong(com.druk.lmplayground.download.DownloadWorker.KEY_BYTES_DOWNLOADED, 0L) ?: 0L
                        val totalPeca = rodando?.progress?.getLong(com.druk.lmplayground.download.DownloadWorker.KEY_TOTAL_BYTES, 0L) ?: 0L
                        val jaFeito = pecas.take(feitas).sumOf { it.tamanho }
                        downloadFracao = if (total > 0) ((jaFeito + baixado).toFloat() / total) else null
                        downloadTexto = "Baixando $nomeModelo: peça ${(feitas + 1).coerceAtMost(pecas.size)} de ${pecas.size}" +
                            (if (totalPeca > 0) " (${tamanhoLegivel(baixado)} de ${tamanhoLegivel(totalPeca)})" else "")
                    }
                }
            }
        }
    }

    private var downloadTrabalho: String? = null

    fun cancelarDownload() {
        val wm = androidx.work.WorkManager.getInstance(getApplication())
        downloadTrabalho?.let { wm.cancelUniqueWork(it) }
        downloadNome?.let { wm.cancelUniqueWork("imagem_download_$it") }
    }

    /** Baixa o modelo do livro para a pasta interna do app (o motor lê direto, sem cópia). */
    fun baixarModeloDoLivro() {
        val ctx = getApplication<Application>()
        val pasta = ModelosImagem.pastaInterna(ctx)
        val livre = android.os.StatFs(pasta.absolutePath).availableBytes
        if (livre < MODELO_DO_LIVRO.tamanho + 300L * 1024 * 1024) {
            erro = "Falta espaço: o modelo do livro tem ${gb(MODELO_DO_LIVRO.tamanho)} e há ${gb(livre)} livres."
            return
        }
        baixarPorLink(MODELO_DO_LIVRO.url, MODELO_DO_LIVRO.arquivo, Uri.fromFile(pasta))
    }

    fun modeloDoLivroBaixado(): ModeloImagem? =
        arquivos.modelos.firstOrNull { it.nome == MODELO_DO_LIVRO.arquivo }

    fun escolherModelo(m: ModeloImagem) {
        val mudou = modeloEscolhido?.nome != m.nome
        modeloEscolhido = m
        prefs.edit().putString("modelo", m.nome).apply()
        if (!mudou) return
        val n = m.nome.lowercase()
        when {
            "klein" in n || "flux2" in n || "flux.2" in n || "flux-2" in n -> {
                val base = "base" in n
                passos = if (base) 20 else 4
                cfg = if (base) 4f else 1f
                metodo = "euler"
                agenda = ""
                if (tamanho < 512) tamanho = 512
                aviso = "FLUX.2: ajustei passos e CFG. Aceita fotos de referência da pessoa."
            }
            "qwen" in n && "edit" in n -> {
                passos = 20
                cfg = 2.5f
                metodo = "euler"
                agenda = ""
                if (tamanho < 512) tamanho = 512
                aviso = "Qwen Image Edit: ajustei passos e CFG. Aceita até 3 fotos de referência."
            }
            "kontext" in n -> {
                passos = 20
                cfg = 1f
                metodo = "euler"
                agenda = ""
                if (tamanho < 512) tamanho = 512
                aviso = "Kontext: aceita 1 foto de referência (use o rosto de frente)."
            }
            "flux" in n || "chroma" in n -> {
                passos = if ("schnell" in n) 4 else 20
                cfg = 1f
                metodo = "euler"
                if (tamanho < 512) tamanho = 512
                aviso = "Flux: ajustei passos, CFG 1 e amostrador Euler."
            }
            m.rapido -> {
                passos = 4
                cfg = 1f
                metodo = "euler_a"
                aviso = "Modelo rápido: ajustei para 4 passos e CFG 1."
            }
        }
        if (m.ehGrande && tamanho < 512) tamanho = 512
        if (m.tipo == TipoArquivoImagem.DIFUSAO) completarPartes()
    }

    /** Para modelos só de difusão: escolhe sozinho VAE e codificadores se ninguém escolheu. */
    private fun completarPartes() {
        val n = modeloEscolhido?.nome?.lowercase() ?: return
        if (vaeEscolhido == null) {
            vaeEscolhido = when {
                "klein" in n || "flux2" in n || "flux.2" in n -> arquivos.vaes.firstOrNull { "flux2" in it.nome.lowercase() || "flux.2" in it.nome.lowercase() }
                "qwen" in n -> arquivos.vaes.firstOrNull { "qwen" in it.nome.lowercase() }
                else -> null
            } ?: arquivos.vaes.firstOrNull()
        }
        if (codificadoresEscolhidos.isNotEmpty()) return
        val cods = arquivos.codificadores
        fun acha(vararg termos: String) = cods.firstOrNull { c -> termos.all { it in c.nome.lowercase() } }
        val escolhidos = when {
            "klein" in n && "9b" in n -> listOfNotNull(acha("qwen3", "8b") ?: acha("qwen3"))
            "klein" in n -> listOfNotNull(acha("qwen3", "4b") ?: acha("qwen3"))
            "flux2" in n || "flux.2" in n -> listOfNotNull(acha("mistral"))
            "qwen" in n -> listOfNotNull(
                cods.firstOrNull { c -> val x = c.nome.lowercase(); "mmproj" !in x && ("2.5-vl" in x || "2_5_vl" in x || "2.5_vl" in x || "25vl" in x) },
                cods.firstOrNull { it.chaveCodificador == "llm_vision_path" }
            )
            else -> listOfNotNull(
                cods.firstOrNull { it.chaveCodificador == "clip_l_path" },
                cods.firstOrNull { it.chaveCodificador == "clip_g_path" && ("sd3" in n) },
                cods.firstOrNull { it.chaveCodificador == "t5xxl_path" },
            )
        }
        codificadoresEscolhidos.addAll(escolhidos)
    }

    fun alternarCodificador(m: ModeloImagem) {
        if (codificadoresEscolhidos.any { it.nome == m.nome }) {
            codificadoresEscolhidos.removeAll { it.nome == m.nome }
        } else {
            codificadoresEscolhidos.removeAll { it.chaveCodificador == m.chaveCodificador }
            codificadoresEscolhidos += m
        }
    }

    fun alternarLora(m: ModeloImagem) {
        if (m.nome in lorasEscolhidas) lorasEscolhidas.remove(m.nome) else lorasEscolhidas[m.nome] = 0.8f
    }

    /**
     * Escolhe o estilo e coloca os ajustes que dão foto mais real para o tipo
     * de modelo: DPM++ 2M + Karras, CFG mais baixo, mais passos e alta
     * definição. Modelos rápidos (turbo/lightning/lcm) mantêm poucos passos.
     */
    fun escolherEstilo(e: EstiloImagem) {
        estilo = e
        if (!e.realista) return
        val m = modeloEscolhido
        val n = m?.nome?.lowercase() ?: ""
        when {
            m == null -> {}
            "flux" in n || "chroma" in n -> {
                // Flux já é realista por natureza; só garante a agenda própria.
                agenda = ""
            }
            m.rapido -> {
                metodo = if ("lcm" in n) "lcm" else "dpm++2m"
                agenda = if ("lcm" in n) "" else "karras"
                passos = 6
                cfg = if ("lcm" in n) 1.5f else 2f
            }
            m.ehGrande -> {
                metodo = "dpm++2m"
                agenda = "karras"
                passos = 30
                cfg = 4.5f
                if (tamanho < 768) tamanho = 768
            }
            else -> {
                metodo = "dpm++2m"
                agenda = "karras"
                passos = 28
                cfg = 5f
                if (tamanho < 512) tamanho = 512
            }
        }
        if (e == EstiloImagem.RETRATO) formato = Formato.RETRATO
        if (e == EstiloImagem.PAISAGEM) formato = Formato.PAISAGEM
        aviso = "Estilo ${e.rotulo}: ajustei amostrador, passos e CFG para foto real. " +
            "Ligue \"Alta definição\" para mais detalhe (demora mais)."
    }

    // ---------- foto de partida ----------

    fun definirFoto(uri: Uri) {
        viewModelScope.launch {
            val f = withContext(Dispatchers.IO) { copiarFoto(uri) }
            if (f == null) {
                aviso = "Não consegui abrir essa imagem. Tente outra."
            } else {
                fotoPartida = f
                aviso = "Foto de partida escolhida. Força menor = mais parecida com a foto."
            }
        }
    }

    fun usarComoPartida(f: File) {
        viewModelScope.launch {
            val copia = withContext(Dispatchers.IO) { copiarFoto(Uri.fromFile(f)) }
            if (copia != null) {
                fotoPartida = copia
                aviso = "Esta imagem agora é a foto de partida (para fazer variações)."
            }
        }
    }

    fun tirarFoto() {
        fotoPartida?.delete()
        fotoPartida = null
    }

    private fun copiarFoto(uri: Uri): File? = try {
        val ctx = getApplication<Application>()
        val bmp = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
        if (bmp == null) {
            null
        } else {
            val maior = maxOf(bmp.width, bmp.height)
            val escala = if (maior > 1024) 1024f / maior else 1f
            val reduzida = if (escala < 1f) {
                Bitmap.createScaledBitmap(bmp, (bmp.width * escala).roundToInt(), (bmp.height * escala).roundToInt(), true)
            } else {
                bmp
            }
            // Desenho em PNG com fundo transparente: JPEG deixaria o fundo preto.
            val semAlfa = if (reduzida.hasAlpha()) {
                Bitmap.createBitmap(reduzida.width, reduzida.height, Bitmap.Config.ARGB_8888).also { b ->
                    val c = android.graphics.Canvas(b)
                    c.drawColor(android.graphics.Color.WHITE)
                    c.drawBitmap(reduzida, 0f, 0f, null)
                }
            } else {
                reduzida
            }
            val destino = File(ctx.cacheDir, "foto_partida_${System.currentTimeMillis()}.jpg")
            destino.outputStream().use { semAlfa.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            if (semAlfa !== reduzida) semAlfa.recycle()
            if (reduzida !== bmp) reduzida.recycle()
            bmp.recycle()
            destino
        }
    } catch (_: Throwable) {
        null
    }

    // ---------- gerar ----------

    private fun dimensoes(): Pair<Int, Int> {
        fun r64(v: Float) = ((v / 64f).roundToInt() * 64).coerceAtLeast(64)
        val b = tamanho.toFloat()
        return when (formato) {
            Formato.QUADRADO -> tamanho to tamanho
            Formato.RETRATO -> r64(b * 2f / 3f) to tamanho
            Formato.PAISAGEM -> tamanho to r64(b * 2f / 3f)
        }
    }

    private fun arquivosUsados(): List<ModeloImagem> {
        val m = modeloEscolhido ?: return emptyList()
        val lista = mutableListOf(m)
        vaeEscolhido?.let { lista += it }
        if (m.tipo == TipoArquivoImagem.DIFUSAO) lista += codificadoresEscolhidos
        arquivos.loras.filter { it.nome in lorasEscolhidas }.forEach { lista += it }
        return lista
    }

    /** Aviso se os arquivos parecem grandes demais para a memória do celular. */
    private fun verificarMemoria(): String? {
        val m = modeloEscolhido ?: return null
        if (prefs.getBoolean("memoria_ok_" + m.nome, false)) return null
        val am = getApplication<Application>().getSystemService(ActivityManager::class.java) ?: return null
        val info = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val bruto = arquivosUsados().sumOf { it.tamanhoBytes }
        val bytes = if (comprimirPesos()) bruto * 55 / 100 else bruto
        val fatorHd = if (altaDefinicao) escalaHd * escalaHd else 1f
        val pixels = (largura.toLong() * altura * lote * fatorHd).toLong()
        val precisa = (bytes * 1.15).toLong() + 400L * 1024 * 1024 + pixels * 1500L
        val limite = (info.totalMem * 0.70).toLong()
        if (precisa <= limite) return null
        return "Esse modelo e esses ajustes podem precisar de uns ${gb(precisa)} de memória, " +
            "e o celular tem ${gb(info.totalMem)} no total. O motor pode fechar no meio. " +
            "Dá para tentar um tamanho menor, uma imagem por vez ou um modelo mais leve (Q4)."
    }

    fun confirmarMemoria() {
        modeloEscolhido?.let { prefs.edit().putBoolean("memoria_ok_" + it.nome, true).apply() }
        avisoMemoria = null
        gerar(ignorarMemoria = true)
    }

    fun cancelarAvisoMemoria() {
        avisoMemoria = null
    }

    /** Comprime os pesos para 8 bits ao carregar (modelos que não são GGUF já comprimido). */
    private fun comprimirPesos(): Boolean {
        val m = modeloEscolhido ?: return false
        return economizarMemoria && !m.nome.lowercase().endsWith(".gguf")
    }

    private fun backend(): String = if (usarGpu && gpuDisponivel) "vulkan0" else "cpu"

    fun gerar(ignorarMemoria: Boolean = false) {
        val m = modeloEscolhido ?: run { erro = "Escolha um modelo de imagem primeiro."; return }
        if (prompt.isBlank()) { erro = "Escreva o que você quer na imagem."; return }
        if (ocupado) return
        ModelosImagem.explicacaoPedaco(m.nome)?.let { if (m.tipo != TipoArquivoImagem.DIFUSAO || codificadoresEscolhidos.isEmpty()) { erro = it; return } }
        if (m.tipo == TipoArquivoImagem.DIFUSAO && codificadoresEscolhidos.isEmpty()) {
            erro = "Esse arquivo tem só a parte de difusão. Coloque na pasta também o codificador de texto " +
                "(ex.: clip_l e t5xxl para Flux) e o VAE, e escolha em \"Partes do modelo\"."
            return
        }
        val usarFotoMaker = referenciasAtivas && m.maxReferencias == 0 && m.tipo == TipoArquivoImagem.COMPLETO
        if (referenciasAtivas) {
            if (usarFotoMaker && arquivos.fotomakers.isEmpty()) {
                erro = "Para manter o rosto das fotos com o modelo \"${m.nome}\", falta o PhotoMaker " +
                    "(${FotoMaker.TAMANHO_TEXTO}, uma vez só). Toque em \"Baixar o PhotoMaker\" na parte " +
                    "\"Pessoa de referência\", ou, se já baixou pelo navegador, use \"Escolher arquivo\" " +
                    "e escolha photomaker-v1.safetensors. Ou desligue \"Usar as fotos\"."
                return
            }
            if (m.maxReferencias == 0 && !usarFotoMaker) {
                erro = "O modelo \"${m.nome}\" não consegue manter a mesma pessoa: ele só redesenha e muda o rosto. " +
                    "Para usar as fotos de referência, escolha um modelo de edição: FLUX.2 Klein, Qwen Image Edit " +
                    "ou FLUX.1 Kontext (veja \"Modelos que mantêm a pessoa\"). Ou desligue \"Usar as fotos\"."
                return
            }
            if (!autorizacaoReferencias) {
                erro = "Confirme que as fotos são suas ou que a pessoa autorizou, na parte \"Pessoa de referência\"."
                return
            }
        }
        if (!ignorarMemoria) {
            verificarMemoria()?.let { avisoMemoria = it; return }
        }
        erro = null
        salvarPreferencias()

        if (usarFotoMaker) {
            gerarComFotoMaker(m)
            return
        }

        val (w, h) = dimensoes()
        val ctxChaves = arrayListOf<String>()
        val ctxValores = arrayListOf<String>()
        fun ctx(k: String, v: String) { ctxChaves += k; ctxValores += v }
        if (m.tipo == TipoArquivoImagem.DIFUSAO) {
            ctx("diffusion_model_path", m.uri.toString())
            codificadoresEscolhidos.distinctBy { it.chaveCodificador }.forEach { ctx(it.chaveCodificador, it.uri.toString()) }
        } else {
            ctx("model_path", m.uri.toString())
        }
        vaeEscolhido?.let { ctx("vae_path", it.uri.toString()) }
        ctx("n_threads", threads.toString())
        ctx("enable_mmap", "true")
        ctx("backend", backend())
        if (comprimirPesos()) ctx("wtype", "q8_0")

        val genChaves = arrayListOf<String>()
        val genValores = arrayListOf<String>()
        fun gen(k: String, v: String) { genChaves += k; genValores += v }
        val refsUsadas = if (referenciasAtivas) {
            PosicaoReferencia.entries.mapNotNull { referencias[it]?.takeIf { f -> f.exists() } }.take(m.maxReferencias)
        } else {
            emptyList()
        }
        if (refsUsadas.isNotEmpty()) {
            // Mantém rosto, sobrancelhas, cabelo, sorriso, peso e musculatura, e não inventa joias,
            // a não ser que o próprio pedido fale disso.
            gen("prompt", IdentidadeImagem.pedidoComIdentidade(estilo.aplicarPedido(prompt), refsUsadas.size))
            gen("negative_prompt", IdentidadeImagem.negativoComIdentidade(estilo.aplicarNegativo(negativo), prompt))
        } else {
            gen("prompt", estilo.aplicarPedido(prompt))
            gen("negative_prompt", estilo.aplicarNegativo(negativo))
        }
        val nomeModelo = m.nome.lowercase()
        if ("qwen" in nomeModelo && "edit" in nomeModelo) gen("sample.flow_shift", "3")
        if ("kontext" in nomeModelo) gen("sample.guidance.distilled_guidance", "2.5")
        gen("width", w.toString())
        gen("height", h.toString())
        val sementeUsada = if (semente >= 0) semente else (System.nanoTime() and 0x7fffffffL)
        gen("seed", sementeUsada.toString())
        gen("sample.steps", passos.toString())
        gen("sample.guidance.txt_cfg", String.format(Locale.US, "%.2f", cfg))
        gen("sample.method", metodo)
        if (agenda.isNotBlank()) gen("sample.scheduler", agenda)
        if (lote > 1) gen("batch_count", lote.toString())
        val maiorFinal = maxOf(w, h) * (if (altaDefinicao) escalaHd else 1f)
        if (maiorFinal > 640f) gen("vae_tiling.enabled", "true")
        if (altaDefinicao) {
            gen("hires.enabled", "true")
            gen("hires.scale", String.format(Locale.US, "%.2f", escalaHd))
            gen("hires.denoising_strength", String.format(Locale.US, "%.2f", forcaHd))
            gen("hires.steps", (passos / 2).coerceAtLeast(if (passos <= 8) passos else 8).toString())
            val amp = ampliadorEscolhido
            if (amp != null) {
                // Amplia com o modelo ESRGAN antes de refinar: mais nítido que esticar.
                gen("hires.upscaler", "model")
                gen("hires.model_path", amp.uri.toString())
            } else {
                gen("hires.upscaler", "latent")
            }
        }
        val foto = fotoPartida?.takeIf { it.exists() }
        if (foto != null) gen("strength", String.format(Locale.US, "%.2f", forca))

        val lorasUsadas = arquivos.loras.filter { it.nome in lorasEscolhidas }
        val meta = MetaImagem(
            prompt = prompt.trim(), negativo = negativo.trim(), largura = w, altura = h,
            passos = passos, cfg = cfg, semente = sementeUsada, metodo = metodo, modelo = m.nome,
            forca = if (foto != null) forca else null, loras = lorasUsadas.map { it.nome },
            estilo = estilo.name, agenda = agenda, altaDefinicao = altaDefinicao,
        )

        val pedido = Bundle().apply {
            putStringArrayList(ImagemService.K_CTX_CHAVES, ctxChaves)
            putStringArrayList(ImagemService.K_CTX_VALORES, ctxValores)
            putStringArrayList(ImagemService.K_GEN_CHAVES, genChaves)
            putStringArrayList(ImagemService.K_GEN_VALORES, genValores)
            putStringArrayList(ImagemService.K_LORAS, ArrayList(lorasUsadas.map { it.uri.toString() }))
            putFloatArray(ImagemService.K_PESOS_LORA, lorasUsadas.map { lorasEscolhidas[it.nome] ?: 0.8f }.toFloatArray())
            foto?.let { putString(ImagemService.K_FOTO, it.absolutePath) }
            if (refsUsadas.isNotEmpty()) putStringArrayList(ImagemService.K_REFS, ArrayList(refsUsadas.map { it.absolutePath }))
            putInt(ImagemService.K_LARGURA, w)
            putInt(ImagemService.K_ALTURA, h)
            putString(ImagemService.K_META, meta.paraJson())
        }

        previa = null
        viewModelScope.launch {
            liberarConversa()
            estado = EstadoGeracao.CarregandoModelo
            mandar(ImagemService.MSG_GERAR, pedido)
        }
    }

    /**
     * Mesmo modelo (ex.: o do livro), com o rosto das fotos de referência pelo
     * PhotoMaker. O modelo continua desenhando tudo do jeito do pedido.
     */
    private fun gerarComFotoMaker(m: ModeloImagem) {
        val pm = arquivos.fotomakers.first()
        val (w, h) = dimensoes()
        val refsUsadas = PosicaoReferencia.entries.mapNotNull { referencias[it]?.takeIf { f -> f.exists() } }
        val sementeUsada = if (semente >= 0) semente else (System.nanoTime() and 0x7fffffffL)
        val ignorados = buildList {
            if (fotoPartida != null) add("a foto de partida")
            if (lote > 1) add("mais de uma imagem por vez")
            if (altaDefinicao) add("a alta definição")
            if (lorasEscolhidas.isNotEmpty()) add("as LoRAs")
        }
        if (ignorados.isNotEmpty()) {
            aviso = "Com o PhotoMaker ficam de fora por enquanto: ${ignorados.joinToString()}."
        }
        val pedidoFinal = FotoMaker.pedidoComGatilho(estilo.aplicarPedido(prompt))
        val negativoFinal = IdentidadeImagem.negativoComIdentidade(estilo.aplicarNegativo(negativo), prompt)
        val roteiro = FotoMaker.roteiro(
            largura = w, altura = h, passos = passos, cfg = cfg, semente = sementeUsada,
            metodo = metodo, agenda = agenda, comprimir = comprimirPesos(), backend = backend(),
        )
        val meta = MetaImagem(
            prompt = prompt.trim(), negativo = negativo.trim(), largura = w, altura = h,
            passos = passos, cfg = cfg, semente = sementeUsada, metodo = metodo, modelo = m.nome + " + PhotoMaker",
            forca = null, loras = emptyList(), estilo = estilo.name, agenda = agenda, altaDefinicao = false,
        )
        val pedido = Bundle().apply {
            putString(ImagemService.K_DGL, roteiro)
            putStringArrayList(ImagemService.K_DGL_NOMES, ArrayList(FotoMaker.ENTRADAS))
            putStringArrayList(ImagemService.K_DGL_VALORES, ArrayList(listOf(pedidoFinal, negativoFinal)))
            putString(ImagemService.K_DGL_MODELO, m.uri.toString())
            putString(ImagemService.K_DGL_FOTOMAKER, pm.uri.toString())
            putStringArrayList(ImagemService.K_REFS, ArrayList(refsUsadas.map { it.absolutePath }))
            putInt(ImagemService.K_NUCLEOS, threads)
            putInt(ImagemService.K_LARGURA, w)
            putInt(ImagemService.K_ALTURA, h)
            putString(ImagemService.K_META, meta.paraJson())
        }
        previa = null
        viewModelScope.launch {
            liberarConversa()
            estado = EstadoGeracao.CarregandoModelo
            mandar(ImagemService.MSG_GERAR, pedido)
        }
    }

    /** Baixa o PhotoMaker para a pasta de modelos. */
    fun baixarFotoMaker() {
        // Vai para a pasta interna do Hórus, como o modelo do livro (esse caminho
        // já funciona no celular; a pasta escolhida pelo seletor travava em 0 MB).
        val ctx = getApplication<Application>()
        val pasta = ModelosImagem.pastaInterna(ctx)
        val livre = android.os.StatFs(pasta.absolutePath).availableBytes
        if (livre < 1_200L * 1024 * 1024) {
            erro = "Falta espaço: o PhotoMaker tem ${FotoMaker.TAMANHO_TEXTO} e há ${gb(livre)} livres."
            return
        }
        baixarPorLink(FotoMaker.URL, FotoMaker.NOME_ARQUIVO, Uri.fromFile(pasta))
    }

    private suspend fun liberarConversa() {
        if (!ImagemModo.ativo.value) {
            estado = EstadoGeracao.LiberandoConversa
            ImagemModo.ativo.value = true
            withTimeoutOrNull(10_000) { ImagemModo.conversaLiberada.first { it } }
        }
    }

    fun ampliar(f: File) {
        val amp = ampliadorEscolhido ?: run {
            erro = "Coloque na pasta de modelos um ampliador ESRGAN (ex.: RealESRGAN_x4plus_anime_6B.pth) e toque em ↻."
            return
        }
        if (ocupado) return
        erro = null
        val pedido = Bundle().apply {
            putStringArrayList(ImagemService.K_CTX_CHAVES, arrayListOf("model_path", "n_threads", "backend"))
            putStringArrayList(ImagemService.K_CTX_VALORES, arrayListOf(amp.uri.toString(), threads.toString(), backend()))
            putString(ImagemService.K_IMAGEM, f.absolutePath)
        }
        prefs.edit().putString("ampliador", amp.nome).apply()
        viewModelScope.launch {
            liberarConversa()
            estado = EstadoGeracao.Ampliando(0, 0)
            mandar(ImagemService.MSG_AMPLIAR, pedido)
        }
    }

    fun cancelar() {
        try {
            servico?.send(Message.obtain(null, ImagemService.MSG_CANCELAR))
        } catch (_: RemoteException) {}
    }

    private fun mandar(oQue: Int, pedido: Bundle) {
        if ((oQue == ImagemService.MSG_GERAR || oQue == ImagemService.MSG_AMPLIAR) &&
            backend() != "cpu" && !pedido.containsKey(DriversGpu.K_DRIVER_PASTA)
        ) {
            DriversGpu.colocarNoPedido(pedido, DriversGpu.resolver(getApplication<Application>(), driverEscolha), turboGpu)
        }
        if (servico != null) {
            enviar(oQue, pedido)
        } else {
            pendentes += oQue to pedido
            ligar()
        }
    }

    private fun enviar(oQue: Int, pedido: Bundle) {
        try {
            servico?.send(Message.obtain(null, oQue).apply {
                data = pedido
                replyTo = respostas
            })
        } catch (_: RemoteException) {
            estado = EstadoGeracao.Parado
            erro = "Não consegui falar com o motor de imagem. Tente de novo."
        }
    }

    private fun ligar() {
        if (ligado) return
        val ctx = getApplication<Application>()
        val intent = Intent(ctx, ImagemService::class.java)
        // Iniciado + ligado: pode ficar em primeiro plano durante a geração.
        try { ctx.startService(intent) } catch (_: Throwable) {}
        ligado = ctx.bindService(intent, conexao, Context.BIND_AUTO_CREATE)
        if (!ligado) {
            estado = EstadoGeracao.Parado
            erro = "Não consegui iniciar o motor de imagem."
        }
    }

    private fun desligar() {
        if (ligado) {
            try { getApplication<Application>().unbindService(conexao) } catch (_: Throwable) {}
        }
        ligado = false
        servico = null
        pendentes.clear()
    }

    // ---------- melhorar pedido ----------

    /**
     * Usa o modelo de conversa para traduzir e detalhar o pedido. Se ele foi
     * desligado para gerar uma imagem, fecha o motor de imagem e religa a
     * conversa antes (o próximo "Gerar" troca de novo).
     */
    fun melhorarPedido(depois: (() -> Unit)? = null) {
        if (ocupado) return
        if (prompt.isBlank()) { erro = "Escreva primeiro a sua ideia, em português mesmo."; return }
        val f = ImagemModo.melhorador
        if (f == null) {
            if (depois != null) depois() else erro = "Abra esta tela a partir da conversa para usar o modelo de texto."
            return
        }
        erro = null
        melhorando = true
        tarefaMelhoria = viewModelScope.launch {
            val religar = ImagemModo.ativo.value
            if (religar) {
                desligar()
                ImagemModo.ativo.value = false
            }
            var ok = false
            var cancelada = false
            try {
                val original = prompt.trim()
                var pedidoComEstilo = if (estilo == EstiloImagem.LIVRE) original
                    else "$original\nStyle: ${estilo.dicaMelhoria}"
                if (referenciasAtivas) pedidoComEstilo += "\n" + IdentidadeImagem.notaMelhoria(original)
                // Limite total de 2 minutos (antes podia passar de 4 minutos
                // com a tela travada se o modelo de conversa demorasse).
                val novo = withTimeoutOrNull(LIMITE_MELHORIA_MS) { f(pedidoComEstilo, religar) }
                if (novo == null) {
                    erro = "O modelo de conversa demorou demais para melhorar o pedido. " +
                        "Tente um modelo mais leve ou gere sem melhorar."
                } else if (pareceRecusa(novo)) {
                    // O modelo de conversa recusou: não cola a recusa no lugar do pedido.
                    prompt = original
                    aviso = "O modelo de conversa recusou melhorar este pedido. Deixei o seu texto como estava; toque em Gerar para desenhar com ele."
                } else {
                    promptAnterior = original
                    prompt = novo
                    salvarPreferencias()
                    ok = true
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                cancelada = true
                aviso = "Melhoria cancelada. O pedido ficou como estava."
            } catch (e: IllegalStateException) {
                erro = e.message
            } catch (e: Throwable) {
                erro = "Não consegui melhorar o pedido: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                melhorando = false
                tarefaMelhoria = null
            }
            if (cancelada) return@launch
            if (depois != null) {
                if (!ok) aviso = "Vou desenhar com o pedido do jeito que está."
                erro = null
                depois()
            }
        }
    }

    private fun melhorarEGerar() = melhorarPedido(depois = { gerar() })

    /** Reconhece respostas de recusa do modelo de conversa (português e inglês). */
    private fun pareceRecusa(texto: String): Boolean {
        val t = texto.lowercase()
        val sinais = listOf(
            "não posso", "nao posso", "não consigo atender", "não é possível atender",
            "diretrizes", "protocolos de segurança", "fui programado", "assistente de ia",
            "conteúdo sexualmente", "conteúdo apropriado",
            "i can't", "i cannot", "i can not", "i'm not able", "i am not able", "i won't",
            "i'm sorry", "as an ai", "guidelines", "inappropriate", "not appropriate",
            "against my", "sexually explicit", "refused"
        )
        return sinais.any { it in t }
    }

    fun desfazerMelhoria() {
        promptAnterior?.let { prompt = it }
        promptAnterior = null
    }

    // ---------- galeria ----------

    fun carregarGaleria() {
        viewModelScope.launch {
            val lista = withContext(Dispatchers.IO) {
                ImagemService.pastaImagens(getApplication()).listFiles { f -> f.name.endsWith(".png") }
                    ?.sortedByDescending { it.lastModified() } ?: emptyList()
            }
            galeria.clear()
            galeria.addAll(lista)
        }
    }

    fun mostrar(f: File) {
        resultado = f
        infoResultado = MetaImagem.daImagem(f)?.let { "${it.largura}×${it.altura} · ${it.passos} passos · semente ${it.semente}" }
    }

    fun apagar(f: File) {
        f.delete()
        File(f.parentFile, f.name.removeSuffix(".png") + ".json").delete()
        resultados.remove(f)
        if (resultado == f) {
            resultado = resultados.firstOrNull()
            infoResultado = null
        }
        carregarGaleria()
    }

    /** Coloca de volta o pedido e os ajustes usados nesta imagem. */
    fun repetirAjustes(f: File) {
        val meta = MetaImagem.daImagem(f) ?: run { aviso = "Essa imagem não tem os ajustes guardados."; return }
        prompt = meta.prompt
        negativo = meta.negativo
        passos = meta.passos
        cfg = meta.cfg
        semente = meta.semente
        metodo = meta.metodo
        val maior = maxOf(meta.largura, meta.altura)
        tamanho = listOf(256, 384, 512, 768, 1024).minByOrNull { kotlin.math.abs(it - maior) } ?: 512
        formato = when {
            meta.largura > meta.altura -> Formato.PAISAGEM
            meta.altura > meta.largura -> Formato.RETRATO
            else -> Formato.QUADRADO
        }
        arquivos.modelos.firstOrNull { it.nome == meta.modelo }?.let { modeloEscolhido = it }
        estilo = runCatching { EstiloImagem.valueOf(meta.estilo) }.getOrDefault(EstiloImagem.LIVRE)
        agenda = meta.agenda
        altaDefinicao = meta.altaDefinicao
        lorasEscolhidas.clear()
        arquivos.loras.filter { it.nome in meta.loras }.forEach { lorasEscolhidas[it.nome] = 0.8f }
        aviso = "Ajustes de volta. Mude a semente para variar ou toque em Gerar para repetir."
    }

    /** Copia para Imagens/Horus no aparelho (não precisa de permissão). */
    fun salvarNaGaleria(f: File) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    val r = getApplication<Application>().contentResolver
                    val valores = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, f.name)
                        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Horus")
                        }
                    }
                    val uri = r.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, valores) ?: return@withContext false
                    r.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } }
                    true
                } catch (_: Throwable) {
                    false
                }
            }
            aviso = if (ok) "Salva em Imagens/Horus." else "Não consegui salvar na galeria."
        }
    }

    fun carregarBitmap(f: File, maxLado: Int = 1024): Bitmap? = try {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.absolutePath, o)
        var amostra = 1
        while (o.outWidth / amostra > maxLado || o.outHeight / amostra > maxLado) amostra *= 2
        BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = amostra })
    } catch (_: Throwable) {
        null
    }

    // ---------- drivers da placa de vídeo ----------

    fun atualizarDrivers() {
        val ctx = getApplication<Application>()
        driversInstalados.clear()
        driversInstalados.addAll(DriversGpu.listar(ctx))
        testesDrivers.clear()
        testesDrivers.putAll(DriversGpu.lerTestes(ctx))
        if (driverEscolha != DriversGpu.ESCOLHA_AUTO && driverEscolha != DriversGpu.ID_SISTEMA &&
            driversInstalados.none { it.id == driverEscolha }
        ) {
            driverEscolha = DriversGpu.ESCOLHA_AUTO
        }
    }

    fun escolherDriver(id: String) {
        driverEscolha = id
        salvarPreferencias()
    }

    /** Qual driver o modo automático está usando agora (texto para a tela). */
    fun driverAutomatico(): String {
        val melhor = DriversGpu.melhorGpu(testesDrivers, driversInstalados.map { it.id }.toSet())
        return melhor?.nome ?: "Sistema (ainda sem teste)"
    }

    /** O processador ganhou da placa de vídeo no último teste? */
    fun processadorMaisRapido(): Boolean {
        val cpu = testesDrivers[DriversGpu.ID_CPU]?.takeIf { it.utilizavel } ?: return false
        val gpu = DriversGpu.melhorGpu(testesDrivers, driversInstalados.map { it.id }.toSet()) ?: return true
        return cpu.gflops >= gpu.gflops
    }

    private fun guardarTeste(r: ResultadoTeste) {
        val ctx = getApplication<Application>()
        testesDrivers[r.id] = r
        DriversGpu.salvarTestes(ctx, testesDrivers.toMap())
        if (r.gpu.isNotBlank() && r.id == DriversGpu.ID_SISTEMA) {
            nomeGpu = r.gpu
            prefs.edit().putString("gpu_nome", r.gpu).apply()
        }
    }

    private suspend fun testarAlvo(id: String): ResultadoTeste {
        val ctx = getApplication<Application>()
        val r = when (id) {
            DriversGpu.ID_CPU -> TesteGpuService.testar(ctx, id, "Processador", "", "", cpu = true, nucleos = threads)
            DriversGpu.ID_SISTEMA -> TesteGpuService.testar(ctx, id, "Sistema", "", "", cpu = false, nucleos = threads)
            else -> {
                val d = DriversGpu.porId(ctx, id)
                    ?: return ResultadoTeste(id, id, ResultadoTeste.Status.FALHOU, mensagem = "driver não encontrado")
                TesteGpuService.testar(ctx, id, d.nome, d.pasta.absolutePath, d.biblioteca, cpu = false, nucleos = threads)
            }
        }
        guardarTeste(r)
        return r
    }

    /** Testa só um (botão "Testar" de cada driver). */
    fun testarDriver(id: String) {
        if (trabalhoDrivers != null || ocupado) return
        viewModelScope.launch {
            trabalhoDrivers = "Testando ${nomeDoAlvo(id)}…"
            try { testarAlvo(id) } finally { trabalhoDrivers = null }
        }
    }

    private fun nomeDoAlvo(id: String) = when (id) {
        DriversGpu.ID_CPU -> "o processador"
        DriversGpu.ID_SISTEMA -> "o driver do sistema"
        else -> driversInstalados.firstOrNull { it.id == id }?.nome ?: id
    }

    /**
     * O botão principal: descobre a placa de vídeo, baixa do GitHub até 3
     * drivers que servem para ela, testa tudo (inclusive o processador) e
     * deixa escolhido o mais rápido que calcula certo.
     */
    fun procurarMelhorDriver(baixar: Boolean = true) {
        if (trabalhoDrivers != null || ocupado) return
        val ctx = getApplication<Application>()
        avisoDrivers = null
        viewModelScope.launch {
            try {
                trabalhoDrivers = "Testando o driver do sistema…"
                val sistema = testarAlvo(DriversGpu.ID_SISTEMA)
                trabalhoDrivers = "Testando o processador…"
                testarAlvo(DriversGpu.ID_CPU)

                val gpu = sistema.gpu.ifBlank { nomeGpu }
                var falhaDownload: String? = null
                if (baixar && DriversGpu.modeloAdreno(gpu) != null) {
                    trabalhoDrivers = "Procurando drivers para $gpu no GitHub…"
                    val lista = try {
                        withContext(Dispatchers.IO) { DriversGpu.catalogo(gpu) }
                    } catch (t: Throwable) {
                        falhaDownload = t.message
                        emptyList()
                    }
                    catalogoDrivers.clear()
                    catalogoDrivers.addAll(lista)
                    for (d in DriversGpu.recomendados(lista)) {
                        if (DriversGpu.instalado(ctx, d) != null) continue
                        try {
                            withContext(Dispatchers.IO) {
                                DriversGpu.baixar(ctx, d) { feito, total ->
                                    val pct = if (total > 0) " ${feito * 100 / total}%" else ""
                                    trabalhoDrivers = "Baixando ${d.rotulo}$pct"
                                }
                            }
                        } catch (t: Throwable) {
                            falhaDownload = "${d.rotulo}: ${t.message}"
                        }
                    }
                    atualizarDrivers()
                }
                for (d in driversInstalados.toList()) {
                    trabalhoDrivers = "Testando ${d.nome}… (pode levar 1 minuto)"
                    testarAlvo(d.id)
                }
                atualizarDrivers()
                aplicarMelhor(falhaDownload, gpu)
            } catch (t: Throwable) {
                avisoDrivers = "O teste parou: ${t.message}"
            } finally {
                trabalhoDrivers = null
            }
        }
    }

    private fun aplicarMelhor(falhaDownload: String?, gpu: String) {
        val melhor = DriversGpu.melhorGpu(testesDrivers, driversInstalados.map { it.id }.toSet())
        val cpu = testesDrivers[DriversGpu.ID_CPU]?.takeIf { it.utilizavel }
        val texto = StringBuilder()
        when {
            melhor == null && cpu != null -> {
                usarGpu = false
                texto.append("Nenhum driver de placa de vídeo funcionou direito. Deixei o processador ligado.")
            }
            melhor != null && cpu != null && cpu.gflops >= melhor.gflops -> {
                usarGpu = false
                texto.append("O processador (${cpu.resumo()}) foi mais rápido que a placa de vídeo ")
                    .append("(${melhor.nome}: ${melhor.resumo()}). Deixei o processador ligado.")
            }
            melhor != null -> {
                usarGpu = gpuDisponivel
                driverEscolha = DriversGpu.ESCOLHA_AUTO
                val vezes = cpu?.let { melhor.gflops / it.gflops.coerceAtLeast(0.01) }
                texto.append("Melhor: ${melhor.nome} (${melhor.resumo()})")
                if (vezes != null) texto.append(String.format(Locale("pt", "BR"), ", %.1fx o processador", vezes))
                texto.append(". Já deixei escolhido.")
            }
            else -> texto.append("Não consegui testar nada neste celular.")
        }
        if (gpu.isNotBlank() && DriversGpu.modeloAdreno(gpu) == null) {
            texto.append("\n\nA placa deste celular ($gpu) não é Adreno: drivers Turnip/Qualcomm não servem nela.")
        }
        if (falhaDownload != null) texto.append("\n\nAlgum download falhou: $falhaDownload")
        avisoDrivers = texto.toString()
        salvarPreferencias()
    }

    /** Lista do GitHub para escolher na mão. */
    fun carregarCatalogo() {
        if (trabalhoDrivers != null) return
        viewModelScope.launch {
            trabalhoDrivers = "Procurando drivers no GitHub…"
            try {
                val gpu = nomeGpu.ifBlank {
                    testarAlvo(DriversGpu.ID_SISTEMA).gpu
                }
                if (DriversGpu.modeloAdreno(gpu) == null) {
                    avisoDrivers = if (gpu.isBlank()) "Não consegui identificar a placa de vídeo."
                    else "A placa deste celular ($gpu) não é Adreno: os drivers do GitHub não servem nela."
                    return@launch
                }
                val lista = withContext(Dispatchers.IO) { DriversGpu.catalogo(gpu) }
                catalogoDrivers.clear()
                catalogoDrivers.addAll(lista.take(20))
                if (lista.isEmpty()) avisoDrivers = "Não achei drivers para $gpu."
            } catch (t: Throwable) {
                avisoDrivers = "Não consegui falar com o GitHub: ${t.message}"
            } finally {
                trabalhoDrivers = null
            }
        }
    }

    fun baixarDriver(d: DriverOnline) {
        if (trabalhoDrivers != null) return
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            trabalhoDrivers = "Baixando ${d.rotulo}…"
            try {
                val inst = withContext(Dispatchers.IO) {
                    DriversGpu.baixar(ctx, d) { feito, total ->
                        if (total > 0) trabalhoDrivers = "Baixando ${d.rotulo} ${feito * 100 / total}%"
                    }
                }
                atualizarDrivers()
                trabalhoDrivers = "Testando ${inst.nome}…"
                val r = testarAlvo(inst.id)
                avisoDrivers = "${inst.nome}: ${r.resumo()}"
            } catch (t: Throwable) {
                avisoDrivers = "Não consegui baixar ${d.rotulo}: ${t.message}"
            } finally {
                trabalhoDrivers = null
            }
        }
    }

    /** Driver .zip escolhido pelo usuário (Winlator/Yuzu/GameHub usam o mesmo formato). */
    fun importarDriver(uri: Uri) {
        if (trabalhoDrivers != null) return
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            trabalhoDrivers = "Instalando o driver…"
            try {
                val nome = withContext(Dispatchers.IO) {
                    var n: String? = null
                    ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) n = c.getString(0)
                    }
                    n ?: "driver.zip"
                }
                val inst = withContext(Dispatchers.IO) {
                    ctx.contentResolver.openInputStream(uri)?.use { DriversGpu.importarZip(ctx, it, nome) }
                        ?: throw IllegalStateException("não consegui abrir o arquivo")
                }
                atualizarDrivers()
                trabalhoDrivers = "Testando ${inst.nome}…"
                val r = testarAlvo(inst.id)
                avisoDrivers = "${inst.nome}: ${r.resumo()}"
            } catch (t: Throwable) {
                avisoDrivers = t.message ?: "Não consegui instalar esse driver."
            } finally {
                trabalhoDrivers = null
            }
        }
    }

    fun removerDriver(d: DriverGpu) {
        if (trabalhoDrivers != null) return
        DriversGpu.remover(getApplication<Application>(), d)
        if (driverEscolha == d.id) driverEscolha = DriversGpu.ESCOLHA_AUTO
        atualizarDrivers()
        salvarPreferencias()
    }

    fun salvarPreferencias() {
        val e = prefs.edit()
            .putString("prompt", prompt)
            .putString("negativo", negativo)
            .putInt("tamanho", tamanho)
            .putString("formato", formato.name)
            .putInt("passos", passos)
            .putFloat("cfg", cfg)
            .putLong("semente", semente)
            .putString("metodo", metodo)
            .putInt("threads", threads)
            .putInt("lote", lote)
            .putBoolean("gpu", usarGpu)
            .putString("driver_gpu", driverEscolha)
            .putBoolean("turbo_gpu", turboGpu)
            .putBoolean("economizar_memoria", economizarMemoria)
            .putFloat("forca", forca)
            .putString("estilo", estilo.name)
            .putBoolean("usar_referencias", usarReferencias)
            .putBoolean("autorizacao_referencias", autorizacaoReferencias)
            .putString("agenda", agenda)
            .putBoolean("alta_definicao", altaDefinicao)
            .putFloat("escala_hd", escalaHd)
            .putFloat("forca_hd", forcaHd)
            .putString("vae", vaeEscolhido?.nome)
            .putStringSet("codificadores", codificadoresEscolhidos.map { it.nome }.toSet())
            .putStringSet("loras", lorasEscolhidas.keys.toSet())
        lorasEscolhidas.forEach { (nome, peso) -> e.putFloat("lora_$nome", peso) }
        e.apply()
    }

    override fun onCleared() {
        salvarPreferencias()
        val trabalhando = estado != EstadoGeracao.Parado
        desligar()
        ImagemModo.telasAbertas.decrementAndGet()
        // Devolve a memória para a conversa e recarrega o modelo de texto. Se uma
        // imagem ainda está sendo feita, a conversa só volta quando ela terminar
        // (o motor avisa: ImagemService.ACAO_IMAGEM_LIVRE).
        if (!trabalhando) ImagemModo.ativo.value = false
        super.onCleared()
    }

    companion object {
        const val NEGATIVO_PADRAO = "blurry, low quality, deformed, ugly, bad anatomy, watermark, text"

        fun threadsPadrao(): Int = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)

        fun gb(bytes: Long): String = String.format(Locale("pt", "BR"), "%.1f GB", bytes / (1024.0 * 1024 * 1024))
    }
}

package com.druk.lmplayground.imagem

import android.app.Application
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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

/** Estado de uma geração em andamento. */
sealed interface EstadoGeracao {
    data object Parado : EstadoGeracao
    data object LiberandoConversa : EstadoGeracao
    data object CarregandoModelo : EstadoGeracao
    data class Gerando(val passo: Long, val total: Long) : EstadoGeracao
    data object Finalizando : EstadoGeracao
}

class ImagemViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("imagem_tela", Context.MODE_PRIVATE)

    val modelos = mutableStateListOf<ModeloImagem>()
    var procurando by mutableStateOf(false)
        private set
    var modeloEscolhido by mutableStateOf<ModeloImagem?>(null)
        private set

    var prompt by mutableStateOf(prefs.getString("prompt", "") ?: "")
    var negativo by mutableStateOf(prefs.getString("negativo", NEGATIVO_PADRAO) ?: NEGATIVO_PADRAO)
    var tamanho by mutableStateOf(prefs.getInt("tamanho", 512))
    var passos by mutableStateOf(prefs.getInt("passos", 20))
    var cfg by mutableStateOf(prefs.getFloat("cfg", 7f))
    var semente by mutableStateOf(prefs.getLong("semente", -1L))
    var metodo by mutableStateOf(prefs.getString("metodo", "euler_a") ?: "euler_a")
    var threads by mutableStateOf(prefs.getInt("threads", threadsPadrao()))

    var estado by mutableStateOf<EstadoGeracao>(EstadoGeracao.Parado)
        private set
    var erro by mutableStateOf<String?>(null)
    var aviso by mutableStateOf<String?>(null)
    var resultado by mutableStateOf<File?>(null)
        private set
    var infoResultado by mutableStateOf<String?>(null)
        private set
    val galeria = mutableStateListOf<File>()

    var melhorando by mutableStateOf(false)
        private set
    var promptAnterior by mutableStateOf<String?>(null)
        private set

    val ocupado: Boolean get() = estado != EstadoGeracao.Parado || melhorando

    private var servico: Messenger? = null
    private var ligado = false
    private var pedidoPendente: Bundle? = null

    private val respostas = Messenger(object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            val d = msg.data
            when (msg.what) {
                ImagemService.MSG_PROGRESSO -> {
                    if (estado == EstadoGeracao.Parado) return
                    estado = when (d.getInt(ImagemService.K_ETAPA)) {
                        1 -> EstadoGeracao.CarregandoModelo
                        2 -> EstadoGeracao.Gerando(d.getLong(ImagemService.K_FEITO), d.getLong(ImagemService.K_TOTAL))
                        3 -> EstadoGeracao.Finalizando
                        else -> estado
                    }
                }
                ImagemService.MSG_PRONTO -> {
                    estado = EstadoGeracao.Parado
                    val f = File(d.getString(ImagemService.K_CAMINHO) ?: return)
                    resultado = f
                    infoResultado = "Pronta em ${d.getLong(ImagemService.K_SEGUNDOS)} s · semente ${d.getLong(ImagemService.K_SEMENTE_USADA)}"
                    carregarGaleria()
                }
                ImagemService.MSG_ERRO -> {
                    estado = EstadoGeracao.Parado
                    erro = d.getString(ImagemService.K_MENSAGEM)
                }
            }
        }
    })

    private val conexao = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            servico = Messenger(binder)
            pedidoPendente?.let { enviar(it) }
            pedidoPendente = null
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            servico = null
            if (estado != EstadoGeracao.Parado) {
                estado = EstadoGeracao.Parado
                erro = "O motor de imagem fechou de repente (provavelmente faltou memória). " +
                    "Tente um tamanho menor ou um modelo mais leve."
            }
        }
    }

    init {
        procurarModelos()
        carregarGaleria()
    }

    fun procurarModelos() {
        if (procurando) return
        procurando = true
        viewModelScope.launch {
            val lista = withContext(Dispatchers.IO) {
                try { ModelosImagem.listar(getApplication()) } catch (_: Throwable) { emptyList() }
            }
            modelos.clear()
            modelos.addAll(lista)
            val ultimo = prefs.getString("modelo", null)
            modeloEscolhido = lista.firstOrNull { it.nome == ultimo } ?: modeloEscolhido?.let { m -> lista.firstOrNull { it.nome == m.nome } } ?: lista.firstOrNull()
            procurando = false
        }
    }

    fun escolherModelo(m: ModeloImagem) {
        val mudou = modeloEscolhido?.nome != m.nome
        modeloEscolhido = m
        prefs.edit().putString("modelo", m.nome).apply()
        if (mudou && m.rapido) {
            passos = 4
            cfg = 1f
            metodo = "euler_a"
            aviso = "Modelo rápido: ajustei para 4 passos e CFG 1."
        }
    }

    fun gerar() {
        val m = modeloEscolhido ?: run { erro = "Escolha um modelo de imagem primeiro."; return }
        if (prompt.isBlank()) { erro = "Escreva o que você quer na imagem."; return }
        if (ocupado) return
        erro = null
        salvarPreferencias()

        val pedido = Bundle().apply {
            putString(ImagemService.K_URI, m.uri.toString())
            putString(ImagemService.K_NOME, m.nome)
            putString(ImagemService.K_PROMPT, prompt.trim())
            putString(ImagemService.K_NEGATIVO, negativo.trim())
            putInt(ImagemService.K_LARGURA, tamanho)
            putInt(ImagemService.K_ALTURA, tamanho)
            putInt(ImagemService.K_PASSOS, passos)
            putFloat(ImagemService.K_CFG, cfg)
            putLong(ImagemService.K_SEMENTE, semente)
            putString(ImagemService.K_METODO, metodo)
            putInt(ImagemService.K_THREADS, threads)
        }

        viewModelScope.launch {
            // Primeiro tira o modelo de conversa da memória.
            if (!ImagemModo.ativo.value) {
                estado = EstadoGeracao.LiberandoConversa
                ImagemModo.ativo.value = true
                withTimeoutOrNull(10_000) { ImagemModo.conversaLiberada.first { it } }
            }
            estado = EstadoGeracao.CarregandoModelo
            val s = servico
            if (s != null) enviar(pedido) else {
                pedidoPendente = pedido
                ligar()
            }
        }
    }

    /**
     * Usa o modelo de conversa para traduzir e detalhar o pedido. Se ele foi
     * desligado para gerar uma imagem, fecha o motor de imagem e religa a
     * conversa antes (o próximo "Gerar" troca de novo).
     */
    fun melhorarPedido() {
        if (ocupado) return
        if (prompt.isBlank()) { erro = "Escreva primeiro a sua ideia, em português mesmo."; return }
        val f = ImagemModo.melhorador
            ?: run { erro = "Abra esta tela a partir da conversa para usar o modelo de texto."; return }
        erro = null
        melhorando = true
        viewModelScope.launch {
            val religar = ImagemModo.ativo.value
            if (religar) {
                desligar()
                ImagemModo.ativo.value = false
            }
            try {
                val original = prompt.trim()
                val novo = f(original, religar)
                promptAnterior = original
                prompt = novo
                salvarPreferencias()
            } catch (e: IllegalStateException) {
                erro = e.message
            } catch (e: Throwable) {
                erro = "Não consegui melhorar o pedido: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                melhorando = false
            }
        }
    }

    fun desfazerMelhoria() {
        promptAnterior?.let { prompt = it }
        promptAnterior = null
    }

    fun cancelar() {
        try {
            servico?.send(Message.obtain(null, ImagemService.MSG_CANCELAR))
        } catch (_: RemoteException) {}
    }

    private fun enviar(pedido: Bundle) {
        try {
            servico?.send(Message.obtain(null, ImagemService.MSG_GERAR).apply {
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
        ligado = ctx.bindService(Intent(ctx, ImagemService::class.java), conexao, Context.BIND_AUTO_CREATE)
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
    }

    fun carregarGaleria() {
        viewModelScope.launch {
            val arquivos = withContext(Dispatchers.IO) {
                ImagemService.pastaImagens(getApplication()).listFiles { f -> f.name.endsWith(".png") }
                    ?.sortedByDescending { it.lastModified() } ?: emptyList()
            }
            galeria.clear()
            galeria.addAll(arquivos)
        }
    }

    fun mostrar(f: File) {
        resultado = f
        infoResultado = null
    }

    fun apagar(f: File) {
        f.delete()
        if (resultado == f) { resultado = null; infoResultado = null }
        carregarGaleria()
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

    fun salvarPreferencias() {
        prefs.edit()
            .putString("prompt", prompt)
            .putString("negativo", negativo)
            .putInt("tamanho", tamanho)
            .putInt("passos", passos)
            .putFloat("cfg", cfg)
            .putLong("semente", semente)
            .putString("metodo", metodo)
            .putInt("threads", threads)
            .apply()
    }

    override fun onCleared() {
        salvarPreferencias()
        desligar()
        // Devolve a memória para a conversa e recarrega o modelo de texto.
        ImagemModo.ativo.value = false
        super.onCleared()
    }

    companion object {
        const val NEGATIVO_PADRAO = "blurry, low quality, deformed, ugly, bad anatomy, watermark, text"

        fun threadsPadrao(): Int {
            val n = Runtime.getRuntime().availableProcessors()
            return n.coerceIn(2, 4).let { if (n >= 8) 4 else it }
        }
    }
}

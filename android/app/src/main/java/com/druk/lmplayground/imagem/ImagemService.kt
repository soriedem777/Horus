package com.druk.lmplayground.imagem

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.RemoteException
import android.util.Log
import androidx.core.app.NotificationCompat
import com.druk.imagem.SdNative
import com.druk.lmplayground.MainActivity
import com.druk.lmplayground.R
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Motor de imagem num processo separado (":imagem").
 *
 * Se o stable-diffusion.cpp travar ou faltar memória, só este processo morre:
 * a tela mostra o erro e o resto do Hórus continua funcionando. Durante a
 * geração ele fica em primeiro plano (notificação), para o Android não o
 * fechar se você sair do app. Se a tela fechar no meio (você abriu outro app,
 * o Android fechou a tela para economizar), o trabalho continua até o fim:
 * a imagem é salva, a notificação avisa, e só então o processo se encerra.
 * Sem trabalho em andamento, sair da tela encerra o processo na hora.
 *
 * Opções chegam como listas de chave/valor. Valores que começam com
 * "content://" ou "file://" são arquivos: o serviço abre e troca pelo
 * caminho /proc/self/fd/N.
 */
class ImagemService : Service() {

    companion object {
        private const val TAG = "ImagemService"
        private const val CANAL = "horus_imagem"
        private const val NOTIF_TRABALHO = 7101
        private const val NOTIF_PRONTA = 7102

        const val MSG_GERAR = 1
        const val MSG_CANCELAR = 2
        const val MSG_AMPLIAR = 3
        /** A tela (de novo) aberta pede para receber o andamento do trabalho atual. */
        const val MSG_REGISTRAR = 4

        const val MSG_PROGRESSO = 10
        const val MSG_PRONTO = 11
        const val MSG_ERRO = 12
        const val MSG_PREVIA = 13
        /** Resposta ao MSG_REGISTRAR: não há trabalho em andamento. */
        const val MSG_OCIOSO = 14
        /**
         * O pedido usa outro driver de placa de vídeo do que o já carregado
         * neste processo: a tela deve religar o motor e mandar o pedido de novo
         * (vem de volta em K_PEDIDO, com o tipo em K_PEDIDO_TIPO).
         */
        const val MSG_REINICIAR = 15
        const val K_PEDIDO = "pedido"
        const val K_PEDIDO_TIPO = "pedido_tipo"

        const val K_CTX_CHAVES = "ctx_chaves"
        const val K_CTX_VALORES = "ctx_valores"
        const val K_GEN_CHAVES = "gen_chaves"
        const val K_GEN_VALORES = "gen_valores"
        const val K_LORAS = "loras"
        const val K_PESOS_LORA = "pesos_lora"
        const val K_FOTO = "foto"
        const val K_LARGURA = "largura"
        const val K_ALTURA = "altura"
        const val K_META = "meta"
        const val K_IMAGEM = "imagem"
        const val K_REFS = "referencias"
        /** PhotoMaker: roteiro DGL, nomes e valores das entradas, núcleos. */
        const val K_DGL = "dgl_roteiro"
        const val K_DGL_NOMES = "dgl_nomes"
        const val K_DGL_VALORES = "dgl_valores"
        /** PhotoMaker: modelo e arquivo do PhotoMaker (content:// ou caminho). */
        const val K_DGL_MODELO = "dgl_modelo"
        const val K_DGL_FOTOMAKER = "dgl_fotomaker"
        const val K_NUCLEOS = "nucleos"

        const val K_ETAPA = "etapa"
        const val K_FEITO = "feito"
        const val K_TOTAL = "total"
        const val K_INDICE = "indice"
        const val K_LOTE = "lote"
        const val K_CAMINHOS = "caminhos"
        const val K_SEGUNDOS = "segundos"
        const val K_MENSAGEM = "mensagem"
        const val K_ARQUIVO_PREVIA = "arquivo_previa"

        /** Aviso para a conversa: o motor de imagem terminou e liberou a memória. */
        const val ACAO_IMAGEM_LIVRE = "com.druk.lmplayground.IMAGEM_LIVRE"

        /** Arquivo "batimento": existe e é recente enquanto há trabalho em andamento. */
        fun arquivoTrabalhando(ctx: Context): File = File(ctx.filesDir, "imagem_trabalhando")

        /** Há uma imagem sendo feita agora (mesmo com a tela fechada)? */
        fun trabalhando(ctx: Context): Boolean {
            val f = arquivoTrabalhando(ctx)
            return f.exists() && System.currentTimeMillis() - f.lastModified() < 30_000
        }

        /** Imagens que ficaram prontas com a tela fechada (a tela mostra ao abrir). */
        fun arquivoProntoFora(ctx: Context): File = File(ctx.filesDir, "imagem_pronta_fora.txt")

        fun pastaImagens(ctx: Context): File =
            File(ctx.filesDir, "imagens").apply { mkdirs() }

        /** Cópias internas dos modelos que o motor não consegue abrir direto. */
        fun pastaCopias(ctx: Context): File =
            File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "modelos_imagem").apply { mkdirs() }
    }

    private lateinit var trabalho: HandlerThread
    private lateinit var trabalhoHandler: Handler
    private val principal = Handler(Looper.getMainLooper())

    @Volatile private var handle: Long = 0
    private var assinaturaCarregada: String? = null
    private val abertos = mutableListOf<ParcelFileDescriptor>()
    @Volatile private var ocupado = false
    @Volatile private var clientes = 0
    /** A tela fechou no meio do trabalho: encerrar o processo quando terminar. */
    @Volatile private var fecharAoTerminar = false
    @Volatile private var ultimaFalha: String? = null
    private var travaCpu: android.os.PowerManager.WakeLock? = null

    private val recebedor = Messenger(object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            val resposta = msg.replyTo
            when (msg.what) {
                MSG_GERAR, MSG_AMPLIAR -> {
                    val dados = Bundle(msg.data)
                    if (ocupado) {
                        responder(resposta, MSG_ERRO, Bundle().apply {
                            putString(K_MENSAGEM, "Já estou trabalhando numa imagem. Espere terminar.")
                        })
                        return
                    }
                    // Driver da placa de vídeo: só pode ser escolhido antes do
                    // primeiro uso; se mudou, este processo precisa recomeçar.
                    when (val r = prepararDriver(dados)) {
                        null -> {}
                        "reiniciar" -> {
                            responder(resposta, MSG_REINICIAR, Bundle().apply {
                                putBundle(K_PEDIDO, dados)
                                putInt(K_PEDIDO_TIPO, msg.what)
                            })
                            clientes = 0
                            principal.postDelayed({
                                stopSelf()
                                Process.killProcess(Process.myPid())
                            }, 150)
                            return
                        }
                        else -> {
                            responder(resposta, MSG_ERRO, Bundle().apply {
                                putString(K_MENSAGEM, "O driver da placa de vídeo não abriu: $r\n\n" +
                                    "Escolha outro driver (ou \"Sistema\") em \"Placa de vídeo e drivers\".")
                            })
                            return
                        }
                    }
                    ocupado = true
                    val oQue = msg.what
                    trabalhoHandler.post {
                        if (oQue == MSG_GERAR) gerar(dados, resposta) else ampliar(dados, resposta)
                    }
                }
                MSG_CANCELAR -> {
                    val h = handle
                    if (h != 0L && SdNative.disponivel) SdNative.nativeCancel(h)
                    if (SdNative.disponivel) try { SdNative.nativeCancelDgl() } catch (_: Throwable) {}
                }
                MSG_REGISTRAR -> {
                    if (ocupado) {
                        respostaAtual = resposta
                        val p = try { SdNative.nativeProgress() } catch (_: Throwable) { null }
                        responder(resposta, MSG_PROGRESSO, Bundle().apply {
                            putInt(K_ETAPA, (p?.get(0)?.toInt() ?: 1).coerceAtLeast(1))
                            putLong(K_FEITO, p?.get(1) ?: 0)
                            putLong(K_TOTAL, p?.get(2) ?: 0)
                            putInt(K_INDICE, (p?.get(3)?.toInt() ?: 1).coerceAtLeast(1))
                            putInt(K_LOTE, (p?.get(4)?.toInt() ?: 1).coerceAtLeast(1))
                        })
                    } else {
                        responder(resposta, MSG_OCIOSO, Bundle())
                    }
                }
            }
        }
    })

    override fun onCreate() {
        super.onCreate()
        trabalho = HandlerThread("horus-imagem", Process.THREAD_PRIORITY_BACKGROUND).apply { start() }
        trabalhoHandler = Handler(trabalho.looper)
        criarCanal()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    override fun onBind(intent: Intent?): IBinder {
        clientes++
        fecharAoTerminar = false
        return recebedor.binder
    }

    override fun onRebind(intent: Intent?) {
        clientes++
        fecharAoTerminar = false
    }

    override fun onUnbind(intent: Intent?): Boolean {
        clientes = 0
        respostaAtual = null
        if (ocupado) {
            // A tela fechou no meio: termina a imagem, avisa e só então encerra.
            fecharAoTerminar = true
            return true
        }
        // Ninguém mais usando a tela e nada em andamento: libera tudo e encerra o processo.
        encerrarProcesso()
        return true
    }

    private fun encerrarProcesso() {
        trabalhoHandler.post {
            liberarModelo()
            principal.post {
                if (clientes > 0) return@post
                stopSelf()
                Process.killProcess(Process.myPid())
            }
        }
    }

    @Volatile private var turboLigado = false

    /**
     * Escolhe o driver da placa de vídeo pedido (só em pedidos com a placa).
     * null = pronto; "reiniciar" = este processo já usa outro driver; senão, o erro.
     */
    private fun prepararDriver(dados: Bundle): String? {
        if (!dados.containsKey(DriversGpu.K_DRIVER_PASTA) || !SdNative.disponivel) return null
        val pasta = dados.getString(DriversGpu.K_DRIVER_PASTA).orEmpty()
        val nome = dados.getString(DriversGpu.K_DRIVER_NOME).orEmpty()
        if (pasta.isNotEmpty() && !java.io.File(pasta, nome).exists()) {
            return "o arquivo do driver sumiu ($nome). Baixe de novo ou escolha outro."
        }
        val r = try {
            TesteGpuService.definirDriver(this, pasta, nome)
        } catch (t: Throwable) {
            t.message ?: "erro desconhecido"
        }
        if (r == null && dados.getBoolean(DriversGpu.K_TURBO, false)) {
            try { SdNative.nativeTurboGpu(true); turboLigado = true } catch (_: Throwable) {}
        }
        return r
    }

    /** Começo de um trabalho: batimento, CPU acordada mesmo com a tela apagada. */
    private fun comecarTrabalho() {
        ultimaFalha = null
        try { arquivoTrabalhando(this).writeText(System.currentTimeMillis().toString()) } catch (_: Throwable) {}
        try {
            val pm = getSystemService(android.os.PowerManager::class.java)
            travaCpu = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "horus:imagem").apply {
                setReferenceCounted(false)
                acquire(3 * 60 * 60 * 1000L)
            }
        } catch (_: Throwable) {}
    }

    /** Fim de um trabalho (deu certo ou não). */
    private fun terminarTrabalho() {
        try { travaCpu?.let { if (it.isHeld) it.release() } } catch (_: Throwable) {}
        travaCpu = null
        try { arquivoTrabalhando(this).delete() } catch (_: Throwable) {}
        if (turboLigado) {
            try { SdNative.nativeTurboGpu(false) } catch (_: Throwable) {}
            turboLigado = false
        }
        ocupado = false
        // Avisa a conversa (outro processo) que pode recarregar o modelo de texto.
        try { sendBroadcast(Intent(ACAO_IMAGEM_LIVRE).setPackage(packageName)) } catch (_: Throwable) {}
        if (fecharAoTerminar && clientes == 0) encerrarProcesso()
    }

    private fun batimento() {
        try { arquivoTrabalhando(this).setLastModified(System.currentTimeMillis()) } catch (_: Throwable) {}
    }

    override fun onDestroy() {
        trabalho.quitSafely()
        super.onDestroy()
    }

    // ---------- notificações ----------

    private fun criarCanal() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CANAL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CANAL, "Criar imagem", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Andamento das imagens criadas no celular"
                    setShowBadge(false)
                }
            )
        }
    }

    private fun abrirApp(): PendingIntent = PendingIntent.getActivity(
        this, 0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun notificacao(texto: String, feito: Int = 0, total: Int = 0): Notification =
        NotificationCompat.Builder(this, CANAL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Hórus criando imagem")
            .setContentText(texto)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(abrirApp())
            .apply { if (total > 0) setProgress(total, feito, false) else setProgress(0, 0, true) }
            .build()

    private fun entrarPrimeiroPlano(texto: String) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_TRABALHO, notificacao(texto), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIF_TRABALHO, notificacao(texto))
            }
        } catch (t: Throwable) {
            // Sem primeiro plano ainda funciona; só pode ser fechado se sair do app.
            Log.w(TAG, "startForeground falhou: ${t.message}")
        }
    }

    private fun atualizarNotificacao(texto: String, feito: Int, total: Int) {
        try {
            getSystemService(NotificationManager::class.java).notify(NOTIF_TRABALHO, notificacao(texto, feito, total))
        } catch (_: Throwable) {}
    }

    private fun sairPrimeiroPlano(aviso: String?) {
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Throwable) {}
        if (aviso != null) {
            try {
                getSystemService(NotificationManager::class.java).notify(
                    NOTIF_PRONTA,
                    NotificationCompat.Builder(this, CANAL)
                        .setSmallIcon(R.drawable.ic_launcher_foreground)
                        .setContentTitle("Hórus")
                        .setContentText(aviso)
                        .setAutoCancel(true)
                        .setContentIntent(abrirApp())
                        .build()
                )
            } catch (_: Throwable) {}
        }
    }

    // ---------- utilidades ----------

    private fun responder(para: Messenger?, oQue: Int, dados: Bundle) {
        if (para == null) return
        try {
            para.send(Message.obtain(null, oQue).apply { data = dados })
        } catch (_: RemoteException) {
            // A tela já fechou.
        }
    }

    private fun fecharArquivos() {
        abertos.forEach { try { it.close() } catch (_: Throwable) {} }
        abertos.clear()
    }

    private fun liberarModelo() {
        val h = handle
        handle = 0
        if (h != 0L) {
            try { SdNative.nativeFree(h) } catch (_: Throwable) {}
        }
        fecharArquivos()
        assinaturaCarregada = null
    }

    /** content:// e file:// viram /proc/self/fd/N (o arquivo fica aberto). */
    /** Para onde vai o andamento da cópia (a tela que pediu o trabalho atual). */
    @Volatile private var respostaAtual: Messenger? = null

    /**
     * Arquivos (content:// ou file://) viram um caminho que o motor consegue
     * abrir sozinho. O motor reabre o arquivo pelo caminho, e o Android não
     * deixa reabrir por /proc/self/fd/N um arquivo das pastas públicas
     * (Download, cartão...). Então: se reabrir funcionar, usa direto; se não,
     * faz uma cópia na área do app (só na primeira vez) e usa a cópia.
     */
    private fun resolver(valor: String, guardar: MutableList<ParcelFileDescriptor>): String {
        if (!valor.startsWith("content://") && !valor.startsWith("file://")) return valor
        val uri = Uri.parse(valor)
        if (uri.scheme == "file") {
            val f = File(uri.path ?: "")
            if (f.canRead()) return f.absolutePath
        }
        val pfd = contentResolver.openFileDescriptor(uri, "r")
            ?: throw IllegalStateException("Não consegui abrir um dos arquivos escolhidos.")
        val atalho = "/proc/self/fd/${pfd.fd}"
        val reabre = try {
            java.io.FileInputStream(atalho).use { it.read() }
            true
        } catch (_: Throwable) {
            false
        }
        if (reabre) {
            guardar += pfd
            return atalho
        }
        try {
            return copiaInterna(uri, pfd)
        } finally {
            try { pfd.close() } catch (_: Throwable) {}
        }
    }

    private fun nomeDoArquivo(uri: Uri): String {
        var nome: String? = null
        try {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) nome = c.getString(0)
            }
        } catch (_: Throwable) {}
        return (nome ?: uri.lastPathSegment ?: "modelo").substringAfterLast('/')
    }

    private fun copiaInterna(uri: Uri, pfd: ParcelFileDescriptor): String {
        val pasta = pastaCopias(this)
        val tamanho = pfd.statSize
        val nome = nomeDoArquivo(uri).replace(Regex("[^A-Za-z0-9._-]"), "_")
        val destino = File(pasta, "${tamanho}_$nome")
        if (destino.exists() && destino.length() == tamanho) return destino.absolutePath

        val livre = android.os.StatFs(pasta.absolutePath).availableBytes
        if (tamanho > 0 && livre < tamanho + 200L * 1024 * 1024) {
            throw IllegalStateException(
                "Falta espaço para preparar o modelo: precisa de ${ImagemViewModel.gb(tamanho)} livres " +
                    "e há ${ImagemViewModel.gb(livre)}."
            )
        }
        val parcial = File(pasta, destino.name + ".parcial")
        parcial.delete()
        java.io.FileInputStream(pfd.fileDescriptor).use { entrada ->
            entrada.channel.position(0)
            parcial.outputStream().use { saida ->
                val buf = ByteArray(4 * 1024 * 1024)
                var copiado = 0L
                var ultimoAviso = 0L
                while (true) {
                    val n = entrada.read(buf)
                    if (n < 0) break
                    saida.write(buf, 0, n)
                    copiado += n
                    val agora = System.currentTimeMillis()
                    if (agora - ultimoAviso > 400) {
                        ultimoAviso = agora
                        batimento()
                        responder(respostaAtual, MSG_PROGRESSO, Bundle().apply {
                            putInt(K_ETAPA, 5)
                            putLong(K_FEITO, copiado)
                            putLong(K_TOTAL, tamanho)
                        })
                        atualizarNotificacao("Preparando o modelo (só na primeira vez)…",
                            (copiado / (1024 * 1024)).toInt(), (tamanho / (1024 * 1024)).toInt())
                    }
                }
            }
        }
        if (tamanho > 0 && parcial.length() != tamanho) {
            parcial.delete()
            throw IllegalStateException("A cópia do modelo ficou incompleta. Tente de novo.")
        }
        destino.delete()
        if (!parcial.renameTo(destino)) {
            parcial.delete()
            throw IllegalStateException("Não consegui preparar o modelo.")
        }
        return destino.absolutePath
    }

    private fun relogio(@Suppress("UNUSED_PARAMETER") inicial: Messenger?, rotulo: () -> String): Runnable = object : Runnable {
        var versaoPrevia = -1L
        var contador = 0
        override fun run() {
            if (++contador % 10 == 0) batimento()
            // A tela pode ter fechado ou aberto de novo: manda para quem estiver ligado agora.
            val resposta = respostaAtual
            val p = try { SdNative.nativeProgress() } catch (_: Throwable) { null }
            if (p != null) {
                responder(resposta, MSG_PROGRESSO, Bundle().apply {
                    putInt(K_ETAPA, p[0].toInt())
                    putLong(K_FEITO, p[1])
                    putLong(K_TOTAL, p[2])
                    putInt(K_INDICE, p[3].toInt())
                    putInt(K_LOTE, p[4].toInt())
                })
                atualizarNotificacao(rotulo(), p[1].toInt(), p[2].toInt())
                if (p[5] != versaoPrevia) {
                    versaoPrevia = p[5]
                    enviarPrevia(resposta)
                }
            }
            principal.postDelayed(this, 500)
        }
    }

    private fun enviarPrevia(resposta: Messenger?) {
        val px = try { SdNative.nativePreview() } catch (_: Throwable) { null } ?: return
        if (px.size < 3) return
        try {
            val w = px[0]
            val h = px[1]
            val bmp = Bitmap.createBitmap(px, 2, w, w, h, Bitmap.Config.ARGB_8888)
            val f = File(cacheDir, "previa_imagem.jpg")
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            bmp.recycle()
            responder(resposta, MSG_PREVIA, Bundle().apply { putString(K_ARQUIVO_PREVIA, f.absolutePath) })
        } catch (_: Throwable) {}
    }

    private fun lerFoto(caminho: String, largura: Int, altura: Int): IntArray? {
        val original = BitmapFactory.decodeFile(caminho) ?: return null
        val escalada = Bitmap.createScaledBitmap(original, largura, altura, true)
        val px = IntArray(largura * altura)
        escalada.getPixels(px, 0, largura, 0, 0, largura, altura)
        if (escalada !== original) escalada.recycle()
        original.recycle()
        return px
    }

    /** Lê as fotos de referência (lado maior até 768) em [n, w, h, px..., ...]. */
    private fun lerReferencias(caminhos: List<String>): IntArray? {
        val partes = mutableListOf<IntArray>()
        for (c in caminhos) {
            val o = BitmapFactory.decodeFile(c) ?: return null
            val maior = maxOf(o.width, o.height)
            val escala = if (maior > 768) 768f / maior else 1f
            // Múltiplo de 16, como os modelos de edição preferem.
            val w = ((o.width * escala).toInt() / 16 * 16).coerceAtLeast(16)
            val h = ((o.height * escala).toInt() / 16 * 16).coerceAtLeast(16)
            val b = Bitmap.createScaledBitmap(o, w, h, true)
            val px = IntArray(2 + w * h)
            px[0] = w
            px[1] = h
            b.getPixels(px, 2, w, 0, 0, w, h)
            if (b !== o) b.recycle()
            o.recycle()
            partes += px
        }
        val saida = IntArray(1 + partes.sumOf { it.size })
        saida[0] = partes.size
        var pos = 1
        for (p in partes) {
            System.arraycopy(p, 0, saida, pos, p.size)
            pos += p.size
        }
        return saida
    }

    private fun salvarImagens(px: IntArray, meta: String?): ArrayList<String> {
        val caminhos = ArrayList<String>()
        val n = px[0]
        var pos = 1
        val base = "horus_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        for (i in 0 until n) {
            if (pos + 2 > px.size) break
            val w = px[pos]
            val h = px[pos + 1]
            if (pos + 2 + w * h > px.size) break
            val bmp = Bitmap.createBitmap(px, pos + 2, w, w, h, Bitmap.Config.ARGB_8888)
            pos += 2 + w * h
            val nome = if (n > 1) "${base}_${i + 1}" else base
            val arquivo = File(pastaImagens(this), "$nome.png")
            arquivo.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
            if (meta != null) {
                try { File(arquivo.parentFile, "$nome.json").writeText(MetaImagem.comIndice(meta, i)) } catch (_: Throwable) {}
            }
            caminhos += arquivo.absolutePath
        }
        return caminhos
    }

    // ---------- gerar ----------

    private fun gerar(dados: Bundle, resposta: Messenger?) {
        respostaAtual = resposta
        comecarTrabalho()
        val inicio = System.currentTimeMillis()
        var rotuloAtual = "Preparando…"
        val tique = relogio(resposta) { rotuloAtual }
        var sucesso = false
        val loraAbertas = mutableListOf<ParcelFileDescriptor>()
        try {
            val erroCarga = SdNative.erroDeCarga
            if (erroCarga != null) {
                falhar(respostaAtual, "O motor de imagem não está disponível neste celular ($erroCarga).")
                return
            }
            entrarPrimeiroPlano("Carregando o modelo…")
            principal.post(tique)

            val roteiro = dados.getString(K_DGL)
            if (roteiro != null) {
                rotuloAtual = "Desenhando com o rosto das fotos…"
                val px = gerarFotoMaker(dados, roteiro, loraAbertas) ?: return
                rotuloAtual = "Salvando…"
                val caminhos = salvarImagens(px, dados.getString(K_META))
                concluir(caminhos, inicio)
                sucesso = true
                return
            }

            val ctxChaves = dados.getStringArrayList(K_CTX_CHAVES) ?: arrayListOf()
            val ctxValores = dados.getStringArrayList(K_CTX_VALORES) ?: arrayListOf()
            val assinatura = ctxChaves.zip(ctxValores).joinToString("|") { "${it.first}=${it.second}" }

            if (handle == 0L || assinaturaCarregada != assinatura) {
                liberarModelo()
                rotuloAtual = "Carregando o modelo…"
                responder(respostaAtual, MSG_PROGRESSO, Bundle().apply { putInt(K_ETAPA, 1) })
                val valores = ctxValores.map { resolver(it, abertos) }
                val h = SdNative.nativeCreate(ctxChaves.toTypedArray(), valores.toTypedArray())
                if (h == 0L) {
                    val erro = SdNative.nativeLastError()
                    liberarModelo()
                    falhar(respostaAtual, "Não consegui carregar o modelo. $erro".trim())
                    return
                }
                handle = h
                assinaturaCarregada = assinatura
            }

            val genChaves = dados.getStringArrayList(K_GEN_CHAVES) ?: arrayListOf()
            // Valores de arquivo na geração (ex.: ampliador da alta definição) também viram /proc/self/fd/N.
            val genValores = (dados.getStringArrayList(K_GEN_VALORES) ?: arrayListOf()).map { resolver(it, loraAbertas) }
            val loras = (dados.getStringArrayList(K_LORAS) ?: arrayListOf()).map { resolver(it, loraAbertas) }
            val pesos = dados.getFloatArray(K_PESOS_LORA) ?: FloatArray(loras.size) { 1f }

            val largura = dados.getInt(K_LARGURA, 512)
            val altura = dados.getInt(K_ALTURA, 512)
            val foto = dados.getString(K_FOTO)?.let { lerFoto(it, largura, altura) }
            if (dados.getString(K_FOTO) != null && foto == null) {
                falhar(respostaAtual, "Não consegui ler a foto de partida.")
                return
            }

            val refs = dados.getStringArrayList(K_REFS)?.takeIf { it.isNotEmpty() }?.let { lerReferencias(it) }
            if (dados.getStringArrayList(K_REFS)?.isNotEmpty() == true && refs == null) {
                falhar(respostaAtual, "Não consegui ler as fotos de referência.")
                return
            }

            rotuloAtual = "Desenhando…"
            val px = SdNative.nativeGenerate(
                handle,
                genChaves.toTypedArray(),
                genValores.toTypedArray(),
                loras.toTypedArray(),
                pesos,
                foto,
                if (foto != null) largura else 0,
                if (foto != null) altura else 0,
                refs,
            )
            if (px == null || px.size < 3) {
                val erro = SdNative.nativeLastError()
                falhar(respostaAtual, if (erro == "cancelado") "Cancelado." else "Não consegui gerar a imagem. $erro".trim())
                return
            }
            rotuloAtual = "Salvando…"
            val caminhos = salvarImagens(px, dados.getString(K_META))
            concluir(caminhos, inicio)
            sucesso = true
        } catch (t: Throwable) {
            Log.e(TAG, "falha na geração", t)
            falhar(respostaAtual, "Erro: ${t.message ?: t.javaClass.simpleName}")
        } finally {
            principal.removeCallbacks(tique)
            loraAbertas.forEach { try { it.close() } catch (_: Throwable) {} }
            if (!sucesso) sairPrimeiroPlano(avisoDeFalha())
            terminarTrabalho()
        }
    }

    /** Imagem pronta: entrega para a tela ou, se ela fechou, deixa guardada e avisa. */
    private fun concluir(caminhos: ArrayList<String>, inicio: Long) {
        val segundos = (System.currentTimeMillis() - inicio) / 1000
        val semTela = clientes == 0 || respostaAtual == null
        if (semTela) {
            try { arquivoProntoFora(this).writeText(caminhos.joinToString("\n") + "\n" + segundos) } catch (_: Throwable) {}
        }
        responder(respostaAtual, MSG_PRONTO, Bundle().apply {
            putStringArrayList(K_CAMINHOS, caminhos)
            putLong(K_SEGUNDOS, segundos)
        })
        sairPrimeiroPlano(if (semTela || segundos > 20) "Imagem pronta! Toque para ver." else null)
    }

    /** Com a tela fechada, a falha também vira aviso (senão ninguém fica sabendo). */
    private fun avisoDeFalha(): String? {
        val f = ultimaFalha ?: return null
        if (f == "Cancelado.") return null
        return if (clientes == 0 || respostaAtual == null) "Não consegui terminar a imagem: $f" else null
    }

    /**
     * PhotoMaker (rosto das fotos com modelo SDXL). Solta o modelo comum para
     * caber na memória, prepara as fotos (quadradas, 512) numa pasta e roda o roteiro.
     */
    private fun gerarFotoMaker(dados: Bundle, roteiro: String, abertos: MutableList<ParcelFileDescriptor>): IntArray? {
        liberarModelo()
        val nomes = ArrayList(dados.getStringArrayList(K_DGL_NOMES) ?: arrayListOf())
        val valores = ArrayList(dados.getStringArrayList(K_DGL_VALORES) ?: arrayListOf())
        val modelo = dados.getString(K_DGL_MODELO)?.let { resolver(it, abertos) }
        val fotomaker = dados.getString(K_DGL_FOTOMAKER)?.let { resolver(it, abertos) }
        if (modelo == null || fotomaker == null) {
            falhar(respostaAtual, "Faltou o modelo ou o PhotoMaker.")
            return null
        }
        val refs = dados.getStringArrayList(K_REFS) ?: arrayListOf()
        if (refs.isEmpty()) {
            falhar(respostaAtual, "Coloque pelo menos uma foto do rosto em \"Pessoa de referência\".")
            return null
        }
        val pasta = File(cacheDir, "photomaker_fotos").apply { deleteRecursively(); mkdirs() }
        refs.forEachIndexed { i, caminho ->
            val o = BitmapFactory.decodeFile(caminho) ?: return@forEachIndexed
            // Recorte quadrado do centro (o rosto costuma estar no meio), 512x512.
            val lado = minOf(o.width, o.height)
            val x = (o.width - lado) / 2
            val y = (o.height - lado) / 2
            val quadrado = Bitmap.createBitmap(o, x, y, lado, lado)
            val final = Bitmap.createScaledBitmap(quadrado, 512, 512, true)
            File(pasta, "ref_%02d.png".format(i)).outputStream().use { final.compress(Bitmap.CompressFormat.PNG, 100, it) }
            if (final !== quadrado) final.recycle()
            if (quadrado !== o) quadrado.recycle()
            o.recycle()
        }
        if (pasta.listFiles().isNullOrEmpty()) {
            falhar(respostaAtual, "Não consegui ler as fotos de referência.")
            return null
        }
        // O motor exige os caminhos escritos no próprio roteiro.
        val roteiroFinal = roteiro
            .replace(FotoMaker.MARCA_MODELO, FotoMaker.literal(modelo))
            .replace(FotoMaker.MARCA_FOTOMAKER, FotoMaker.literal(fotomaker))
            .replace(FotoMaker.MARCA_FOTOS, FotoMaker.literal(pasta.absolutePath))
        responder(respostaAtual, MSG_PROGRESSO, Bundle().apply { putInt(K_ETAPA, 1) })
        val px = SdNative.nativeDgl(roteiroFinal, nomes.toTypedArray(), valores.toTypedArray(), dados.getInt(K_NUCLEOS, 4))
        pasta.deleteRecursively()
        if (px == null || px.size < 3) {
            val erro = SdNative.nativeLastError()
            falhar(respostaAtual, if (erro == "cancelado") "Cancelado." else "Não consegui gerar com o PhotoMaker. $erro".trim())
            return null
        }
        return px
    }

    // ---------- ampliar ----------

    private fun ampliar(dados: Bundle, resposta: Messenger?) {
        respostaAtual = resposta
        comecarTrabalho()
        val inicio = System.currentTimeMillis()
        val tique = relogio(resposta) { "Ampliando…" }
        val arquivos = mutableListOf<ParcelFileDescriptor>()
        var sucesso = false
        try {
            val erroCarga = SdNative.erroDeCarga
            if (erroCarga != null) {
                falhar(respostaAtual, "O motor de imagem não está disponível neste celular ($erroCarga).")
                return
            }
            val caminho = dados.getString(K_IMAGEM) ?: return falhar(respostaAtual, "Nenhuma imagem escolhida.")
            val bmp = BitmapFactory.decodeFile(caminho) ?: return falhar(respostaAtual, "Não consegui ler a imagem.")
            val w = bmp.width
            val h = bmp.height
            val px = IntArray(w * h)
            bmp.getPixels(px, 0, w, 0, 0, w, h)
            bmp.recycle()

            // Libera o modelo de imagem para caber o ampliador.
            liberarModelo()
            entrarPrimeiroPlano("Ampliando…")
            principal.post(tique)

            val chaves = dados.getStringArrayList(K_CTX_CHAVES) ?: arrayListOf()
            val valores = (dados.getStringArrayList(K_CTX_VALORES) ?: arrayListOf()).map { resolver(it, arquivos) }
            val out = SdNative.nativeUpscale(chaves.toTypedArray(), valores.toTypedArray(), px, w, h)
            if (out == null || out.size < 3) {
                falhar(respostaAtual, "Não consegui ampliar. ${SdNative.nativeLastError()}".trim())
                return
            }
            val res = IntArray(out.size + 1)
            res[0] = 1
            System.arraycopy(out, 0, res, 1, out.size)
            val meta = File(caminho.removeSuffix(".png") + ".json").takeIf { it.exists() }?.readText()
            val caminhos = salvarImagens(res, meta?.let { MetaImagem.marcarAmpliada(it, out[0], out[1]) })
            concluir(caminhos, inicio)
            sucesso = true
        } catch (t: Throwable) {
            Log.e(TAG, "falha ao ampliar", t)
            falhar(respostaAtual, "Erro ao ampliar: ${t.message ?: t.javaClass.simpleName}")
        } finally {
            principal.removeCallbacks(tique)
            arquivos.forEach { try { it.close() } catch (_: Throwable) {} }
            if (!sucesso) sairPrimeiroPlano(avisoDeFalha())
            terminarTrabalho()
        }
    }

    private fun falhar(resposta: Messenger?, mensagem: String) {
        ultimaFalha = mensagem
        responder(resposta, MSG_ERRO, Bundle().apply { putString(K_MENSAGEM, mensagem) })
    }
}

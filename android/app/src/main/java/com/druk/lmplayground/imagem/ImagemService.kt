package com.druk.lmplayground.imagem

import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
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
import com.druk.imagem.SdNative
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Motor de imagem num processo separado (":imagem").
 *
 * Se o stable-diffusion.cpp travar ou faltar memória, só este processo morre:
 * a tela mostra o erro e o resto do Hórus continua funcionando. Ao sair da
 * tela (unbind) o processo é encerrado e a memória volta inteira.
 */
class ImagemService : Service() {

    companion object {
        private const val TAG = "ImagemService"

        const val MSG_GERAR = 1
        const val MSG_CANCELAR = 2

        const val MSG_PROGRESSO = 10
        const val MSG_PRONTO = 11
        const val MSG_ERRO = 12

        const val K_URI = "uri"
        const val K_NOME = "nome"
        const val K_PROMPT = "prompt"
        const val K_NEGATIVO = "negativo"
        const val K_LARGURA = "largura"
        const val K_ALTURA = "altura"
        const val K_PASSOS = "passos"
        const val K_CFG = "cfg"
        const val K_SEMENTE = "semente"
        const val K_METODO = "metodo"
        const val K_THREADS = "threads"

        const val K_ETAPA = "etapa"
        const val K_FEITO = "feito"
        const val K_TOTAL = "total"
        const val K_CAMINHO = "caminho"
        const val K_SEMENTE_USADA = "semente_usada"
        const val K_SEGUNDOS = "segundos"
        const val K_MENSAGEM = "mensagem"

        fun pastaImagens(ctx: android.content.Context): File =
            File(ctx.filesDir, "imagens").apply { mkdirs() }
    }

    private lateinit var trabalho: HandlerThread
    private lateinit var trabalhoHandler: Handler
    private val principal = Handler(Looper.getMainLooper())

    @Volatile private var handle: Long = 0
    private var uriCarregada: String? = null
    private var pfd: ParcelFileDescriptor? = null
    @Volatile private var gerando = false

    private val recebedor = Messenger(object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            when (msg.what) {
                MSG_GERAR -> {
                    val dados = Bundle(msg.data)
                    val resposta = msg.replyTo
                    if (gerando) {
                        responder(resposta, MSG_ERRO, Bundle().apply {
                            putString(K_MENSAGEM, "Já estou gerando uma imagem. Espere terminar.")
                        })
                        return
                    }
                    gerando = true
                    trabalhoHandler.post { gerar(dados, resposta) }
                }
                MSG_CANCELAR -> {
                    val h = handle
                    if (h != 0L && SdNative.disponivel) SdNative.nativeCancel(h)
                }
            }
        }
    })

    override fun onCreate() {
        super.onCreate()
        trabalho = HandlerThread("horus-imagem", Process.THREAD_PRIORITY_BACKGROUND).apply { start() }
        trabalhoHandler = Handler(trabalho.looper)
    }

    override fun onBind(intent: Intent?): IBinder = recebedor.binder

    override fun onUnbind(intent: Intent?): Boolean {
        // Ninguém mais usando a tela: libera tudo e encerra o processo.
        val h = handle
        if (h != 0L && gerando) SdNative.nativeCancel(h)
        trabalhoHandler.post {
            liberarModelo()
            principal.post {
                stopSelf()
                Process.killProcess(Process.myPid())
            }
        }
        return false
    }

    override fun onDestroy() {
        trabalho.quitSafely()
        super.onDestroy()
    }

    private fun responder(para: Messenger?, oQue: Int, dados: Bundle) {
        if (para == null) return
        try {
            para.send(Message.obtain(null, oQue).apply { data = dados })
        } catch (_: RemoteException) {
            // A tela já fechou.
        }
    }

    private fun liberarModelo() {
        val h = handle
        handle = 0
        if (h != 0L) {
            try { SdNative.nativeFree(h) } catch (_: Throwable) {}
        }
        try { pfd?.close() } catch (_: Throwable) {}
        pfd = null
        uriCarregada = null
    }

    private fun gerar(dados: Bundle, resposta: Messenger?) {
        val inicio = System.currentTimeMillis()
        // Envia o progresso para a tela a cada meio segundo.
        val relogio = object : Runnable {
            override fun run() {
                val p = try { SdNative.nativeProgress() } catch (_: Throwable) { null }
                if (p != null) {
                    responder(resposta, MSG_PROGRESSO, Bundle().apply {
                        putInt(K_ETAPA, p[0].toInt())
                        putLong(K_FEITO, p[1])
                        putLong(K_TOTAL, p[2])
                    })
                }
                principal.postDelayed(this, 500)
            }
        }
        try {
            val erroCarga = SdNative.erroDeCarga
            if (erroCarga != null) {
                falhar(resposta, "O motor de imagem não está disponível neste celular ($erroCarga).")
                return
            }
            val uri = dados.getString(K_URI) ?: return falhar(resposta, "Nenhum modelo escolhido.")
            principal.post(relogio)

            if (handle == 0L || uriCarregada != uri) {
                liberarModelo()
                responder(resposta, MSG_PROGRESSO, Bundle().apply { putInt(K_ETAPA, 1) })
                val novo = contentResolver.openFileDescriptor(Uri.parse(uri), "r")
                    ?: return falhar(resposta, "Não consegui abrir o arquivo do modelo.")
                pfd = novo
                // O motor abre o arquivo pelo caminho; /proc/self/fd/N aponta
                // para o arquivo que já abrimos pela pasta escolhida.
                val caminho = "/proc/self/fd/${novo.fd}"
                val threads = dados.getInt(K_THREADS, 4)
                Log.i(TAG, "carregando ${dados.getString(K_NOME)} com $threads threads")
                val h = SdNative.nativeCreate(caminho, null, threads)
                if (h == 0L) {
                    val erro = SdNative.nativeLastError()
                    liberarModelo()
                    return falhar(resposta, "Não consegui carregar o modelo. $erro".trim())
                }
                handle = h
                uriCarregada = uri
            }

            var semente = dados.getLong(K_SEMENTE, -1L)
            if (semente < 0) semente = (System.nanoTime() and 0x7fffffffL)

            val px = SdNative.nativeGenerate(
                handle,
                dados.getString(K_PROMPT, ""),
                dados.getString(K_NEGATIVO, ""),
                dados.getInt(K_LARGURA, 512),
                dados.getInt(K_ALTURA, 512),
                dados.getInt(K_PASSOS, 20),
                dados.getFloat(K_CFG, 7f),
                semente,
                dados.getString(K_METODO),
            )
            if (px == null || px.size < 3) {
                val erro = SdNative.nativeLastError()
                return falhar(resposta, if (erro == "cancelado") "Cancelado." else "Não consegui gerar a imagem. $erro".trim())
            }
            val w = px[0]
            val h = px[1]
            val bmp = Bitmap.createBitmap(px, 2, w, w, h, Bitmap.Config.ARGB_8888)
            val nomeArq = "horus_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".png"
            val arquivo = File(pastaImagens(this), nomeArq)
            arquivo.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
            responder(resposta, MSG_PRONTO, Bundle().apply {
                putString(K_CAMINHO, arquivo.absolutePath)
                putLong(K_SEMENTE_USADA, semente)
                putLong(K_SEGUNDOS, (System.currentTimeMillis() - inicio) / 1000)
            })
        } catch (t: Throwable) {
            Log.e(TAG, "falha na geração", t)
            falhar(resposta, "Erro inesperado: ${t.message ?: t.javaClass.simpleName}")
        } finally {
            principal.removeCallbacks(relogio)
            gerando = false
        }
    }

    private fun falhar(resposta: Messenger?, mensagem: String) {
        responder(resposta, MSG_ERRO, Bundle().apply { putString(K_MENSAGEM, mensagem) })
    }
}

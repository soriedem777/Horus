package com.druk.lmplayground.imagem

import android.app.ActivityManager
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.RemoteException
import com.druk.imagem.SdNative
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Testa UM driver de placa de vídeo (ou o processador) num processo só dele
 * (":gputeste"). Driver experimental pode travar ou fechar o processo: aí só
 * este processo morre, e o Hórus marca o driver como "travou".
 *
 * Cada teste usa um processo novo, porque o driver só pode ser escolhido
 * antes do primeiro uso do Vulkan. No fim, o processo se encerra sozinho.
 */
class TesteGpuService : Service() {

    companion object {
        const val MSG_TESTAR = 1
        const val MSG_RESULTADO = 2

        const val K_ID = "id"
        const val K_NOME = "nome"
        const val K_PASTA = "pasta"
        const val K_BIBLIOTECA = "biblioteca"
        const val K_NUCLEOS = "nucleos"
        const val K_INFO = "info"
        const val K_GFLOPS = "gflops"
        const val K_ERRO_REL = "erro_rel"
        const val K_FALHA = "falha"

        private const val PROCESSO = ":gputeste"

        /** Escolhe o driver no processo atual (usado aqui e no motor de imagem). */
        fun definirDriver(ctx: Context, pasta: String, biblioteca: String): String? =
            SdNative.nativeDefinirDriver(
                ctx.applicationInfo.nativeLibraryDir,
                pasta,
                biblioteca,
                if (pasta.isEmpty()) "" else DriversGpu.pastaRedirecionar(ctx).absolutePath + "/",
                ctx.cacheDir.absolutePath,
            )

        /** Linhas "chave=valor" -> mapa. */
        fun lerInfo(info: String): Map<String, String> =
            info.lines().mapNotNull { l ->
                val i = l.indexOf('=')
                if (i > 0) l.substring(0, i) to l.substring(i + 1) else null
            }.toMap()

        private fun pidDoTeste(ctx: Context): Int? {
            val am = ctx.getSystemService(ActivityManager::class.java) ?: return null
            val nome = ctx.packageName + PROCESSO
            return am.runningAppProcesses?.firstOrNull { it.processName == nome }?.pid
        }

        /** Garante que o processo de teste anterior acabou (fecha à força se precisar). */
        private suspend fun esperarFim(ctx: Context) {
            repeat(30) {
                if (pidDoTeste(ctx) == null) return
                delay(100)
            }
            pidDoTeste(ctx)?.let { Process.killProcess(it) }
            delay(300)
        }

        /**
         * Testa um alvo: [pasta] vazia + [cpu]=false = driver do sistema;
         * [cpu]=true = processador.
         */
        suspend fun testar(
            ctx: Context,
            id: String,
            nome: String,
            pasta: String,
            biblioteca: String,
            cpu: Boolean,
            nucleos: Int,
            limiteMs: Long = 180_000,
        ): ResultadoTeste = withContext(Dispatchers.Main) {
            esperarFim(ctx)
            val resposta = CompletableDeferred<Bundle?>()
            val recebedor = Messenger(Handler(Looper.getMainLooper()) { msg ->
                if (msg.what == MSG_RESULTADO) resposta.complete(Bundle(msg.data))
                true
            })
            val conexao = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                    try {
                        Messenger(binder).send(Message.obtain(null, MSG_TESTAR).apply {
                            data = Bundle().apply {
                                putString(K_ID, if (cpu) DriversGpu.ID_CPU else id)
                                putString(K_PASTA, pasta)
                                putString(K_BIBLIOTECA, biblioteca)
                                putInt(K_NUCLEOS, nucleos)
                            }
                            replyTo = recebedor
                        })
                    } catch (_: RemoteException) {
                        resposta.complete(null)
                    }
                }

                override fun onServiceDisconnected(name: ComponentName?) {
                    // Fechou antes de responder = o driver derrubou o processo.
                    resposta.complete(null)
                }

                override fun onBindingDied(name: ComponentName?) {
                    resposta.complete(null)
                }
            }
            val intent = Intent(ctx, TesteGpuService::class.java)
            val ligou = ctx.bindService(intent, conexao, Context.BIND_AUTO_CREATE)
            if (!ligou) {
                return@withContext ResultadoTeste(id, nome, ResultadoTeste.Status.FALHOU, mensagem = "não consegui iniciar o teste")
            }
            val dados = withTimeoutOrNull(limiteMs) { resposta.await() }
            val demorou = !resposta.isCompleted
            try { ctx.unbindService(conexao) } catch (_: Throwable) {}
            if (demorou) pidDoTeste(ctx)?.let { Process.killProcess(it) }
            esperarFim(ctx)

            when {
                demorou -> ResultadoTeste(id, nome, ResultadoTeste.Status.TRAVOU, mensagem = "passou de ${limiteMs / 1000} s")
                dados == null -> ResultadoTeste(id, nome, ResultadoTeste.Status.TRAVOU)
                else -> montar(id, nome, dados, customizado = pasta.isNotEmpty() && !cpu)
            }
        }

        private fun montar(id: String, nome: String, d: Bundle, customizado: Boolean): ResultadoTeste {
            val info = lerInfo(d.getString(K_INFO).orEmpty())
            val gpu = info["gpu"].orEmpty()
            val driverInfo = listOfNotNull(
                info["driver_tipo"], info["driver"]?.takeIf { it.isNotBlank() }, info["driver_info"]?.takeIf { it.isNotBlank() },
            ).distinct().joinToString(" · ")
            val falha = d.getString(K_FALHA)
            if (falha != null) {
                return ResultadoTeste(id, nome, ResultadoTeste.Status.FALHOU, gpu = gpu, driverInfo = driverInfo, mensagem = falha)
            }
            if (customizado && info["customizado"] != "1") {
                return ResultadoTeste(id, nome, ResultadoTeste.Status.NAO_CARREGOU, gpu = gpu, driverInfo = driverInfo)
            }
            val erro = d.getDouble(K_ERRO_REL, -1.0)
            val status = if (erro > 0.05) ResultadoTeste.Status.ERRADO else ResultadoTeste.Status.OK
            return ResultadoTeste(
                id, nome, status, gflops = d.getDouble(K_GFLOPS), erroRelativo = erro,
                gpu = gpu, driverInfo = driverInfo,
            )
        }
    }

    private lateinit var trabalho: HandlerThread
    private lateinit var trabalhoHandler: Handler

    private val recebedor = Messenger(object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            if (msg.what != MSG_TESTAR) return
            val dados = Bundle(msg.data)
            val resposta = msg.replyTo
            trabalhoHandler.post { executar(dados, resposta) }
        }
    })

    override fun onCreate() {
        super.onCreate()
        trabalho = HandlerThread("horus-gputeste").apply { start() }
        trabalhoHandler = Handler(trabalho.looper)
    }

    override fun onBind(intent: Intent?): IBinder = recebedor.binder

    override fun onUnbind(intent: Intent?): Boolean {
        encerrar()
        return false
    }

    private fun encerrar() {
        Handler(Looper.getMainLooper()).postDelayed({
            stopSelf()
            Process.killProcess(Process.myPid())
        }, 200)
    }

    private fun executar(d: Bundle, resposta: Messenger?) {
        val saida = Bundle()
        try {
            val erroCarga = SdNative.erroDeCarga
            if (erroCarga != null) throw IllegalStateException("motor de imagem indisponível: $erroCarga")
            val cpu = d.getString(K_ID) == DriversGpu.ID_CPU
            val nucleos = d.getInt(K_NUCLEOS, 4)
            if (!cpu) {
                val r = definirDriver(this, d.getString(K_PASTA).orEmpty(), d.getString(K_BIBLIOTECA).orEmpty())
                if (r != null) throw IllegalStateException(r)
                saida.putString(K_INFO, SdNative.nativeInfoGpu())
            }
            // Matriz 1024x1024: parecida com as contas grandes do SDXL, rápida de medir.
            val v = SdNative.nativeTestarVelocidade(if (cpu) "cpu" else "vulkan", nucleos, 1024, if (cpu) 2 else 4)
                ?: throw IllegalStateException(SdNative.nativeErroGpu().ifBlank { "o teste falhou" })
            saida.putDouble(K_GFLOPS, v[0])
            saida.putDouble(K_ERRO_REL, v[1])
        } catch (t: Throwable) {
            saida.putString(K_FALHA, t.message ?: t.javaClass.simpleName)
        }
        try {
            resposta?.send(Message.obtain(null, MSG_RESULTADO).apply { data = saida })
        } catch (_: RemoteException) {}
    }
}

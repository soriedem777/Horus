package com.druk.lmplayground.consorcio

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.content.ContextCompat
import java.util.Locale

/**
 * Voz do Horus: (1) fala as respostas; (2) "modo escuta": com o app ABERTO na tela,
 * ouve o chamado "Horus, ..." e manda o pedido. Com o app fechado ou em segundo plano o microfone fica desligado.
 */
object VozHorus {
    private const val PREFS = "horus_voz"
    private val principal = Handler(Looper.getMainLooper())

    /** Quem recebe o que você falou (o chat). Definido pelo ConversationViewModel. */
    @Volatile var destino: ((String) -> Unit)? = null

    private var tts: TextToSpeech? = null
    private var ttsPronto = false
    private var falando = false
    private var app: Application? = null

    private var escutaLigada = false
    private var reconhecedor: SpeechRecognizer? = null
    private var ouvindo = false
    private var esperandoPedido = false
    private var telasAbertas = 0
    private var callbacks: Application.ActivityLifecycleCallbacks? = null

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun vozLigada(c: Context) = prefs(c).getBoolean("falar", false)

    // ---------------- comandos ----------------
    fun tratar(c: Context, texto: String): String? {
        val acao = VozComando.interpretar(texto) ?: return null
        val ctx = c.applicationContext
        return when (acao) {
            AcaoVoz.FALAR_LIGAR -> { prefs(ctx).edit().putBoolean("falar", true).apply(); iniciarTts(ctx); "Pronto. Agora vou falar as respostas em voz alta. Para parar, diga \"desliga a voz\"." }
            AcaoVoz.FALAR_DESLIGAR -> { prefs(ctx).edit().putBoolean("falar", false).apply(); calar(); "Certo. Voltei a responder só por texto." }
            AcaoVoz.CALAR -> { calar(); "Parei de falar." }
            AcaoVoz.ESCUTA_LIGAR -> ligarEscuta(ctx)
            AcaoVoz.ESCUTA_DESLIGAR -> { desligarEscuta(); "Modo escuta desligado. O microfone está desligado." }
        }
    }

    // ---------------- falar ----------------
    private fun iniciarTts(ctx: Context) {
        if (tts != null) return
        app = ctx.applicationContext as Application
        tts = TextToSpeech(ctx.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val r = tts?.setLanguage(Locale("pt", "BR"))
                ttsPronto = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) { falando = true }
                    override fun onDone(id: String?) { falando = false; principal.post { retomarEscuta() } }
                    @Deprecated("API antiga") override fun onError(id: String?) { falando = false; principal.post { retomarEscuta() } }
                })
            }
        }
    }

    fun falar(c: Context, texto: String?) {
        if (texto.isNullOrBlank() || !vozLigada(c)) return
        val ctx = c.applicationContext
        iniciarTts(ctx)
        val limpo = VozComando.limparParaFala(texto).take(1500)
        principal.post {
            if (ttsPronto) {
                pararReconhecedor()
                tts?.speak(limpo, TextToSpeech.QUEUE_FLUSH, null, "horus")
            } else {
                // motor ainda iniciando: tenta de novo em instantes
                principal.postDelayed({ if (ttsPronto) tts?.speak(limpo, TextToSpeech.QUEUE_FLUSH, null, "horus") }, 1200)
            }
        }
    }

    fun calar() { principal.post { tts?.stop(); falando = false } }

    // ---------------- escuta (só com o app aberto) ----------------
    private fun ligarEscuta(ctx: Context): String {
        if (!SpeechRecognizer.isRecognitionAvailable(ctx))
            return "Este celular não tem reconhecimento de voz disponível."
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            return "Preciso da permissão do microfone. Toque uma vez no ícone de microfone do chat, permita, e depois repita \"modo escuta\"."
        app = ctx.applicationContext as Application
        escutaLigada = true
        iniciarTts(ctx)
        if (callbacks == null) {
            val cb = object : Application.ActivityLifecycleCallbacks {
                override fun onActivityStarted(a: Activity) { telasAbertas++; principal.post { retomarEscuta() } }
                override fun onActivityStopped(a: Activity) { telasAbertas--; if (telasAbertas <= 0) { telasAbertas = 0; principal.post { pararReconhecedor() } } }
                override fun onActivityCreated(a: Activity, s: Bundle?) {}
                override fun onActivityResumed(a: Activity) {}
                override fun onActivityPaused(a: Activity) {}
                override fun onActivitySaveInstanceState(a: Activity, o: Bundle) {}
                override fun onActivityDestroyed(a: Activity) {}
            }
            callbacks = cb
            app?.registerActivityLifecycleCallbacks(cb)
            telasAbertas = 1 // o app está aberto neste momento
        }
        principal.post { retomarEscuta() }
        return "Modo escuta ligado. Com o app aberto, diga \"Horus\" e o pedido (ex.: \"Horus, minhas tarefas\"). " +
            "O microfone só funciona com o Horus aberto na tela. Para desligar, diga \"desliga a escuta\". " +
            "(Pode haver um bip curto a cada escuta; isso é do Android.)"
    }

    private fun desligarEscuta() {
        escutaLigada = false
        principal.post { pararReconhecedor() }
    }

    private fun pararReconhecedor() {
        ouvindo = false
        try { reconhecedor?.cancel(); reconhecedor?.destroy() } catch (_: Exception) {}
        reconhecedor = null
    }

    private fun retomarEscuta() {
        val a = app ?: return
        if (!escutaLigada || telasAbertas <= 0 || falando || ouvindo) return
        if (ContextCompat.checkSelfPermission(a, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        try {
            val r = SpeechRecognizer.createSpeechRecognizer(a)
            reconhecedor = r
            r.setRecognitionListener(object : RecognitionListener {
                override fun onResults(res: Bundle?) {
                    ouvindo = false
                    val frase = res?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    tratarFrase(frase)
                    principal.postDelayed({ pararReconhecedor(); retomarEscuta() }, 700)
                }
                override fun onError(erro: Int) {
                    ouvindo = false
                    if (erro == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) { escutaLigada = false; return }
                    principal.postDelayed({ pararReconhecedor(); retomarEscuta() }, 900)
                }
                override fun onReadyForSpeech(p: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(p: Bundle?) {}
                override fun onEvent(t: Int, p: Bundle?) {}
            })
            val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            ouvindo = true
            r.startListening(i)
        } catch (e: Exception) {
            ouvindo = false
        }
    }

    private fun tratarFrase(frase: String) {
        if (frase.isBlank()) return
        val dest = destino ?: return
        if (esperandoPedido) {
            esperandoPedido = false
            val limpo = VozComando.chamado(frase) ?: frase
            if (limpo.isNotBlank()) principal.post { dest(limpo) }
            return
        }
        val resto = VozComando.chamado(frase) ?: return // sem "Horus": ignora (não vai para lugar nenhum)
        if (resto.isBlank()) {
            esperandoPedido = true
            falarAgora("Pois não?")
        } else {
            principal.post { dest(resto) }
        }
    }

    /** Fala mesmo com a voz das respostas desligada (só para o "Pois não?"). */
    private fun falarAgora(t: String) {
        val a = app ?: return
        iniciarTts(a)
        principal.postDelayed({ if (ttsPronto) tts?.speak(t, TextToSpeech.QUEUE_FLUSH, null, "horus") }, 300)
    }
}

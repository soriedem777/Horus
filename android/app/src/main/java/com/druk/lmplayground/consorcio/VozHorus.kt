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
    private var ultimoErro = "nenhum"
    private var errosReais = 0
    private var ultimaFrase = "nenhuma ainda"
    @Volatile private var jarvisAte = 0L
    private fun jarvisAtivo() = System.currentTimeMillis() < jarvisAte
    private fun renovarJarvis() { jarvisAte = System.currentTimeMillis() + 5 * 60_000L }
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
            AcaoVoz.ESCUTA_DESLIGAR -> { jarvisAte = 0L; desligarEscuta(); "Modo escuta desligado. O microfone está desligado." }
            AcaoVoz.DIAGNOSTICO -> diagnosticoVoz(ctx)
            AcaoVoz.ACORDAR -> {
                val erro = erroEscuta(ctx)
                if (erro != null) erro
                else {
                    if (!escutaLigada) ligarEscuta(ctx)
                    iniciarTts(ctx)
                    renovarJarvis()
                    "Sim, senhor! Em que posso ajudar?"
                }
            }
            AcaoVoz.DESCANSAR -> {
                jarvisAte = 0L
                val m = "Às ordens, senhor. Quando precisar, é só chamar: Horus."
                if (!vozLigada(ctx)) falarAgora(m)
                m
            }
            AcaoVoz.VOZ_GRAVE -> ajustarVoz(ctx, -0.1f, 0)
            AcaoVoz.VOZ_AGUDA -> ajustarVoz(ctx, +0.1f, 0)
            AcaoVoz.VOZ_TROCAR -> ajustarVoz(ctx, 0f, 1)
        }
    }

    private fun diagnosticoVoz(ctx: Context): String {
        val perm = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        fun sn(b: Boolean) = if (b) "sim" else "não"
        return "Diagnóstico da voz:\n" +
            "• Permissão do microfone: ${sn(perm)}\n" +
            "• Reconhecimento de voz no celular: ${sn(SpeechRecognizer.isRecognitionAvailable(ctx))}\n" +
            "• Modo escuta ligado: ${sn(escutaLigada)} (ouvindo agora: ${sn(ouvindo)})\n" +
            "• Modo Jarvis ativo: ${sn(jarvisAtivo())}\n" +
            "• Respostas faladas ligadas: ${sn(vozLigada(ctx))}\n" +
            "• Fala (TTS) pronta: ${sn(ttsPronto)}, vozes pt-BR: ${vozesPtBr().size}\n" +
            "• Última frase ouvida: $ultimaFrase\n" +
            "• Último erro do microfone: $ultimoErro (total $errosReais)"
    }

    // ---------------- voz grave (estilo Jarvis) ----------------
    private fun vozesPtBr(): List<android.speech.tts.Voice> {
        val l = try { tts?.voices?.toList() } catch (e: Exception) { null } ?: return emptyList()
        return l.filter { it.locale.language == "pt" && it.locale.country.equals("BR", true) }
            .sortedWith(compareBy<android.speech.tts.Voice>({ v -> if (v.name.contains("female", true) || v.name.contains("afs")) 1 else 0 },
                { v -> if (v.isNetworkConnectionRequired) 1 else 0 }, { v -> v.name }))
    }

    private fun aplicarVoz(ctx: Context) {
        val t = tts ?: return
        val p = prefs(ctx)
        try {
            t.setPitch(p.getFloat("tom", 0.85f))
            t.setSpeechRate(p.getFloat("ritmo", 0.95f))
            val v = vozesPtBr()
            if (v.isNotEmpty()) t.voice = v[p.getInt("voz_idx", 0).coerceIn(0, v.size - 1)]
        } catch (e: Exception) { }
    }

    private fun ajustarVoz(ctx: Context, dTom: Float, trocar: Int): String {
        iniciarTts(ctx)
        val p = prefs(ctx)
        val e = p.edit()
        val tom = (p.getFloat("tom", 0.85f) + dTom).coerceIn(0.5f, 1.5f)
        if (dTom != 0f) e.putFloat("tom", tom)
        val v = vozesPtBr()
        var idx = p.getInt("voz_idx", 0)
        if (trocar != 0 && v.isNotEmpty()) idx = (idx + 1) % v.size
        e.putInt("voz_idx", idx).apply()
        aplicarVoz(ctx)
        val exemplo = "Sim, senhor! Em que posso ajudar?"
        if (!vozLigada(ctx) && !jarvisAtivo()) principal.postDelayed({ if (ttsPronto) { aplicarVoz(ctx); tts?.speak(exemplo, TextToSpeech.QUEUE_FLUSH, null, "horus") } }, 500)
        val nome = if (v.isNotEmpty()) "voz ${idx.coerceIn(0, v.size - 1) + 1} de ${v.size}" else "voz padrão do celular"
        return "Ajustei: $nome, tom ${"%.2f".format(tom)}. Assim: $exemplo\nPara mudar: \"voz mais grave\", \"voz mais aguda\" ou \"outra voz\"."
    }

    // ---------------- falar ----------------
    private fun iniciarTts(ctx: Context) {
        if (tts != null) return
        app = ctx.applicationContext as Application
        tts = TextToSpeech(ctx.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val r = tts?.setLanguage(Locale("pt", "BR"))
                ttsPronto = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
                aplicarVoz(ctx)
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) { falando = true }
                    override fun onDone(id: String?) { falando = false; principal.post { retomarEscuta() } }
                    @Deprecated("API antiga") override fun onError(id: String?) { falando = false; principal.post { retomarEscuta() } }
                })
            }
        }
    }

    fun falar(c: Context, texto: String?) {
        if (texto.isNullOrBlank()) return
        val jarvis = jarvisAtivo()
        if (!vozLigada(c) && !jarvis) return
        if (jarvis) renovarJarvis()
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

    fun estaFalando() = falando

    // ---------------- escuta (só com o app aberto) ----------------
    private fun erroEscuta(ctx: Context): String? {
        if (!SpeechRecognizer.isRecognitionAvailable(ctx))
            return "Este celular não tem reconhecimento de voz disponível."
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            return "Preciso da permissão do microfone. Toque uma vez no ícone de microfone do chat, permita, e depois repita o pedido."
        return null
    }

    private fun ligarEscuta(ctx: Context): String {
        erroEscuta(ctx)?.let { return it }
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
                    if (erro != SpeechRecognizer.ERROR_NO_MATCH && erro != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                        ultimoErro = "erro $erro às " + java.text.SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(java.util.Date())
                        errosReais++
                    }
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
        ultimaFrase = "\"" + frase.take(60) + "\""
        val dest = destino ?: return
        if (jarvisAtivo()) {
            renovarJarvis()
            val r = VozComando.chamado(frase) ?: frase
            if (r.isBlank()) falarAgora("Sim, senhor?") else principal.post { dest(r) }
            return
        }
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
        principal.post { pararReconhecedor() }
        principal.postDelayed({ if (ttsPronto) tts?.speak(t, TextToSpeech.QUEUE_FLUSH, null, "horus") }, 300)
    }
}

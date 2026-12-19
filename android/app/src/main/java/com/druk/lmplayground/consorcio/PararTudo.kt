package com.druk.lmplayground.consorcio

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import java.text.Normalizer
import java.util.concurrent.CopyOnWriteArraySet

/**
 * "Para tudo" do Horus (ideia do Esc duas vezes do Freefall).
 * Dispara por: frase "para tudo" / "cancela", dois toques rápidos no volume para baixo
 * (só com o controle de tela ligado) ou o botão Cancelar da notificação.
 * Cancela a ação em contagem, a leitura de tela marcada, a fala e a resposta da IA.
 */
object PararTudo {

    /** Quem sabe parar a geração da IA (o ConversationViewModel se registra aqui). */
    class Ouvinte(val ocupado: () -> Boolean, val parar: () -> Unit)
    private val ouvintes = CopyOnWriteArraySet<Ouvinte>()
    fun registrar(o: Ouvinte) { ouvintes += o }
    fun remover(o: Ouvinte) { ouvintes -= o }

    private fun norm(s: String) =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            .trim().trimEnd('.', '!', '?').replace(Regex("\\s+"), " ")

    private val FRASE_TUDO = Regex("""^(horus[ ,]*)?(para|pare|parar|cancela|cancele|cancelar|interrompe|interrompa) (tudo|ja|agora)$|^(horus[ ,]*)?(para|pare|chega)$""")
    private val FRASE_CANCELA = Regex("""^(horus[ ,]*)?(cancela|cancele|cancelar|nao|não|para|pare|espera|espere|nao faz|nao abre|nao abra)$""")

    fun ehPararTudo(texto: String) = FRASE_TUDO.matches(norm(texto))
    fun ehCancelar(texto: String) = FRASE_CANCELA.matches(norm(texto))

    /** Tem algo que dá para parar agora? (para o volume não agir à toa). */
    fun algoRodando(): Boolean =
        AcaoAdiada.temPendente() || VozHorus.estaFalando() || ouvintes.any { try { it.ocupado() } catch (e: Exception) { false } }

    /** Para tudo e devolve o que foi parado. Pode ser chamado de qualquer thread. */
    fun executar(c: Context): String {
        val parados = mutableListOf<String>()
        AcaoAdiada.cancelar(c)?.let { parados += "cancelei: $it" }
        if (VozHorus.estaFalando()) parados += "parei de falar"
        VozHorus.calar()
        var gerando = false
        for (o in ouvintes) {
            try { if (o.ocupado()) { gerando = true; o.parar() } } catch (e: Exception) { }
        }
        if (gerando) parados += "parei a resposta da IA"
        return if (parados.isEmpty()) "Parado. Não tinha nada rodando."
        else "⛔ Parei tudo: " + parados.joinToString("; ") + "."
    }
}

/**
 * Ação com contagem regressiva antes de acontecer (abrir WhatsApp, discador, SMS, e-mail,
 * ler a tela). Mostra uma notificação com o tempo correndo e o botão Cancelar.
 */
object AcaoAdiada {
    const val SEGUNDOS_PADRAO = 5
    private const val CANAL = "horus_confirmar"
    private const val ID_NOTIF = 7002
    const val ACAO_CANCELAR = "com.druk.lmplayground.HORUS_CANCELAR"

    private val principal = Handler(Looper.getMainLooper())
    @Volatile private var pendente: Runnable? = null
    @Volatile private var descricao: String? = null

    fun temPendente() = pendente != null

    /**
     * Marca a ação para daqui a [segundos]. [acao] roda na thread principal e devolve
     * null se deu certo ou um texto de erro (que vira notificação).
     */
    fun agendar(c: Context, desc: String, segundos: Int = SEGUNDOS_PADRAO, acao: () -> String?): String {
        val ctx = c.applicationContext
        cancelar(ctx)
        val r = object : Runnable {
            override fun run() {
                if (pendente !== this) return
                pendente = null
                descricao = null
                fecharNotificacao(ctx)
                val erro = try { acao() } catch (e: Exception) { "Não consegui: ${e.message}" }
                if (erro != null) avisar(ctx, "Horus", erro)
            }
        }
        pendente = r
        descricao = desc
        principal.postDelayed(r, segundos * 1000L)
        notificarContagem(ctx, desc, segundos)
        return "⏳ Em $segundos segundos: $desc.\nPara não fazer, diga \"cancela\" ou toque em Cancelar na notificação."
    }

    /** Cancela a ação marcada. Devolve a descrição dela, ou null se não havia nenhuma. */
    fun cancelar(c: Context): String? {
        val r = pendente ?: return null
        val d = descricao
        pendente = null
        descricao = null
        principal.removeCallbacks(r)
        fecharNotificacao(c.applicationContext)
        return d ?: "a ação marcada"
    }

    private fun gerente(c: Context): NotificationManager? {
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return null
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                android.app.NotificationChannel(CANAL, "Confirmação de ações", NotificationManager.IMPORTANCE_HIGH)
            )
        }
        return nm
    }

    private fun podeNotificar(c: Context) =
        Build.VERSION.SDK_INT < 33 || androidx.core.content.ContextCompat.checkSelfPermission(
            c, android.Manifest.permission.POST_NOTIFICATIONS
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun notificarContagem(c: Context, desc: String, segundos: Int) {
        if (!podeNotificar(c)) return
        val nm = gerente(c) ?: return
        val cancelarPi = PendingIntent.getBroadcast(
            c, 0, Intent(c, CancelarAcaoReceiver::class.java).setAction(ACAO_CANCELAR),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val b = NotificationCompat.Builder(c, CANAL)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("Horus vai agir em $segundos s")
            .setContentText(desc.replaceFirstChar { it.uppercase() })
            .setStyle(NotificationCompat.BigTextStyle().bigText(desc.replaceFirstChar { it.uppercase() }))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setOnlyAlertOnce(true)
            .setWhen(System.currentTimeMillis() + segundos * 1000L)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setTimeoutAfter(segundos * 1000L + 1500L)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancelar", cancelarPi)
        if (Build.VERSION.SDK_INT >= 24) b.setChronometerCountDown(true)
        try { nm.notify(ID_NOTIF, b.build()) } catch (e: Exception) { }
    }

    private fun fecharNotificacao(c: Context) {
        try { (c.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)?.cancel(ID_NOTIF) } catch (e: Exception) { }
    }

    fun avisar(c: Context, titulo: String, corpo: String) {
        if (!podeNotificar(c)) return
        val nm = gerente(c) ?: return
        val n = NotificationCompat.Builder(c, CANAL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(titulo).setContentText(corpo)
            .setStyle(NotificationCompat.BigTextStyle().bigText(corpo))
            .setTimeoutAfter(8000L)
            .setAutoCancel(true).build()
        try { nm.notify(ID_NOTIF + 1, n) } catch (e: Exception) { }
    }
}

/** Botão "Cancelar" da notificação de contagem. */
class CancelarAcaoReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != AcaoAdiada.ACAO_CANCELAR) return
        val d = AcaoAdiada.cancelar(context)
        if (d != null) AcaoAdiada.avisar(context, "Horus: cancelado", "Não fiz: $d.")
    }
}

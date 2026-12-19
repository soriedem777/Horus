package com.druk.lmplayground.consorcio

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Serviço de acessibilidade do Horus. FICA DESLIGADO até você ativar nas configurações do Android.
 * Só lê a tela quando você pede e confirma. Não toca, não digita, não guarda nada em disco.
 * Apps de banco, pagamento, senha e código são bloqueados. Campos de senha e de digitação nunca são lidos.
 */
class HorusAcessibilidade : AccessibilityService() {

    companion object {
        @Volatile var instancia: HorusAcessibilidade? = null
        const val MEU_PACOTE = "com.druk.lmplayground"
    }

    @Volatile var pacoteAtual: String? = null

    override fun onServiceConnected() { instancia = this }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        // só anota QUAL app está na frente (nome do pacote); o conteúdo só é lido sob pedido
        if (e?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val p = e.packageName?.toString()
            if (p != null) pacoteAtual = p
        }
    }

    override fun onInterrupt() {}

    // Dois toques rápidos no volume para baixo = "para tudo" (só se houver algo rodando).
    // Nunca segura a tecla: o volume continua funcionando normal.
    private var ultimoVolume = 0L
    override fun onKeyEvent(e: KeyEvent?): Boolean {
        if (e == null || e.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN || e.action != KeyEvent.ACTION_DOWN || e.repeatCount != 0) return false
        val agora = SystemClock.uptimeMillis()
        if (agora - ultimoVolume in 1..700) {
            ultimoVolume = 0L
            if (PararTudo.algoRodando()) {
                val ctx = applicationContext
                Handler(Looper.getMainLooper()).post {
                    val r = PararTudo.executar(ctx)
                    AcaoAdiada.avisar(ctx, "Horus: parado", r)
                }
            }
        } else ultimoVolume = agora
        return false
    }

    override fun onUnbind(intent: Intent?): Boolean { instancia = null; return super.onUnbind(intent) }
    override fun onDestroy() { instancia = null; super.onDestroy() }

    class Leitura(val pacote: String?, val texto: String?, val motivo: String?)

    fun lerTela(): Leitura {
        val raiz = try { rootInActiveWindow } catch (e: Exception) { null }
            ?: return Leitura(null, null, "Não consegui ver a tela agora. Tente de novo.")
        val pacote = raiz.packageName?.toString()
        if (pacote == MEU_PACOTE) return Leitura(pacote, null, "A tela da frente era o próprio Horus. Troque para o app que quer ler e tente de novo.")
        if (TelaComando.pacoteBloqueado(pacote)) return Leitura(pacote, null, "Essa tela é de um app de banco, pagamento, senha ou código. Por segurança, não leio.")
        val partes = LinkedHashSet<String>()
        val pilha = ArrayDeque<AccessibilityNodeInfo>()
        pilha.addLast(raiz)
        var visitados = 0
        while (pilha.isNotEmpty() && visitados < 800) {
            val no = pilha.removeLast()
            visitados++
            try {
                if (!no.isPassword && !no.isEditable && no.isVisibleToUser) {
                    val t = (no.text ?: no.contentDescription)?.toString()?.trim()
                    if (!t.isNullOrEmpty() && t.length < 600) partes += t
                }
                for (i in no.childCount - 1 downTo 0) no.getChild(i)?.let { pilha.addLast(it) }
            } catch (e: Exception) { /* nó sumiu: segue */ }
        }
        val texto = TelaComando.mascarar(partes.joinToString("\n")).take(3000)
        return Leitura(pacote, texto, if (texto.isBlank()) "Não achei texto nessa tela (pode ser uma imagem)." else null)
    }
}

object ControleTela {
    private const val PREFS = "horus_tela"
    private const val CANAL = "horus_tela"
    private val principal = Handler(Looper.getMainLooper())
    private var aguardandoConfirmar = false
    @Volatile private var ultimaTexto: String? = null
    @Volatile private var ultimaApp: String? = null

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun pausado(c: Context) = prefs(c).getBoolean("pausado", false)

    private fun registrar(c: Context, app: String, resultado: String) {
        val linha = SimpleDateFormat("dd/MM HH:mm", Locale("pt", "BR")).format(Date()) + " – $app – $resultado"
        val antigas = (prefs(c).getString("log", "") ?: "").split("\n").filter { it.isNotBlank() }
        prefs(c).edit().putString("log", (antigas + linha).takeLast(20).joinToString("\n")).apply()
    }

    private fun nomeApp(c: Context, pacote: String?): String {
        if (pacote == null) return "app desconhecido"
        return try { c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(pacote, 0)).toString() } catch (e: Exception) { pacote }
    }

    fun tratar(c: Context, texto: String): String? {
        val ctx = c.applicationContext
        if (aguardandoConfirmar) {
            aguardandoConfirmar = false
            val n = texto.trim().lowercase().trim('.', '!', ' ')
            if (n == "sim" || n == "confirmo" || n == "pode" || n == "pode ler" || n == "ok") return iniciarLeitura(ctx)
            if (n == "nao" || n == "não" || n == "cancela") return "Certo, não li nada."
        }
        val acao = TelaComando.interpretar(texto) ?: return null
        val servico = HorusAcessibilidade.instancia
        return when (acao) {
            AcaoTela.ATIVAR -> {
                try { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { }
                prefs(ctx).edit().putBoolean("pausado", false).apply()
                "Abri as configurações de Acessibilidade. Procure \"Horus\" em apps instalados e ligue.\n\n" +
                    "Se o Android disser \"configuração restrita\": vá em Configurações → Apps → Horus → ⋮ (três pontinhos) → \"Permitir configurações restritas\" e tente de novo.\n\n" +
                    "Ele só lê a tela quando você pedir e confirmar, e nunca lê apps de banco, senhas ou códigos."
            }
            AcaoTela.STATUS -> "Controle de tela: " + (if (servico == null) "DESLIGADO (diga \"ativa o controle de tela\")" else if (pausado(ctx)) "ligado, mas PAUSADO" else "LIGADO, esperando seu pedido") +
                ".\nPara pausar: \"pausa o controle de tela\". Para desligar de vez: \"desliga o controle de tela de vez\"."
            AcaoTela.PAUSAR -> { prefs(ctx).edit().putBoolean("pausado", true).apply(); "Pausado. Não vou ler nenhuma tela até você dizer \"retoma o controle de tela\"." }
            AcaoTela.RETOMAR -> { prefs(ctx).edit().putBoolean("pausado", false).apply(); "Retomado. Posso ler a tela quando você pedir." }
            AcaoTela.DESLIGAR -> {
                if (servico != null) { try { servico.disableSelf() } catch (e: Exception) { } }
                prefs(ctx).edit().putBoolean("pausado", false).apply()
                ultimaTexto = null
                "Controle de tela DESLIGADO de vez. Para ligar de novo, diga \"ativa o controle de tela\"."
            }
            AcaoTela.APAGAR -> { ultimaTexto = null; ultimaApp = null; "Apaguei a última leitura da tela." }
            AcaoTela.REGISTRO -> {
                val log = (prefs(ctx).getString("log", "") ?: "").trim()
                if (log.isEmpty()) "Nenhuma leitura registrada." else "Últimas leituras (sem o conteúdo):\n$log"
            }
            AcaoTela.MOSTRAR -> ultimaTexto?.let { "Última leitura (${ultimaApp ?: "app"}):\n\n$it" } ?: "Ainda não li nenhuma tela. Diga \"lê a tela\"."
            AcaoTela.LER -> {
                if (servico == null) return "O controle de tela está desligado. Diga \"ativa o controle de tela\" para ligar nas configurações."
                if (pausado(ctx)) return "O controle de tela está PAUSADO. Diga \"retoma o controle de tela\" se quiser que eu leia."
                aguardandoConfirmar = true
                "Vou ler o TEXTO da tela que estiver aberta (sem tocar em nada e sem ler apps de banco, senhas ou códigos). Confirma? Responda sim ou não."
            }
        }
    }

    private fun iniciarLeitura(ctx: Context): String {
        AcaoAdiada.agendar(ctx, "leio o texto da tela que estiver aberta", 8) { fazerLeitura(ctx); null }
        return "Ok. Troque agora para o app que quer que eu leia. Em 8 segundos eu leio e aviso por notificação " +
            "(e você pode pedir \"mostra a tela lida\").\nPara não ler, toque em Cancelar na notificação ou aperte duas vezes o volume para baixo."
    }

    private fun fazerLeitura(ctx: Context) {
        val s = HorusAcessibilidade.instancia
        if (s == null || pausado(ctx)) { avisar(ctx, "Horus: leitura cancelada", "O controle de tela está desligado ou pausado."); return }
        val r = s.lerTela()
        val app = nomeApp(ctx, r.pacote)
        if (r.texto == null || r.motivo != null && r.texto.isBlank()) {
            registrar(ctx, app, "não lido")
            avisar(ctx, "Horus: não li a tela", r.motivo ?: "Sem texto.")
            return
        }
        ultimaTexto = r.texto
        ultimaApp = app
        registrar(ctx, app, "lido, ${r.texto.length} caracteres")
        avisar(ctx, "Horus leu a tela de $app", r.texto.take(1500))
    }

    private fun avisar(c: Context, titulo: String, corpo: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CANAL, "Leitura de tela", NotificationManager.IMPORTANCE_HIGH))
        val abrir = c.packageManager.getLaunchIntentForPackage(c.packageName)?.let {
            PendingIntent.getActivity(c, 0, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        val n = NotificationCompat.Builder(c, CANAL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(titulo).setContentText(corpo.lineSequence().firstOrNull() ?: corpo)
            .setStyle(NotificationCompat.BigTextStyle().bigText(corpo))
            .setAutoCancel(true).setContentIntent(abrir).build()
        nm.notify(7001, n)
    }
}

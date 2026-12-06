package com.druk.lmplayground.consorcio

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Lê SOMENTE as notificações de apps de e-mail (Gmail, Outlook) e guarda um resumo curto no celular.
 * Mensagens de banco, senha e código nunca são guardadas (só a hora, para contar como "escondidas").
 */
class HorusEmailListener : NotificationListenerService() {

    override fun onListenerDisconnected() {
        EmailAndroid.marcarConexao(applicationContext, 0L)
        try { requestRebind(android.content.ComponentName(this, HorusEmailListener::class.java)) } catch (e: Exception) { }
    }

    override fun onListenerConnected() {
        EmailAndroid.marcarConexao(applicationContext, System.currentTimeMillis())
        try { for (s in activeNotifications ?: emptyArray()) EmailAndroid.registrar(applicationContext, s) } catch (e: Exception) { }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        try { EmailAndroid.registrar(applicationContext, sbn) } catch (e: Exception) { }
    }
}

object EmailAndroid {

    // ---- conta IMAP (leitura direta, senha de app guardada cifrada no Keystore do Android) ----
    private const val ALIAS = "horus_email_key"

    private fun chave(): javax.crypto.SecretKey {
        val ks = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? javax.crypto.SecretKey)?.let { return it }
        val g = javax.crypto.KeyGenerator.getInstance(android.security.keystore.KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(android.security.keystore.KeyGenParameterSpec.Builder(ALIAS,
            android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return g.generateKey()
    }

    private fun cifrar(t: String): String {
        val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding"); c.init(javax.crypto.Cipher.ENCRYPT_MODE, chave())
        val b = c.doFinal(t.toByteArray(Charsets.UTF_8))
        return android.util.Base64.encodeToString(c.iv, android.util.Base64.NO_WRAP) + ":" + android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP)
    }

    private fun decifrar(t: String): String {
        val (iv, b) = t.split(":")
        val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        c.init(javax.crypto.Cipher.DECRYPT_MODE, chave(), javax.crypto.spec.GCMParameterSpec(128, android.util.Base64.decode(iv, android.util.Base64.NO_WRAP)))
        return String(c.doFinal(android.util.Base64.decode(b, android.util.Base64.NO_WRAP)), Charsets.UTF_8)
    }

    private fun contaEmail(c: Context): String? = c.getSharedPreferences("horus_email", Context.MODE_PRIVATE).getString("imap_email", null)
    private fun contaSenha(c: Context): String? = try {
        c.getSharedPreferences("horus_email", Context.MODE_PRIVATE).getString("imap_senha", null)?.let { decifrar(it) }
    } catch (e: Exception) { null }

    private fun servidor(email: String): Pair<String, Boolean> {
        val d = email.substringAfter('@').lowercase()
        return when {
            d == "gmail.com" || d == "googlemail.com" -> "imap.gmail.com" to true
            d == "outlook.com" || d == "hotmail.com" || d == "live.com" -> "outlook.office365.com" to false
            d == "yahoo.com" || d == "yahoo.com.br" -> "imap.mail.yahoo.com" to false
            else -> "imap.$d" to false
        }
    }

    private fun configurar(c: Context, email: String, senha: String): String {
        val limpa = senha.replace(" ", "")
        if (limpa.length != 16 || !limpa.all { it.isLetter() })
            return "A senha de app do Google tem 16 letras (sem números). Use a que você anotou na página de senhas de app, não a senha normal do e-mail. Mande de novo: configurar e-mail $email SENHA"
        val (host, gm) = servidor(email)
        val cli = ImapCliente(host, 993)
        try {
            cli.conectar(); cli.entrar(email, limpa); cli.fechar()
        } catch (e: ImapCliente.Falha) {
            cli.fechar()
            return if (e.msg == "login recusado") "O Google recusou a senha. Confira se é a senha de app (16 letras) e se o e-mail está certo. Se precisar, crie outra em myaccount.google.com/apppasswords."
            else "Não consegui falar com o servidor de e-mail (${e.msg}). Veja a internet e tente de novo."
        } catch (e: Exception) {
            cli.fechar(); return "Não consegui conectar ao servidor de e-mail. Veja a internet e tente de novo."
        }
        c.getSharedPreferences("horus_email", Context.MODE_PRIVATE).edit()
            .putString("imap_email", email).putString("imap_senha", cifrar(limpa)).putBoolean("ligado", true).apply()
        return "Conectado ✅ ao e-mail $email.\nAgora pergunte: tem e-mail novo?\n\nPor segurança, apague esta conversa depois, porque ela tem a senha digitada. O Horus só lê os e-mails: nunca apaga, envia ou marca como lido."
    }

    private fun lerImap(c: Context, a: AcaoEmail.Ler, email: String, senha: String): String {
        val hoje = LocalDate.now()
        val (host, gm) = servidor(email)
        val cli = ImapCliente(host, 993)
        val msgs: List<EmailMsg> = try {
            cli.conectar(); cli.entrar(email, senha)
            cli.naoLidos(25, gm)
        } catch (e: ImapCliente.Falha) {
            return if (e.msg == "login recusado") "O Google recusou a senha guardada. Crie outra senha de app e mande: configurar e-mail $email SENHA" else "Não consegui ler o e-mail agora (${e.msg}). Tente de novo."
        } catch (e: Exception) {
            return "Não consegui ler o e-mail agora. Veja a internet e tente de novo."
        } finally { cli.fechar() }
        var lista = msgs.filter { !a.soHoje || EmailParse.deHoje(it, hoje) }
        val ocultos = lista.count { SENSIVEL.containsMatchIn(AgendaEdicao.norm(it.de + " " + it.assunto)) }
        var vis = lista.filter { !SENSIVEL.containsMatchIn(AgendaEdicao.norm(it.de + " " + it.assunto)) }
        if (a.de != null) { val q = AgendaEdicao.norm(a.de); vis = vis.filter { AgendaEdicao.norm(it.de).contains(q) } }
        if (vis.isEmpty()) {
            val base = if (a.de != null) "Não achei e-mail não lido de \"${a.de}\"" else if (a.soHoje) "Nenhum e-mail novo hoje" else "Nenhum e-mail novo (não lido)"
            return base + "." + (if (ocultos > 0) " ($ocultos escondido(s) por segurança)" else "")
        }
        val linhas = vis.take(8).joinToString("\n") { m ->
            val d = m.data
            val quando = if (d == null) "" else if (d.toLocalDate() == hoje) "%02d:%02d – ".format(d.hour, d.minute) else "%02d/%02d %02d:%02d – ".format(d.dayOfMonth, d.monthValue, d.hour, d.minute)
            "• $quando${m.de}: ${m.assunto}"
        }
        val extra = if (ocultos > 0) "\n\n($ocultos mensagem(ns) de banco/código ficaram escondidas por segurança.)" else ""
        return "E-mails não lidos (${vis.size}):\n$linhas$extra"
    }

    private const val PREFS = "horus_email"
    private const val MAX = 40
    private val ZONA: ZoneId get() = ZoneId.systemDefault()
    private val APPS = setOf("com.google.android.gm", "com.google.android.gm.lite", "com.microsoft.office.outlook")

    private val SENSIVEL = Regex(
        """codigo|senha|token|verifica|confirma[cç]|\botp\b|banco|\bpix\b|saldo|cartao|fatura|boleto|cobranca|fraude|transferencia|compra aprovada|nubank|itau|bradesco|santander|caixa economica|\bcaixa\b|sicoob|sicredi|\binter\b|c6 bank|picpay|mercado pago|paypal|binance|seguranca|\blogin\b|acesso|gov\.br|receita federal|\b\d{4,8}\b""",
        RegexOption.IGNORE_CASE
    )

    private fun ligado(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("ligado", true)

    private fun carregar(c: Context): MutableList<JSONObject> {
        val l = mutableListOf<JSONObject>()
        try {
            val a = JSONArray(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("lista", "[]") ?: "[]")
            for (i in 0 until a.length()) l += a.getJSONObject(i)
        } catch (e: Exception) { }
        return l
    }

    private fun salvar(c: Context, l: List<JSONObject>) {
        val a = JSONArray()
        for (o in l.takeLast(MAX)) a.put(o)
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("lista", a.toString()).apply()
    }

    fun marcarConexao(c: Context, t: Long) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong("conectado_em", t).apply()
    }

    private fun nota(c: Context, vistasMais: Int, gmailMais: Int, decisao: String?) {
        val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val e = p.edit()
        if (vistasMais != 0) e.putInt("vistas", p.getInt("vistas", 0) + vistasMais)
        if (gmailMais != 0) e.putInt("vistas_mail", p.getInt("vistas_mail", 0) + gmailMais)
        if (decisao != null) e.putString("ultima_decisao", "%tH:%<tM – %s".format(System.currentTimeMillis(), decisao))
        e.apply()
    }

    @Synchronized
    fun registrar(c: Context, sbn: StatusBarNotification) {
        if (sbn.packageName !in APPS) { nota(c, 1, 0, null); return }
        nota(c, 1, 1, null)
        if (!ligado(c)) { nota(c, 0, 0, "ignorada (leitura desligada)"); return }
        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) { nota(c, 0, 0, "ignorada (resumo de grupo)"); return }
        if (n.flags and Notification.FLAG_ONGOING_EVENT != 0) { nota(c, 0, 0, "ignorada (fixa)"); return }
        val ex = n.extras
        if (ex == null) { nota(c, 0, 0, "ignorada (sem dados)"); return }
        fun txt(k: String) = ex.getCharSequence(k)?.toString()?.trim().orEmpty()
        var de = txt(Notification.EXTRA_TITLE)
        if (de.isEmpty()) de = txt(Notification.EXTRA_TITLE_BIG)
        var assunto = txt(Notification.EXTRA_TEXT)
        if (assunto.isEmpty()) assunto = (ex.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.firstOrNull()?.toString() ?: "").trim()
        if (assunto.isEmpty()) assunto = txt(Notification.EXTRA_SUB_TEXT)
        val grande = txt(Notification.EXTRA_BIG_TEXT)
        if (de.isEmpty() && assunto.isEmpty() && grande.isEmpty()) { nota(c, 0, 0, "ignorada (sem texto)"); return }
        val t = if (sbn.postTime > 0) sbn.postTime else System.currentTimeMillis()
        val chave = sbn.key ?: (sbn.packageName + sbn.id)
        val l = carregar(c)
        l.removeAll { it.optString("k") == chave }
        val tudo = AgendaEdicao.norm("$de $assunto $grande")
        val o = JSONObject().put("k", chave).put("t", t)
        if (SENSIVEL.containsMatchIn(tudo)) {
            o.put("oculto", true)
            nota(c, 0, 0, "escondida (banco/código)")
        } else {
            val previa = if (grande.isNotEmpty() && grande != assunto) grande else ""
            o.put("de", de.take(60)).put("assunto", assunto.take(100)).put("previa", previa.take(90))
            nota(c, 0, 0, "guardada")
        }
        l += o
        salvar(c, l)
    }

    private fun ativo(c: Context) = NotificationManagerCompat.getEnabledListenerPackages(c).contains(c.packageName)

    private fun abrirAjustes(c: Context) {
        try { c.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { }
    }

    private const val COMO_ATIVAR =
        "Para eu ver seus e-mails, vou abrir a tela de acesso às notificações. Ative o Horus (ou LM Playground) na lista e confirme.\n\n" +
        "Eu só leio as notificações do Gmail/Outlook. Nada de banco, senha ou código é guardado.\n\n" +
        "Se o Android disser \"configuração restrita\": Configurações > Apps > Horus > ⋮ (três pontos) > Permitir configurações restritas, e tente de novo."

    fun tratar(c: Context, texto: String): String? {
        val a = try { EmailComando.interpretar(texto) } catch (e: Exception) { null } ?: return null
        return when (a) {
            is AcaoEmail.Ativar -> {
                c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("ligado", true).apply()
                if (ativo(c)) "A leitura de e-mails já está ativa ✅. Pergunte: tem e-mail novo?"
                else { abrirAjustes(c); COMO_ATIVAR }
            }
            is AcaoEmail.Desativar -> {
                c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("ligado", false).putString("lista", "[]").apply()
                "Leitura de e-mails desligada e a lista apagada. (Para desligar de vez, tire o Horus da tela de acesso às notificações.)"
            }
            is AcaoEmail.Configurar -> configurar(c, a.email, a.senha)
            is AcaoEmail.Esquecer -> {
                c.getSharedPreferences("horus_email", Context.MODE_PRIVATE).edit().remove("imap_email").remove("imap_senha").apply()
                "Conta de e-mail esquecida. A senha foi apagada do Horus. (Para cancelar de vez, apague a senha de app em myaccount.google.com/apppasswords.)"
            }
            is AcaoEmail.Diagnostico -> diagnostico(c)
            is AcaoEmail.Limpar -> {
                c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("lista", "[]").apply()
                "Lista de e-mails apagada."
            }
            is AcaoEmail.Ler -> {
                val ce = contaEmail(c); val cs = contaSenha(c)
                if (ce != null && cs != null) lerImap(c, a, ce, cs)
                else if (!ativo(c)) { abrirAjustes(c); COMO_ATIVAR }
                else if (!ligado(c)) "A leitura de e-mails está desligada. Diga: ativa a leitura de e-mails."
                else ler(c, a)
            }
        }
    }

    private fun diagnostico(c: Context): String {
        val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val con = p.getLong("conectado_em", 0L)
        val conTxt = if (con > 0) "sim (desde " + LocalDateTime.ofInstant(Instant.ofEpochMilli(con), ZONA).let { "%02d:%02d".format(it.hour, it.minute) } + ")" else "não"
        return "Diagnóstico dos e-mails:\n" +
            "• Leitura direta (IMAP): " + (contaEmail(c)?.let { "configurada para $it" } ?: "não configurada") + "\n" +
            "• Acesso às notificações: " + (if (ativo(c)) "ativo" else "INATIVO") + "\n" +
            "• Serviço conectado agora: $conTxt\n" +
            "• Leitura ligada: " + (if (ligado(c)) "sim" else "não") + "\n" +
            "• Notificações vistas (todos os apps): ${p.getInt("vistas", 0)}\n" +
            "• Notificações do Gmail/Outlook: ${p.getInt("vistas_mail", 0)}\n" +
            "• Última do Gmail: ${p.getString("ultima_decisao", "nenhuma ainda")}\n" +
            "• E-mails guardados: ${carregar(c).size}"
    }

    private fun ler(c: Context, a: AcaoEmail.Ler): String {
        val hoje = LocalDate.now()
        val todos = carregar(c).filter { o ->
            if (!a.soHoje) true
            else LocalDateTime.ofInstant(Instant.ofEpochMilli(o.optLong("t")), ZONA).toLocalDate() == hoje
        }.sortedByDescending { it.optLong("t") }
        val ocultos = todos.count { it.optBoolean("oculto") }
        var vis = todos.filter { !it.optBoolean("oculto") }
        if (a.de != null) {
            val q = AgendaEdicao.norm(a.de)
            vis = vis.filter { AgendaEdicao.norm(it.optString("de")).contains(q) }
        }
        if (vis.isEmpty()) {
            val base = if (a.de != null) "Não achei e-mail de \"${a.de}\"" else if (a.soHoje) "Nenhum e-mail novo hoje" else "Nenhum e-mail novo"
            val extra = if (ocultos > 0) " ($ocultos escondido(s) por segurança)" else ""
            return "$base.$extra\n(Eu só vejo os e-mails que chegaram depois que a leitura foi ativada.)"
        }
        val linhas = vis.take(8).joinToString("\n") { o ->
            val d = LocalDateTime.ofInstant(Instant.ofEpochMilli(o.optLong("t")), ZONA)
            val quando = if (d.toLocalDate() == hoje) "%02d:%02d".format(d.hour, d.minute) else "%02d/%02d %02d:%02d".format(d.dayOfMonth, d.monthValue, d.hour, d.minute)
            val prev = o.optString("previa")
            "• $quando – ${o.optString("de")}: ${o.optString("assunto")}" + (if (prev.isNotEmpty()) "\n   $prev" else "")
        }
        val extra = if (ocultos > 0) "\n\n($ocultos mensagem(ns) de banco/código ficaram escondidas por segurança.)" else ""
        return "E-mails (${vis.size}):\n$linhas$extra"
    }
}

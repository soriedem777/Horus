package com.druk.lmplayground.consorcio

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

/** Tela transparente só para pedir a permissão de contatos. */
class PedirContatosActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pedir = registerForActivityResult(ActivityResultContracts.RequestPermission()) { finish() }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) finish()
        else pedir.launch(Manifest.permission.READ_CONTACTS)
    }
}

/** Abre discador, WhatsApp, SMS e e-mail já preenchidos. Quem toca em ligar/enviar é VOCÊ. */
object ContatoAndroid {

    private data class Achado(val nome: String, val numero: String)

    private fun temPermissao(c: Context) =
        ContextCompat.checkSelfPermission(c, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    private fun procurar(c: Context, nome: String): List<Achado> {
        val saida = mutableListOf<Achado>()
        val proj = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.TYPE,
        )
        val cur = try {
            c.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI, proj,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?", arrayOf("%$nome%"), null
            )
        } catch (e: Exception) { null }
        if (cur != null) {
            try {
                val vistos = HashSet<String>()
                while (cur.moveToNext()) {
                    val n = cur.getString(0) ?: continue
                    val num = (cur.getString(1) ?: continue).filter { it.isDigit() }
                    if (num.length < 8) continue
                    if (vistos.add(n + "|" + num)) saida += Achado(n, num)
                }
            } finally {
                cur.close()
            }
        }
        return saida
    }

    /** Devolve o número, ou um texto de pergunta/aviso para o usuário. */
    private sealed class Res { data class Ok(val nome: String, val num: String) : Res(); data class Msg(val txt: String) : Res() }

    private fun resolver(c: Context, alvo: String): Res {
        ContatoComando.numero(alvo)?.let { return Res.Ok(alvo.trim(), it) }
        if (!temPermissao(c)) {
            try {
                c.startActivity(Intent(c, PedirContatosActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) { /* sem tela: só avisa */ }
            return Res.Msg("Preciso da sua permissão para ler os contatos. Toque em Permitir e depois repita o pedido. (Ou digite o número direto.)")
        }
        val achados = procurar(c, alvo.trim())
        if (achados.isEmpty()) return Res.Msg("Não achei \"${alvo.trim()}\" nos seus contatos. Confira o nome ou digite o número.")
        val nomes = achados.map { it.nome }.distinct()
        if (nomes.size > 1)
            return Res.Msg("Achei mais de um contato:\n" + nomes.take(6).joinToString("\n") { "• $it" } + "\n\nRepita o pedido com o nome completo.")
        val num = achados.first().numero
        return Res.Ok(nomes.first(), num)
    }

    private fun abrir(c: Context, i: Intent): Boolean = try {
        c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    } catch (e: ActivityNotFoundException) { false } catch (e: Exception) { false }

    fun executar(c: Context, acao: AcaoContato): String {
        val ctx = c.applicationContext
        return when (acao) {
            is AcaoContato.Email -> {
                val email = ContatoComando.emailDe(acao.alvo)
                    ?: return "Para e-mail, diga o endereço. Ex.: manda e-mail para fulano@gmail.com assunto Proposta: segue em anexo."
                val i = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).apply {
                    putExtra(Intent.EXTRA_EMAIL, arrayOf(email))
                    putExtra(Intent.EXTRA_SUBJECT, acao.assunto)
                    putExtra(Intent.EXTRA_TEXT, acao.texto)
                }
                AcaoAdiada.agendar(ctx, "abro o e-mail para $email já preenchido (você confere e toca em enviar)") {
                    if (abrir(ctx, i)) null else "Não achei um app de e-mail neste celular."
                }
            }
            is AcaoContato.Ligar -> when (val r = resolver(ctx, acao.alvo)) {
                is Res.Msg -> r.txt
                is Res.Ok -> AcaoAdiada.agendar(ctx, "abro o discador com ${r.nome} (${r.num}) — você toca em ligar") {
                    if (abrir(ctx, Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + r.num)))) null else "Não consegui abrir o discador."
                }
            }
            is AcaoContato.Zap -> when (val r = resolver(ctx, acao.alvo)) {
                is Res.Msg -> r.txt
                is Res.Ok -> {
                    val t = if (acao.texto.isBlank()) "" else "?text=" + Uri.encode(acao.texto)
                    val desc = "abro o WhatsApp com ${r.nome}" +
                        (if (acao.texto.isBlank()) "" else " com a mensagem pronta: \"${acao.texto}\"") + " — você toca em enviar"
                    AcaoAdiada.agendar(ctx, desc) {
                        if (abrir(ctx, Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/" + ContatoComando.paraZap(r.num) + t)))) null
                        else "Não consegui abrir o WhatsApp."
                    }
                }
            }
            is AcaoContato.Sms -> when (val r = resolver(ctx, acao.alvo)) {
                is Res.Msg -> r.txt
                is Res.Ok -> {
                    val i = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + r.num)).putExtra("sms_body", acao.texto)
                    AcaoAdiada.agendar(ctx, "abro o SMS para ${r.nome} — você toca em enviar") {
                        if (abrir(ctx, i)) null else "Não consegui abrir o SMS."
                    }
                }
            }
        }
    }
}

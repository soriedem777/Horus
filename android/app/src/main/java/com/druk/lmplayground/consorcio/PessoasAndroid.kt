package com.druk.lmplayground.consorcio

import android.content.ContentProviderOperation
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.CallLog
import android.provider.ContactsContract
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Tela transparente que pede as permissões listadas (contatos, ligações, SMS). */
class PedirLeituraActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val perms = intent.getStringArrayExtra("perms") ?: emptyArray()
        val pedir = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { finish() }
        if (perms.isEmpty()) finish() else pedir.launch(perms)
    }
}

/** Criar/editar contatos (sempre com sim/não) e ler ligações e SMS (só leitura, local). */
object PessoasAndroid {

    private const val P_RC = "android.permission.READ_CONTACTS"
    private const val P_WC = "android.permission.WRITE_CONTACTS"
    private const val P_CL = "android.permission.READ_CALL_LOG"
    private const val P_SMS = "android.permission.READ_SMS"
    private const val VALIDADE = 5 * 60 * 1000L

    private sealed class Pend {
        abstract val desde: Long
        data class Novo(val nome: String, val num: String, override val desde: Long) : Pend()
        data class Add(val rawId: Long, val nome: String, val num: String, override val desde: Long) : Pend()
        data class Trocar(val dataId: Long, val nome: String, val antigo: String, val num: String, override val desde: Long) : Pend()
        data class Escolha(val lista: List<Ct>, val trocar: Boolean, val num: String, override val desde: Long) : Pend()
    }

    private var pend: Pend? = null
    private val ZONA: ZoneId get() = ZoneId.systemDefault()

    private fun tem(c: Context, p: String) = ContextCompat.checkSelfPermission(c, p) == PackageManager.PERMISSION_GRANTED

    private fun pedir(c: Context, vararg perms: String, motivo: String): String {
        try {
            c.startActivity(Intent(c, PedirLeituraActivity::class.java).putExtra("perms", arrayOf(*perms)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) { }
        return "Preciso da sua permissão para $motivo. Toque em Permitir e depois repita o pedido."
    }

    private fun sim(n: String) = Regex("""^(sim|s|pode|pode sim|confirmo|confirma|isso|isso mesmo|ok|claro|salva|salvar)$""").matches(n)
    private fun nao(n: String) = Regex("""^(nao|n|nao quero|cancela|cancelar|deixa|deixa quieto|esquece|melhor nao|para)$""").matches(n)

    fun tratar(c: Context, texto: String): String? {
        val n = AgendaEdicao.norm(texto).trimEnd('.', '!', '?').trim()
        var p = pend
        if (p != null && System.currentTimeMillis() - p.desde > VALIDADE) { p = null; pend = null }
        if (p != null) {
            if (nao(n)) { pend = null; return "Ok, não mexi em nada." }
            if (p is Pend.Escolha) {
                val k = Regex("""^(?:o |a |numero )?(\d{1,2})$""").matchEntire(n)?.groupValues?.get(1)?.toInt()
                if (k != null && k >= 1 && k <= p.lista.size) {
                    pend = null
                    return try {
                        if (p.trocar) trocarCom(c, p.lista[k - 1], p.num) else adicionarCom(c, p.lista[k - 1], p.num)
                    } catch (e: Exception) { "Não consegui fazer isso agora. Use o app Contatos." }
                }
            } else if (sim(n)) {
                pend = null
                return try { executar(c, p) } catch (e: Exception) { "Não consegui salvar agora. Tente pelo app Contatos." }
            }
            pend = null // mudou de assunto
        }
        val acao = try { PessoasComando.interpretar(texto, LocalDate.now()) } catch (e: Exception) { null } ?: return null
        return try {
            when (acao) {
                is AcaoPessoas.NovoContato -> novo(c, acao)
                is AcaoPessoas.AddTelefone -> adicionar(c, acao)
                is AcaoPessoas.TrocarTelefone -> trocar(c, acao)
                is AcaoPessoas.Chamadas -> chamadas(c, acao)
                is AcaoPessoas.Sms -> sms(c, acao)
            }
        } catch (e: SecurityException) {
            "O Android não deixou acessar isso. Confira a permissão do Horus nas configurações do celular."
        } catch (e: Exception) {
            "Não consegui fazer isso agora. Tente de novo."
        }
    }

    // ---------------- contatos ----------------

    private data class Ct(val id: Long, val nome: String)

    private fun achar(c: Context, nome: String): List<Ct> {
        val palavras = AgendaEdicao.norm(nome).split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        if (palavras.isEmpty()) return emptyList()
        val saida = mutableListOf<Ct>()
        c.contentResolver.query(
            ContactsContract.Contacts.CONTENT_URI,
            arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME),
            null, null, null
        )?.use { k ->
            while (k.moveToNext()) {
                val nm = k.getString(1) ?: continue
                val nn = AgendaEdicao.norm(nm)
                if (palavras.all { it in nn }) saida += Ct(k.getLong(0), nm)
            }
        }
        return saida
    }

    private fun rawDe(c: Context, contatoId: Long): Long? {
        c.contentResolver.query(
            ContactsContract.RawContacts.CONTENT_URI,
            arrayOf(ContactsContract.RawContacts._ID),
            ContactsContract.RawContacts.CONTACT_ID + "=? AND " + ContactsContract.RawContacts.DELETED + "=0",
            arrayOf(contatoId.toString()), null
        )?.use { k -> if (k.moveToFirst()) return k.getLong(0) }
        return null
    }

    private fun telefones(c: Context, contatoId: Long): List<Pair<Long, String>> {
        val l = mutableListOf<Pair<Long, String>>()
        c.contentResolver.query(
            ContactsContract.Data.CONTENT_URI,
            arrayOf(ContactsContract.Data._ID, ContactsContract.CommonDataKinds.Phone.NUMBER),
            ContactsContract.Data.CONTACT_ID + "=? AND " + ContactsContract.Data.MIMETYPE + "=?",
            arrayOf(contatoId.toString(), ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE), null
        )?.use { k -> while (k.moveToNext()) l += k.getLong(0) to (k.getString(1) ?: "") }
        return l
    }

    private fun precisaContatos(c: Context): String? =
        if (tem(c, P_RC) && tem(c, P_WC)) null else pedir(c, P_RC, P_WC, motivo = "ver e salvar contatos")

    private fun novo(c: Context, a: AcaoPessoas.NovoContato): String {
        precisaContatos(c)?.let { return it }
        val iguais = achar(c, a.nome).filter { AgendaEdicao.norm(it.nome) == AgendaEdicao.norm(a.nome) }
        if (iguais.isNotEmpty()) return "Já existe um contato chamado \"${iguais[0].nome}\". Para juntar um número, diga: adiciona o telefone do ${a.nome} ${PessoasComando.formatarNumero(a.numero)}."
        pend = Pend.Novo(a.nome, a.numero, System.currentTimeMillis())
        return "Salvar este contato?\n• ${a.nome}\n• ${PessoasComando.formatarNumero(a.numero)}\n\nResponda sim ou não."
    }

    private fun escolher(c: Context, nome: String, trocar: Boolean, num: String): Pair<Ct?, String?> {
        val l = achar(c, nome)
        if (l.isEmpty()) return null to "Não achei \"$nome\" nos seus contatos. Confira o nome."
        if (l.size == 1) return l[0] to null
        val primeira = AgendaEdicao.norm(nome).split(Regex("[^a-z0-9]+")).firstOrNull { it.isNotEmpty() } ?: ""
        val ord = l.sortedWith(compareBy({ AgendaEdicao.norm(it.nome).split(Regex("[^a-z0-9]+")).firstOrNull() != primeira }, { it.nome })).take(8)
        pend = Pend.Escolha(ord, trocar, num, System.currentTimeMillis())
        return null to ("Achei mais de um contato. Responda só o número:\n" +
            ord.withIndex().joinToString("\n") { (i, ct) -> "${i + 1}. ${ct.nome}" })
    }

    private fun adicionar(c: Context, a: AcaoPessoas.AddTelefone): String {
        precisaContatos(c)?.let { return it }
        val (ct, msg) = escolher(c, a.nome, false, a.numero)
        if (ct == null) return msg ?: "Não achei o contato."
        return adicionarCom(c, ct, a.numero)
    }

    private fun adicionarCom(c: Context, ct: Ct, num: String): String {
        val raw = rawDe(c, ct.id) ?: return "Esse contato não aceita novos números por aqui. Use o app Contatos."
        pend = Pend.Add(raw, ct.nome, num, System.currentTimeMillis())
        return "Adicionar este número ao contato?\n• ${ct.nome}\n• ${PessoasComando.formatarNumero(num)}\n\nResponda sim ou não."
    }

    private fun trocar(c: Context, a: AcaoPessoas.TrocarTelefone): String {
        precisaContatos(c)?.let { return it }
        val (ct, msg) = escolher(c, a.nome, true, a.numero)
        if (ct == null) return msg ?: "Não achei o contato."
        return trocarCom(c, ct, a.numero)
    }

    private fun trocarCom(c: Context, ct: Ct, num: String): String {
        val tels = telefones(c, ct.id)
        if (tels.isEmpty()) return "${ct.nome} não tem número salvo. Diga: adiciona o telefone do ${ct.nome} ${PessoasComando.formatarNumero(num)}."
        if (tels.size > 1) return "${ct.nome} tem mais de um número:\n" + tels.joinToString("\n") { "• " + it.second } + "\n\nPor segurança, troque pelo app Contatos. Ou adicione um novo: adiciona o telefone do ${ct.nome} ..."
        pend = Pend.Trocar(tels[0].first, ct.nome, tels[0].second, num, System.currentTimeMillis())
        return "Trocar o número?\n• ${ct.nome}\n• Antes: ${tels[0].second}\n• Depois: ${PessoasComando.formatarNumero(num)}\n\nResponda sim ou não."
    }

    private fun executar(c: Context, p: Pend): String {
        when (p) {
            is Pend.Novo -> {
                val ops = ArrayList<ContentProviderOperation>()
                ops += ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null).build()
                ops += ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE)
                    .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, p.nome).build()
                ops += ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE)
                    .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, p.num)
                    .withValue(ContactsContract.CommonDataKinds.Phone.TYPE, ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE).build()
                c.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
                return "Contato salvo: ${p.nome} – ${PessoasComando.formatarNumero(p.num)} ✅\n(Fica guardado no celular.)"
            }
            is Pend.Add -> {
                val v = ContentValues().apply {
                    put(ContactsContract.Data.RAW_CONTACT_ID, p.rawId)
                    put(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE)
                    put(ContactsContract.CommonDataKinds.Phone.NUMBER, p.num)
                    put(ContactsContract.CommonDataKinds.Phone.TYPE, ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE)
                }
                val u = c.contentResolver.insert(ContactsContract.Data.CONTENT_URI, v)
                return if (u != null) "Número adicionado a ${p.nome} ✅" else "Não consegui adicionar. Use o app Contatos."
            }
            is Pend.Trocar -> {
                val v = ContentValues().apply { put(ContactsContract.CommonDataKinds.Phone.NUMBER, p.num) }
                val l = c.contentResolver.update(
                    ContactsContract.Data.CONTENT_URI, v,
                    ContactsContract.Data._ID + "=?", arrayOf(p.dataId.toString())
                )
                return if (l > 0) "Número de ${p.nome} trocado ✅" else "Não consegui trocar. Use o app Contatos."
            }
            is Pend.Escolha -> return "Responda o número do contato."
        }
        return "Pronto."
    }

    // ---------------- ligações ----------------

    private fun nomeDe(c: Context, numero: String): String? {
        if (!tem(c, P_RC) || numero.isBlank()) return null
        return try {
            c.contentResolver.query(
                Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(numero)),
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null
            )?.use { k -> if (k.moveToFirst()) k.getString(0) else null }
        } catch (e: Exception) { null }
    }

    private fun quando(ms: Long): String {
        val d = java.time.LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), ZONA)
        return if (d.toLocalDate() == LocalDate.now()) "%02d:%02d".format(d.hour, d.minute)
        else "%02d/%02d %02d:%02d".format(d.dayOfMonth, d.monthValue, d.hour, d.minute)
    }

    private fun chamadas(c: Context, a: AcaoPessoas.Chamadas): String {
        if (!tem(c, P_CL)) return pedir(c, P_CL, P_RC, motivo = "ver o registro de ligações")
        val desde = a.desde?.atStartOfDay(ZONA)?.toInstant()?.toEpochMilli() ?: 0L
        val tipos = when (a.modo) { "PERDIDAS" -> setOf(3); "QUEM" -> setOf(1, 3, 5); else -> setOf(1, 2, 3, 5) }
        val linhas = mutableListOf<String>()
        var total = 0
        c.contentResolver.query(
            CallLog.Calls.CONTENT_URI,
            arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.TYPE, CallLog.Calls.DATE),
            CallLog.Calls.DATE + ">=?", arrayOf(desde.toString()), CallLog.Calls.DATE + " DESC"
        )?.use { k ->
            while (k.moveToNext() && total < 40) {
                val tp = k.getInt(2)
                if (tp !in tipos) continue
                total++
                if (linhas.size >= 12) continue
                val num = k.getString(0) ?: ""
                val nome = k.getString(1)?.takeIf { it.isNotBlank() } ?: nomeDe(c, num)
                val quem = nome ?: if (num.isBlank()) "número oculto" else PessoasComando.formatarNumero(num.filter { it.isDigit() }.takeLast(11))
                val rot = when (tp) { 1 -> "recebida"; 2 -> "feita"; 3 -> "perdida"; 5 -> "recusada"; else -> "" }
                linhas += "• ${quando(k.getLong(3))} – $quem ($rot)"
            }
        }
        val titulo = when (a.modo) { "PERDIDAS" -> "Ligações perdidas"; "QUEM" -> "Quem ligou"; else -> "Ligações" } + " ${a.rotulo}"
        if (linhas.isEmpty()) return "Nenhuma ligação encontrada ($titulo)."
        return "$titulo:\n" + linhas.joinToString("\n") + (if (total > linhas.size) "\n(e mais ${total - linhas.size})" else "")
    }

    // ---------------- SMS (só leitura, esconde banco/códigos) ----------------

    private val SENSIVEL = Regex("""codigo|senha|token|verifica|confirma[cç]|\bpix\b|banco|saldo|cartao|fatura|nubank|itau|bradesco|santander|caixa|inter\b|sicoob|sicredi|c6|picpay|mercado pago|seguranca|otp|\b\d{4,8}\b""", RegexOption.IGNORE_CASE)

    private fun sms(c: Context, a: AcaoPessoas.Sms): String {
        if (!tem(c, P_SMS)) return pedir(c, P_SMS, P_RC, motivo = "ler seus SMS")
        val desde = a.desde?.atStartOfDay(ZONA)?.toInstant()?.toEpochMilli() ?: 0L
        val linhas = mutableListOf<String>()
        var ocultas = 0
        var lidas = 0
        c.contentResolver.query(
            Uri.parse("content://sms/inbox"), arrayOf("address", "body", "date"),
            "date>=?", arrayOf(desde.toString()), "date DESC"
        )?.use { k ->
            while (k.moveToNext() && lidas < 60 && linhas.size < 8) {
                lidas++
                val end = k.getString(0) ?: ""
                val corpo = (k.getString(1) ?: "").replace(Regex("\\s+"), " ").trim()
                val seg = AgendaEdicao.norm(corpo)
                if (SENSIVEL.containsMatchIn(seg) || end.filter { it.isDigit() }.length in 3..6) { ocultas++; continue }
                val quem = nomeDe(c, end) ?: end
                val txt = if (corpo.length > 120) corpo.take(117) + "..." else corpo
                linhas += "• ${quando(k.getLong(2))} – $quem: $txt"
            }
        }
        val extra = if (ocultas > 0) "\n\n($ocultas mensagem(ns) de banco/código ficaram escondidas por segurança.)" else ""
        if (linhas.isEmpty()) return "Nenhum SMS comum encontrado (${a.rotulo}).$extra"
        return "SMS ${a.rotulo}:\n" + linhas.joinToString("\n") + extra
    }
}

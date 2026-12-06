package com.druk.lmplayground.consorcio

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.CalendarContract
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Tela transparente só para pedir a permissão da agenda. */
class PedirAgendaActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pedir = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { finish() }
        pedir.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))
    }
}

/** Ver, apagar e remarcar compromissos da agenda do celular. Sempre pergunta antes de mexer. */
object AgendaEdicaoAndroid {

    private data class Ev(
        val id: Long, val titulo: String, val ini: Long, val fim: Long, val diaTodo: Boolean,
        val repete: Boolean, val editavel: Boolean, val tz: String?,
    )

    private sealed class Pend {
        abstract val desde: Long
        data class Escolher(val lista: List<Ev>, val apagar: Boolean, val destino: String, override val desde: Long) : Pend()
        data class ConfApagar(val ev: Ev, override val desde: Long) : Pend()
        data class ConfRemarcar(val ev: Ev, val novoIni: Long, val novoFim: Long, override val desde: Long) : Pend()
    }

    private var pend: Pend? = null
    private const val VALIDADE = 5 * 60 * 1000L
    private val ZONA: ZoneId get() = ZoneId.systemDefault()

    private fun tem(c: Context, p: String) = ContextCompat.checkSelfPermission(c, p) == PackageManager.PERMISSION_GRANTED
    private fun temTudo(c: Context) = tem(c, Manifest.permission.READ_CALENDAR) && tem(c, Manifest.permission.WRITE_CALENDAR)

    private fun ms(d: LocalDateTime) = d.atZone(ZONA).toInstant().toEpochMilli()
    private fun dt(ms: Long) = LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), ZONA)

    private fun linha(e: Ev): String {
        val ini = dt(e.ini)
        val quando = if (e.diaTodo) AgendaEdicao.fmt(LocalDateTime.ofInstant(Instant.ofEpochMilli(e.ini), java.time.ZoneOffset.UTC).toLocalDate()) + " (dia todo)"
        else AgendaEdicao.fmt(ini.toLocalDate()) + " %02d:%02d".format(ini.hour, ini.minute)
        val tit = if (e.titulo.length > 70) e.titulo.take(67) + "..." else e.titulo
        return "$quando – $tit"
    }

    private fun buscar(c: Context, de: Long, ate: Long): List<Ev> {
        val saida = mutableListOf<Ev>()
        val b = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(b, de); ContentUris.appendId(b, ate)
        val cur = try {
            c.contentResolver.query(
                b.build(),
                arrayOf(CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN,
                    CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY),
                null, null, CalendarContract.Instances.BEGIN + " ASC"
            )
        } catch (e: Exception) { null } ?: return saida
        val brutos = mutableListOf<LongArray>(); val titulos = mutableListOf<String>()
        cur.use {
            while (it.moveToNext()) {
                brutos += longArrayOf(it.getLong(0), it.getLong(2), it.getLong(3), it.getInt(4).toLong())
                titulos += it.getString(1) ?: "(sem título)"
            }
        }
        val info = HashMap<Long, Triple<Boolean, Boolean, String?>>()
        for ((i, r) in brutos.withIndex()) {
            val id = r[0]
            val x = info.getOrPut(id) {
                var repete = false; var edit = false; var tz: String? = null
                try {
                    c.contentResolver.query(
                        ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id),
                        arrayOf(CalendarContract.Events.RRULE, CalendarContract.Events.RDATE,
                            CalendarContract.Events.CALENDAR_ACCESS_LEVEL, CalendarContract.Events.EVENT_TIMEZONE),
                        null, null, null
                    )?.use { k ->
                        if (k.moveToFirst()) {
                            repete = !k.getString(0).isNullOrBlank() || !k.getString(1).isNullOrBlank()
                            edit = k.getInt(2) >= CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR
                            tz = k.getString(3)
                        }
                    }
                } catch (e: Exception) { }
                Triple(repete, edit, tz)
            }
            saida += Ev(id, titulos[i], r[1], r[2], r[3] == 1L, x.first, x.second, x.third)
        }
        return saida
    }

    private fun pedirPermissao(c: Context): String {
        try { c.startActivity(Intent(c, PedirAgendaActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { }
        return "Preciso da sua permissão para ver e mudar a agenda. Toque em Permitir e depois repita o pedido."
    }

    private fun sim(n: String) = Regex("""^(sim|s|pode|pode sim|confirmo|confirma|isso|isso mesmo|ok|claro|manda ver|apaga|apague|remarca|muda)$""").matches(n)
    private fun nao(n: String) = Regex("""^(nao|n|nao quero|cancela|cancelar|deixa|deixa quieto|esquece|melhor nao|para)$""").matches(n)

    fun tratar(c: Context, texto: String): String? {
        val n = AgendaEdicao.norm(texto).trimEnd('.', '!', '?').trim()
        var p = pend
        if (p != null && System.currentTimeMillis() - p.desde > VALIDADE) { p = null; pend = null }
        if (p != null) {
            val r = continuar(c, p, n)
            if (r != null) return r
            pend = null // mudou de assunto
        }
        val hoje = LocalDate.now()
        val acao = try { AgendaEdicao.interpretar(texto, hoje) } catch (e: Exception) { null } ?: return null
        if (!tem(c, Manifest.permission.READ_CALENDAR)) return pedirPermissao(c)
        return try {
            when (acao) {
                is AcaoAgendaEd.Listar -> listar(c, acao)
                is AcaoAgendaEd.Proximo -> proximo(c)
                is AcaoAgendaEd.Apagar -> { if (!temTudo(c)) pedirPermissao(c) else procurar(c, acao.busca, true, "") }
                is AcaoAgendaEd.Remarcar -> { if (!temTudo(c)) pedirPermissao(c) else procurar(c, acao.busca, false, acao.destino) }
            }
        } catch (e: Exception) { "Não consegui mexer na agenda agora. Tente de novo." }
    }

    private fun listar(c: Context, a: AcaoAgendaEd.Listar): String {
        val de = ms(a.de.atStartOfDay()); val ate = ms(a.ate.plusDays(1).atStartOfDay())
        val l = buscar(c, de, ate).filter { it.diaTodo || it.fim > System.currentTimeMillis() || a.de.isAfter(LocalDate.now()) }
        if (l.isEmpty()) return "Você não tem compromissos ${a.rotulo}. 🎉"
        return "Compromissos ${a.rotulo}:\n" + l.take(15).joinToString("\n") { "• " + linha(it) } +
            (if (l.size > 15) "\n(e mais ${l.size - 15})" else "")
    }

    private fun proximo(c: Context): String {
        val agora = System.currentTimeMillis()
        val e = buscar(c, agora, agora + 60L * 24 * 3600 * 1000).firstOrNull { !it.diaTodo || it.ini >= agora }
            ?: return "Não achei compromisso nos próximos 60 dias."
        return "Seu próximo compromisso:\n• " + linha(e)
    }

    private fun procurar(c: Context, busca: String, apagar: Boolean, destino: String): String {
        val agora = System.currentTimeMillis()
        val todos = buscar(c, agora - 3600_000L, agora + 90L * 24 * 3600 * 1000)
        val palavras = AgendaEdicao.palavrasBusca(busca)
        val achados = if (palavras.isEmpty()) todos.take(8)
        else todos.filter { e -> val t = AgendaEdicao.norm(e.titulo); palavras.all { it in t } }
        if (achados.isEmpty()) return "Não achei esse compromisso nos próximos 90 dias. Diga uma parte do título, por exemplo: apaga a reunião com o João."
        if (achados.size == 1 && palavras.isNotEmpty()) return preparar(c, achados[0], apagar, destino)
        pend = Pend.Escolher(achados.take(8), apagar, destino, agora)
        return "Qual deles? Responda só o número:\n" + achados.take(8).withIndex().joinToString("\n") { (i, e) -> "${i + 1}. " + linha(e) }
    }

    private fun preparar(c: Context, e: Ev, apagar: Boolean, destino: String): String {
        if (e.repete) return "\"${e.titulo}\" é um compromisso que se repete. Por segurança, mude ou apague ele direto no app Agenda."
        if (!e.editavel) return "\"${e.titulo}\" está numa agenda só de leitura (não dá para mudar por aqui)."
        val agora = System.currentTimeMillis()
        if (apagar) {
            pend = Pend.ConfApagar(e, agora)
            return "Apagar este compromisso?\n• " + linha(e) + "\n\nResponda sim ou não."
        }
        if (e.diaTodo) return "\"${e.titulo}\" é de dia inteiro; mude direto no app Agenda."
        val novo = AgendaEdicao.novoInicio(destino, dt(e.ini), LocalDate.now())
            ?: return "Não entendi o novo horário. Diga, por exemplo: muda a reunião para 15h, ou para amanhã às 10."
        val ini = ms(novo); val dur = (e.fim - e.ini).coerceAtLeast(15 * 60_000L)
        pend = Pend.ConfRemarcar(e, ini, ini + dur, agora)
        return "Remarcar?\n• Antes: " + linha(e) + "\n• Depois: " + AgendaEdicao.fmt(novo.toLocalDate()) +
            " %02d:%02d".format(novo.hour, novo.minute) + " – " + e.titulo + "\n\nResponda sim ou não."
    }

    private fun continuar(c: Context, p: Pend, n: String): String? {
        when (p) {
            is Pend.Escolher -> {
                val k = Regex("""^(?:o |a |numero |n )?(\d{1,2})$""").matchEntire(n)?.groupValues?.get(1)?.toInt()
                if (nao(n)) { pend = null; return "Ok, deixei como está." }
                if (k == null || k < 1 || k > p.lista.size) return null
                pend = null
                return preparar(c, p.lista[k - 1], p.apagar, p.destino)
            }
            is Pend.ConfApagar -> {
                if (nao(n)) { pend = null; return "Ok, não apaguei nada." }
                if (!sim(n)) return null
                pend = null
                val linhas = c.contentResolver.delete(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, p.ev.id), null, null)
                return if (linhas > 0) "Apaguei: ${p.ev.titulo}. ✅" else "Não consegui apagar. Tente pelo app Agenda."
            }
            is Pend.ConfRemarcar -> {
                if (nao(n)) { pend = null; return "Ok, mantive o horário antigo." }
                if (!sim(n)) return null
                pend = null
                val v = ContentValues().apply {
                    put(CalendarContract.Events.DTSTART, p.novoIni)
                    put(CalendarContract.Events.DTEND, p.novoFim)
                }
                val linhas = c.contentResolver.update(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, p.ev.id), v, null, null)
                val d = dt(p.novoIni)
                return if (linhas > 0) "Remarcado para " + AgendaEdicao.fmt(d.toLocalDate()) + " %02d:%02d".format(d.hour, d.minute) + ". ✅\n(Se tinha lembrete do Horus nesse compromisso, crie de novo.)"
                else "Não consegui remarcar. Tente pelo app Agenda."
            }
        }
        return null
    }
}

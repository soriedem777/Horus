package com.druk.lmplayground.consorcio

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.CalendarContract
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.time.ZoneId

/** Lembretes guardados no próprio aparelho (nada sai do celular). */
object Lembretes {
    private const val PREFS = "lembretes_horus"
    private const val CHAVE = "itens"
    const val CANAL = "horus_lembretes"
    const val ACAO = "com.druk.lmplayground.LEMBRETE"

    data class Item(val id: Int, val quando: Long, val titulo: String, val msg: String)

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun limpa(s: String) = s.replace("|", "/").replace("\n", " ")

    fun listar(c: Context): List<Item> =
        (prefs(c).getStringSet(CHAVE, emptySet()) ?: emptySet()).mapNotNull { linha ->
            val p = linha.split("|", limit = 4)
            if (p.size < 4) null else runCatching { Item(p[0].toInt(), p[1].toLong(), p[2], p[3]) }.getOrNull()
        }

    private fun gravar(c: Context, itens: List<Item>) {
        val set = itens.map { "${it.id}|${it.quando}|${limpa(it.titulo)}|${limpa(it.msg)}" }.toSet()
        prefs(c).edit().putStringSet(CHAVE, set).apply()
    }

    fun exatoPermitido(c: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        return am.canScheduleExactAlarms()
    }

    private fun pendente(c: Context, item: Item): PendingIntent {
        val i = Intent(c, LembreteReceiver::class.java).apply {
            action = ACAO
            putExtra("id", item.id)
            putExtra("titulo", item.titulo)
            putExtra("msg", item.msg)
        }
        return PendingIntent.getBroadcast(
            c, item.id, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun armar(c: Context, item: Item) {
        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = pendente(c, item)
        try {
            if (exatoPermitido(c)) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, item.quando, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, item.quando, pi)
            }
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, item.quando, pi)
        }
    }

    fun agendar(c: Context, quando: Long, titulo: String, msg: String) {
        val id = ((quando / 60000L) * 31L + titulo.hashCode()).toInt()
        val item = Item(id, quando, titulo, msg)
        gravar(c, listar(c).filter { it.id != id } + item)
        armar(c, item)
    }

    fun remover(c: Context, id: Int) {
        gravar(c, listar(c).filter { it.id != id })
    }

    /** Depois de reiniciar o celular, os alarmes somem; isto recoloca os que ainda valem. */
    fun rearmarTodos(c: Context) {
        val agora = System.currentTimeMillis()
        val validos = listar(c).filter { it.quando > agora }
        gravar(c, validos)
        validos.forEach { armar(c, it) }
    }
}

/** Mostra o pop-up (notificação) na hora marcada, mesmo com o app fechado. */
class LembreteReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra("id", 0)
        val titulo = intent.getStringExtra("titulo") ?: "Lembrete"
        val msg = intent.getStringExtra("msg") ?: ""
        Lembretes.remover(context, id)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val canal = NotificationChannel(Lembretes.CANAL, "Lembretes do Horus", NotificationManager.IMPORTANCE_HIGH)
            canal.description = "Avisos dos compromissos que você pediu"
            nm.createNotificationChannel(canal)
        }
        val abrir = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val toque = abrir?.let {
            PendingIntent.getActivity(context, id, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        val n = NotificationCompat.Builder(context, Lembretes.CANAL)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(titulo)
            .setContentText(msg)
            .setStyle(NotificationCompat.BigTextStyle().bigText(msg))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setAutoCancel(true)
            .setContentIntent(toque)
            .build()
        nm.notify(id, n)
    }
}

class ReiniciouReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) Lembretes.rearmarTodos(context)
    }
}

/** Grava na agenda do celular (que o Google sincroniza sozinho). */
object AgendaCelular {
    fun temPermissao(c: Context): Boolean =
        ContextCompat.checkSelfPermission(c, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(c, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    private fun acharAgenda(c: Context): Long? {
        val proj = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.IS_PRIMARY,
            CalendarContract.Calendars.ACCOUNT_TYPE,
        )
        val filtro = "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ${CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR} " +
            "AND ${CalendarContract.Calendars.VISIBLE} = 1"
        var melhor: Long? = null
        val cur = c.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, proj, filtro, null, null)
        if (cur != null) {
            try {
                var nota = -1
                while (cur.moveToNext()) {
                    val n = (if (cur.getInt(1) == 1) 2 else 0) + (if (cur.getString(2) == "com.google") 1 else 0)
                    if (n > nota) {
                        nota = n
                        melhor = cur.getLong(0)
                    }
                }
            } finally {
                cur.close()
            }
        }
        return melhor
    }

    fun gravar(c: Context, comp: Compromisso): Boolean {
        if (!temPermissao(c)) return false
        val calId = try { acharAgenda(c) } catch (e: Exception) { null }
        if (calId == null) return false
        return try {
            val zona = ZoneId.systemDefault()
            val ini = comp.inicio.atZone(zona).toInstant().toEpochMilli()
            val v = ContentValues().apply {
                put(CalendarContract.Events.CALENDAR_ID, calId)
                put(CalendarContract.Events.TITLE, comp.titulo)
                put(CalendarContract.Events.DTSTART, ini)
                put(CalendarContract.Events.DTEND, ini + 3_600_000L)
                put(CalendarContract.Events.EVENT_TIMEZONE, zona.id)
            }
            c.contentResolver.insert(CalendarContract.Events.CONTENT_URI, v) != null
        } catch (e: Exception) {
            false
        }
    }
}

object AgendaLocal {
    /** Salva o compromisso na agenda do celular e agenda os pop-ups. Devolve o texto para o usuário. */
    fun salvar(c: Context, comp: Compromisso, avisos: List<Int>): String {
        val naAgenda = AgendaCelular.gravar(c, comp)
        val zona = ZoneId.systemDefault()
        val inicioMs = comp.inicio.atZone(zona).toInstant().toEpochMilli()
        val agora = System.currentTimeMillis()
        val hora = "%02d:%02d".format(comp.inicio.hour, comp.inicio.minute)
        val valem = mutableListOf<String>()
        val passaram = mutableListOf<String>()
        for (min in avisos) {
            val quando = inicioMs - min * 60_000L
            if (quando <= agora) {
                passaram += Avisos.rotulo(min)
            } else {
                val msg = if (min == 0) "${comp.titulo} – agora ($hora)" else "${comp.titulo} – ${Avisos.faltam(min)} (às $hora)"
                Lembretes.agendar(c, quando, "Horus: lembrete", msg)
                valem += Avisos.rotulo(min)
            }
        }
        val sb = StringBuilder()
        sb.append("Pronto. ").append(comp.titulo).append("\n").append(AgendaComando.descrever(comp))
        sb.append("\n\n")
        sb.append(if (naAgenda) "Salvo na agenda do celular." else "Não salvei na agenda do celular (sem permissão). Os avisos do Horus continuam valendo.")
        if (valem.isNotEmpty()) sb.append("\nVou avisar: ").append(valem.joinToString(", ")).append(".")
        if (passaram.isNotEmpty()) sb.append("\nJá passou da hora de: ").append(passaram.joinToString(", ")).append(".")
        if (avisos.isEmpty()) sb.append("\nSem aviso.")
        if (valem.isNotEmpty() && !Lembretes.exatoPermitido(c)) {
            sb.append("\nPara avisar no minuto exato, permita \"Alarmes e lembretes\" ao Horus nas configurações do Android. Sem isso, o aviso pode atrasar alguns minutos.")
        }
        return sb.toString()
    }
}

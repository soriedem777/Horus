package com.druk.lmplayground.consorcio

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.ZoneId

/** Dispara a rotina na hora marcada. */
class RotinaReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra("id", -1)
        if (id < 0) return
        val pr = goAsync()
        Thread {
            try { RotinasAndroid.disparar(context.applicationContext, id) } catch (e: Exception) { }
            finally { pr.finish() }
        }.start()
    }
}

/** Depois de reiniciar o celular ou atualizar o app, programa as rotinas de novo. */
class RotinaBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val a = intent.action
        if (a != Intent.ACTION_BOOT_COMPLETED && a != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pr = goAsync()
        Thread {
            try { RotinasAndroid.reagendarTodas(context.applicationContext) } catch (e: Exception) { }
            finally { pr.finish() }
        }.start()
    }
}

/** Rotinas repetidas e resumo diário automático (notificação). Tudo local, sem internet obrigatória. */
object RotinasAndroid {

    private const val PREFS = "horus_rotinas"
    private const val CANAL = "horus_rotinas"
    private const val ACAO = "com.druk.lmplayground.ROTINA"
    private val ZONA: ZoneId get() = ZoneId.systemDefault()

    data class Rotina(val id: Int, val tipo: String, val dias: Int, val h: Int, val m: Int, val texto: String)

    private fun carregar(c: Context): MutableList<Rotina> {
        val s = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("lista", "[]") ?: "[]"
        val l = mutableListOf<Rotina>()
        try {
            val a = JSONArray(s)
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                l += Rotina(o.getInt("id"), o.getString("tipo"), o.getInt("dias"), o.getInt("h"), o.getInt("m"), o.optString("texto", ""))
            }
        } catch (e: Exception) { }
        return l
    }

    private fun salvar(c: Context, l: List<Rotina>) {
        val a = JSONArray()
        for (r in l) a.put(JSONObject().put("id", r.id).put("tipo", r.tipo).put("dias", r.dias).put("h", r.h).put("m", r.m).put("texto", r.texto))
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("lista", a.toString()).apply()
    }

    private fun proximo(r: Rotina, agora: LocalDateTime): LocalDateTime? {
        for (d in 0..7) {
            val dia = agora.toLocalDate().plusDays(d.toLong())
            if (r.dias and (1 shl (dia.dayOfWeek.value - 1)) == 0) continue
            val t = dia.atTime(r.h, r.m)
            if (t.isAfter(agora)) return t
        }
        return null
    }

    private fun pi(c: Context, id: Int): PendingIntent =
        PendingIntent.getBroadcast(
            c, 710000 + id,
            Intent(c, RotinaReceiver::class.java).setAction(ACAO).putExtra("id", id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun agendar(c: Context, r: Rotina) {
        val quando = proximo(r, LocalDateTime.now())?.atZone(ZONA)?.toInstant()?.toEpochMilli() ?: return
        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val p = pi(c, r.id)
        try {
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms())
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, quando, p)
            else am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, quando, p)
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, quando, p)
        }
    }

    private fun cancelar(c: Context, id: Int) {
        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val p = pi(c, id)
        am.cancel(p)
        p.cancel()
    }

    fun reagendarTodas(c: Context) { for (r in carregar(c)) agendar(c, r) }

    private fun temNotificacao(c: Context) =
        Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun disparar(c: Context, id: Int) {
        val r = carregar(c).firstOrNull { it.id == id } ?: return
        agendar(c, r) // já deixa a próxima marcada
        if (!temNotificacao(c)) return
        val corpo = if (r.tipo == "RESUMO") {
            try { RoteadorHorus.bomDia(c) } catch (e: Exception) { "Bom dia! Abra o Horus para ver seu dia." }
        } else r.texto
        val titulo = if (r.tipo == "RESUMO") "Horus – resumo do dia" else "Horus – lembrete"
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CANAL) == null)
            nm.createNotificationChannel(NotificationChannel(CANAL, "Rotinas do Horus", NotificationManager.IMPORTANCE_HIGH))
        val abrir = c.packageManager.getLaunchIntentForPackage(c.packageName)
        val toque = if (abrir != null) PendingIntent.getActivity(c, 0, abrir, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE) else null
        val n = NotificationCompat.Builder(c, CANAL)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(titulo)
            .setContentText(corpo.lineSequence().firstOrNull() ?: corpo)
            .setStyle(NotificationCompat.BigTextStyle().bigText(corpo))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .apply { if (toque != null) setContentIntent(toque) }
            .build()
        nm.notify(8000 + id, n)
    }

    private fun hora(h: Int, m: Int) = "%02d:%02d".format(h, m)

    private fun avisoPermissao(c: Context): String {
        if (temNotificacao(c)) return ""
        try {
            c.startActivity(Intent(c, PedirLeituraActivity::class.java)
                .putExtra("perms", arrayOf(Manifest.permission.POST_NOTIFICATIONS)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) { }
        return "\n\nPara eu poder avisar, toque em Permitir nas notificações."
    }

    fun tratar(c: Context, texto: String): String? {
        val a = try { RotinaComando.interpretar(texto) } catch (e: Exception) { null } ?: return null
        val l = carregar(c)
        return when (a) {
            is AcaoRotina.FaltaHora -> "Que horas? Exemplo: toda segunda às 8h me lembra de cobrar os clientes."
            is AcaoRotina.Criar -> {
                val id = (l.maxOfOrNull { it.id } ?: 0) + 1
                val r = Rotina(id, "LEMBRAR", a.dias, a.h, a.m, a.texto)
                l += r; salvar(c, l); agendar(c, r)
                "Rotina $id criada ✅\n• ${RotinaComando.nomeDias(a.dias)} às ${hora(a.h, a.m)}\n• ${a.texto}" + avisoPermissao(c)
            }
            is AcaoRotina.Resumo -> {
                val antigas = l.filter { it.tipo == "RESUMO" }
                for (r in antigas) cancelar(c, r.id)
                l.removeAll(antigas)
                if (!a.ligar) {
                    salvar(c, l)
                    if (antigas.isEmpty()) "Você não tinha resumo diário ligado." else "Resumo diário desligado."
                } else {
                    val id = (l.maxOfOrNull { it.id } ?: 0) + 1
                    val r = Rotina(id, "RESUMO", a.dias, a.h, a.m, "")
                    l += r; salvar(c, l); agendar(c, r)
                    "Resumo diário ligado ✅\n• ${RotinaComando.nomeDias(a.dias)} às ${hora(a.h, a.m)}\n(clima, agenda e tarefas do dia, por notificação)" + avisoPermissao(c)
                }
            }
            is AcaoRotina.Listar ->
                if (l.isEmpty()) "Você ainda não tem rotinas. Exemplo: toda segunda às 8h me lembra de cobrar os clientes."
                else "Suas rotinas:\n" + l.joinToString("\n") {
                    "${it.id}. ${RotinaComando.nomeDias(it.dias)} às ${hora(it.h, it.m)} – " + (if (it.tipo == "RESUMO") "resumo do dia" else it.texto)
                }
            is AcaoRotina.Apagar -> {
                val r = l.firstOrNull { it.id == a.id }
                if (r == null) "Não achei a rotina ${a.id}. Diga \"minhas rotinas\" para ver os números."
                else { cancelar(c, r.id); l.remove(r); salvar(c, l); "Rotina ${a.id} apagada." }
            }
        }
    }
}

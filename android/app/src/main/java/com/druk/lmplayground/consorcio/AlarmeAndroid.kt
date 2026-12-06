package com.druk.lmplayground.consorcio

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.AlarmClock
import java.text.Normalizer

/** Põe alarme e timer no relógio do celular e abre aplicativos. */
object AlarmeAndroid {

    private fun norm(s: String) =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    private val APELIDOS = mapOf(
        "zap" to listOf("whatsapp"), "zapzap" to listOf("whatsapp"), "whats" to listOf("whatsapp"),
        "mapa" to listOf("maps", "mapas"), "mapas" to listOf("maps", "mapas"),
        "navegador" to listOf("chrome", "navegador", "internet"), "internet" to listOf("chrome", "internet", "navegador"),
        "galeria" to listOf("galeria", "fotos"), "fotos" to listOf("fotos", "galeria"),
        "relogio" to listOf("relogio", "clock"), "telefone" to listOf("telefone", "phone", "discador"),
        "ajustes" to listOf("configuracoes", "ajustes", "settings"), "configuracoes" to listOf("configuracoes", "settings"),
        "agenda" to listOf("calendar", "agenda"), "calendario" to listOf("calendar", "calendario", "agenda"),
        "loja" to listOf("play store", "loja"), "play store" to listOf("play store"),
    )

    fun executar(c: Context, acao: AcaoRelogio): String? {
        val ctx = c.applicationContext
        return when (acao) {
            is AcaoRelogio.Alarme -> try {
                val i = Intent(AlarmClock.ACTION_SET_ALARM)
                    .putExtra(AlarmClock.EXTRA_HOUR, acao.hora)
                    .putExtra(AlarmClock.EXTRA_MINUTES, acao.minuto)
                    .putExtra(AlarmClock.EXTRA_MESSAGE, acao.rotulo)
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(i)
                "Pronto. Alarme marcado para %02d:%02d no relógio do celular. Confira no app Relógio.".format(acao.hora, acao.minuto)
            } catch (e: Exception) {
                "Não consegui marcar o alarme (este celular não aceitou o pedido). Tente pelo app Relógio."
            }
            is AcaoRelogio.Timer -> try {
                val i = Intent(AlarmClock.ACTION_SET_TIMER)
                    .putExtra(AlarmClock.EXTRA_LENGTH, acao.segundos)
                    .putExtra(AlarmClock.EXTRA_MESSAGE, acao.rotulo)
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(i)
                "Pronto. Timer de ${formatar(acao.segundos)} iniciado no relógio do celular."
            } catch (e: Exception) {
                "Não consegui iniciar o timer (este celular não aceitou o pedido). Tente pelo app Relógio."
            }
            is AcaoRelogio.AbrirApp -> abrirApp(ctx, acao.nome)
        }
    }

    private fun formatar(seg: Int): String {
        val h = seg / 3600; val m = (seg % 3600) / 60; val s = seg % 60
        val p = mutableListOf<String>()
        if (h > 0) p += "$h h"
        if (m > 0) p += "$m min"
        if (s > 0) p += "$s s"
        return p.joinToString(" ")
    }

    /** Devolve null se não achou o app (aí o pedido segue para a IA). */
    private fun abrirApp(c: Context, pedido: String): String? {
        val pm = c.packageManager
        val lancador = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = try { pm.queryIntentActivities(lancador, 0) } catch (e: Exception) { emptyList() }
        if (apps.isEmpty()) return null
        val p = norm(pedido).trim()
        val nomes = (APELIDOS[p] ?: listOf(p)).map { norm(it) }
        val rotulos = apps.map { Triple(norm(it.loadLabel(pm).toString()), it.loadLabel(pm).toString(), it.activityInfo.packageName) }
        var achados = rotulos.filter { r -> nomes.any { r.first == it } }
        if (achados.isEmpty()) achados = rotulos.filter { r -> nomes.any { r.first.startsWith(it) } }
        if (achados.isEmpty()) achados = rotulos.filter { r -> nomes.any { r.first.contains(it) } }
        val unicos = achados.distinctBy { it.third }
        if (unicos.isEmpty()) return null
        if (unicos.size > 1) {
            return "Achei mais de um app parecido:\n" + unicos.take(6).joinToString("\n") { "• ${it.second}" } +
                "\n\nDiga o nome completo, por exemplo: abre o ${unicos.first().second}."
        }
        val alvo = unicos.first()
        val i = pm.getLaunchIntentForPackage(alvo.third) ?: return null
        return try {
            c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Abrindo ${alvo.second}."
        } catch (e: Exception) {
            "Não consegui abrir ${alvo.second}."
        }
    }
}

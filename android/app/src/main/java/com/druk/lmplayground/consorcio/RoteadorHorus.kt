package com.druk.lmplayground.consorcio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Decide, ANTES de chamar a IA, se o pedido é de consórcio, de agenda/lembrete
 * ou o "Horus, acordei". Se for, responde na hora com os motores exatos.
 * Se não for, devolve null e o chat segue normal com o modelo.
 */
object RoteadorHorus {

    private const val PREFS = "horus_auto"
    private const val CIDADE = "Uberlândia"
    private const val LAT = "-18.9186"
    private const val LON = "-48.2772"
    private const val VALIDADE_PENDENTE_MS = 10 * 60 * 1000L

    private var pendente: Compromisso? = null
    private var pendenteDesde = 0L

    private val PALAVRAS_CONSORCIO = Regex(
        """carta|credito|grupo|lance|embutid|consorcio|na mao|em maos|parcela|prazo|simul|contempla"""
    )

    // ---- último modelo escolhido ----
    fun guardarModelo(c: Context, arquivo: String) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("ultimo_modelo", arquivo).apply()
    }

    fun ultimoModelo(c: Context): String? =
        if (c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("carregar_sozinho", true))
            c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("ultimo_modelo", null)
        else null

    // ---- roteador ----
    suspend fun tratar(c: Context, texto: String): String? {
        val t = texto.trim()
        if (t.isEmpty()) return null

        // "Para tudo" / "cancela" vêm antes de qualquer outra coisa (como o Esc duas vezes do Freefall).
        if (PararTudo.ehPararTudo(t)) return PararTudo.executar(c.applicationContext)
        if (AcaoAdiada.temPendente() && PararTudo.ehCancelar(t)) {
            val d = AcaoAdiada.cancelar(c.applicationContext)
            return if (d != null) "Cancelado. Não fiz: $d." else "Não tinha nada para cancelar."
        }

        // "Hórus, cria uma imagem de..." abre a tela de imagem.
        com.druk.lmplayground.imagem.ImagemComando.tratar(t)?.let { return it }

        if (BomDia.ehAcordei(t)) return withContext(Dispatchers.IO) { bomDia(c) }

        val agEd = withContext(Dispatchers.IO) { try { AgendaEdicaoAndroid.tratar(c.applicationContext, t) } catch (e: Exception) { null } }
        if (agEd != null) return agEd

        val pessoas = withContext(Dispatchers.IO) { try { PessoasAndroid.tratar(c.applicationContext, t) } catch (e: Exception) { null } }
        if (pessoas != null) return pessoas

        val rotina = withContext(Dispatchers.IO) { try { RotinasAndroid.tratar(c.applicationContext, t) } catch (e: Exception) { null } }
        if (rotina != null) return rotina

        val rascunho = withContext(Dispatchers.IO) { try { RascunhoHorus.tratar(c.applicationContext, t) } catch (e: Exception) { null } }
        if (rascunho != null) return rascunho

        val email = withContext(Dispatchers.IO) { try { EmailAndroid.tratar(c.applicationContext, t) } catch (e: Exception) { null } }
        if (email != null) return email

        val mem = withContext(Dispatchers.IO) { MemoriaHorus.tratar(c.applicationContext, t) }
        if (mem != null) return mem

        val agt = try { AgentesHorus.tratar(c.applicationContext, t) } catch (e: Exception) { null }
        if (agt != null) return agt

        val tela = try { ControleTela.tratar(c.applicationContext, t) } catch (e: Exception) { null }
        if (tela != null) return tela

        val voz = try { VozHorus.tratar(c.applicationContext, t) } catch (e: Exception) { null }
        if (voz != null) return voz

        val contato = try { ContatoComando.interpretar(t) } catch (e: Exception) { null }
        if (contato != null) return withContext(Dispatchers.IO) { ContatoAndroid.executar(c, contato) }

        val relogio = try { AlarmeComando.interpretar(t) } catch (e: Exception) { null }
        if (relogio != null) {
            val r = withContext(Dispatchers.IO) { AlarmeAndroid.executar(c, relogio) }
            if (r != null) return r
        }

        val agora = LocalDateTime.now()
        var pend = pendente
        if (pend != null && System.currentTimeMillis() - pendenteDesde > VALIDADE_PENDENTE_MS) pend = null
        if (pend != null &&
            AgendaComando.interpretarAvisos(t) == null &&
            !AgendaComando.ehPedidoDeAgenda(t)
        ) pend = null // mudou de assunto: não prende o usuário na pergunta dos avisos
        pendente = pend

        val ag = try { AgendaAgente.tratar(t, agora, pend) } catch (e: Exception) { null }
        if (ag != null) {
            val criar = ag.criar
            if (criar != null) {
                pendente = null
                return withContext(Dispatchers.IO) {
                    try { AgendaLocal.salvar(c.applicationContext, criar.first, criar.second) }
                    catch (e: Exception) { "Não consegui salvar o compromisso agora. Tente de novo." }
                }
            }
            pendente = ag.pendente
            pendenteDesde = System.currentTimeMillis()
            return if (ag.opcoes.isNotEmpty())
                ag.texto + "\n\nResponda, por exemplo: " + ag.opcoes.joinToString(" / ")
            else ag.texto
        }

        val nota = withContext(Dispatchers.IO) { try { NotasHorus.tratar(c.applicationContext, t) } catch (e: Exception) { null } }
        if (nota != null) return nota

        val bib = withContext(Dispatchers.IO) { try { BibliotecaHorus.tratar(c.applicationContext, t) } catch (e: Exception) { null } }
        if (bib != null) return bib

        if (PALAVRAS_CONSORCIO.containsMatchIn(AgendaComando.normalizar(t))) {
            val p = try { ConsorcioComando.interpretar(t, ConsorcioGrupos.padrao) } catch (e: Exception) { null }
            if (p != null && (p.duvida != null || p.grupo != null || p.credito != null ||
                    p.codigoCarta != null || p.valorEmMaos != null || p.querLista || p.temLance)
            ) {
                return try { ConsorcioAgente.responder(t) } catch (e: Exception) { null }
            }
        }
        return null
    }

    // ---- "Horus, acordei" ----
    private fun nome(c: Context) =
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("nome_usuario", "Jefferson") ?: "Jefferson"

    fun bomDia(c: Context): String {
        val hora = LocalDateTime.now().hour
        var antiga = false
        var prev = buscarPrevisao(c)
        if (prev == null) {
            prev = previsaoSalva(c)
            antiga = prev != null
        }
        val temAgenda = ContextCompat.checkSelfPermission(c, Manifest.permission.READ_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED
        val eventos = mutableListOf<Pair<Long, EventoDia>>()
        if (temAgenda) lerAgenda(c)?.let { eventos += it }
        val hoje = LocalDate.now()
        val zona = ZoneId.systemDefault()
        val ini = hoje.atStartOfDay(zona).toInstant().toEpochMilli()
        val fim = hoje.plusDays(1).atStartOfDay(zona).toInstant().toEpochMilli()
        for (l in Lembretes.listar(c)) {
            if (l.quando in ini until fim && l.quando > System.currentTimeMillis()) {
                val dt = java.time.Instant.ofEpochMilli(l.quando).atZone(zona)
                eventos += l.quando to EventoDia("%02d:%02d".format(dt.hour, dt.minute), "Lembrete: " + l.msg)
            }
        }
        val lista = eventos.sortedBy { it.first }.map { it.second }.distinct()
        return BomDia.montar(nome(c), hora, CIDADE, prev, antiga, lista, temAgenda)
    }

    private fun lerAgenda(c: Context): List<Pair<Long, EventoDia>>? {
        val hoje = LocalDate.now()
        val zona = ZoneId.systemDefault()
        val ini = hoje.atStartOfDay(zona).toInstant().toEpochMilli()
        val fim = hoje.plusDays(1).atStartOfDay(zona).toInstant().toEpochMilli()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            android.content.ContentUris.appendId(it, ini)
            android.content.ContentUris.appendId(it, fim)
        }.build()
        val proj = arrayOf(
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.ALL_DAY,
        )
        val saida = mutableListOf<Pair<Long, EventoDia>>()
        return try {
            val cur = c.contentResolver.query(uri, proj, null, null, CalendarContract.Instances.BEGIN + " ASC")
            if (cur != null) {
                try {
                    while (cur.moveToNext()) {
                        val titulo = cur.getString(0) ?: "(sem título)"
                        val comeco = cur.getLong(1)
                        val diaTodo = cur.getInt(2) == 1
                        val dt = java.time.Instant.ofEpochMilli(comeco).atZone(zona)
                        val hora = if (diaTodo) "dia todo" else "%02d:%02d".format(dt.hour, dt.minute)
                        saida += comeco to EventoDia(hora, titulo)
                    }
                } finally {
                    cur.close()
                }
            }
            saida
        } catch (e: Exception) {
            null
        }
    }

    // ---- tempo (Open-Meteo, grátis, sem chave) ----
    private fun buscarPrevisao(c: Context): Previsao? {
        return try {
            val url = URL(
                "https://api.open-meteo.com/v1/forecast?latitude=$LAT&longitude=$LON" +
                    "&daily=weather_code,temperature_2m_max,temperature_2m_min," +
                    "precipitation_probability_max,wind_speed_10m_max" +
                    "&timezone=America%2FSao_Paulo&forecast_days=1"
            )
            val con = url.openConnection() as HttpURLConnection
            con.connectTimeout = 5000
            con.readTimeout = 5000
            try {
                if (con.responseCode != 200) return null
                val corpo = con.inputStream.bufferedReader().use { it.readText() }
                val p = lerJson(corpo) ?: return null
                c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString("previsao_json", corpo)
                    .putString("previsao_dia", LocalDate.now().toString())
                    .apply()
                p
            } finally {
                con.disconnect()
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun previsaoSalva(c: Context): Previsao? {
        val pr = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (pr.getString("previsao_dia", null) != LocalDate.now().toString()) return null
        return pr.getString("previsao_json", null)?.let { lerJson(it) }
    }

    private fun lerJson(corpo: String): Previsao? = try {
        val d = JSONObject(corpo).getJSONObject("daily")
        Previsao(
            max = Math.round(d.getJSONArray("temperature_2m_max").getDouble(0)).toInt(),
            min = Math.round(d.getJSONArray("temperature_2m_min").getDouble(0)).toInt(),
            chuva = d.getJSONArray("precipitation_probability_max").optInt(0, 0),
            vento = Math.round(d.getJSONArray("wind_speed_10m_max").getDouble(0)).toInt(),
            codigo = d.getJSONArray("weather_code").optInt(0, 0),
        )
    } catch (e: Exception) {
        null
    }
}

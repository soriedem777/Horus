package com.druk.lmplayground.consorcio

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context

/** Guarda a última resposta da IA para "manda isso no zap pro João" e "copia essa mensagem". */
object RascunhoHorus {

    @Volatile private var ultima: String? = null

    fun guardar(texto: String?) {
        if (!texto.isNullOrBlank()) ultima = texto
    }

    private fun limpo(s: String): String =
        s.trim().trim('"', '“', '”').trim()

    fun tratar(c: Context, texto: String): String? {
        val a = try { RascunhoComando.interpretar(texto) } catch (e: Exception) { null } ?: return null
        val msg = ultima?.let { limpo(it) }
        if (msg.isNullOrBlank())
            return "Ainda não tenho uma mensagem para usar. Peça primeiro, por exemplo: escreve uma mensagem para o grupo sobre a reunião de sexta."
        return when (a) {
            is AcaoRascunho.Copiar -> {
                val cm = c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Horus", msg))
                "Mensagem copiada ✅"
            }
            is AcaoRascunho.Enviar -> {
                val ac = when (a.canal) {
                    "sms" -> AcaoContato.Sms(a.alvo, msg)
                    "email" -> AcaoContato.Email(a.alvo, "", msg)
                    else -> AcaoContato.Zap(a.alvo, msg)
                }
                ContatoAndroid.executar(c, ac)
            }
        }
    }
}

package com.druk.lmplayground.consorcio

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.nio.charset.Charset
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import javax.net.ssl.SSLSocketFactory

data class EmailMsg(val de: String, val assunto: String, val data: ZonedDateTime?)

/** Cliente IMAP mínimo, SOMENTE LEITURA (usa EXAMINE e BODY.PEEK: não marca nada como lido, não apaga, não envia). */
class ImapCliente(private val host: String, private val porta: Int, private val ssl: Boolean = true) {
    private var sock: Socket? = null
    private var ent: InputStream? = null
    private var sai: OutputStream? = null
    private var n = 0

    class Falha(val msg: String) : Exception(msg)

    private fun lerBytes(k: Int): ByteArray {
        val b = ByteArray(k); var o = 0
        while (o < k) { val r = ent!!.read(b, o, k - o); if (r < 0) throw Falha("conexão encerrada"); o += r }
        return b
    }

    /** lê uma linha; se terminar em {N}, lê N bytes do literal e continua */
    private fun lerResposta(): String {
        val sb = StringBuilder()
        while (true) {
            val bo = ByteArrayOutputStream()
            while (true) {
                val c = ent!!.read()
                if (c < 0) throw Falha("conexão encerrada")
                if (c == '\n'.code) break
                if (c != '\r'.code) bo.write(c)
            }
            val linha = bo.toString("UTF-8")
            val m = Regex("""\{(\d+)\}$""").find(linha)
            if (m != null) {
                sb.append(linha.substring(0, m.range.first)).append("\n")
                sb.append(String(lerBytes(m.groupValues[1].toInt()), Charsets.UTF_8))
                continue
            }
            sb.append(linha)
            return sb.toString()
        }
    }

    fun conectar() {
        val s: Socket = if (ssl) SSLSocketFactory.getDefault().createSocket(host, porta) else Socket(host, porta)
        s.soTimeout = 20000
        sock = s; ent = s.getInputStream().buffered(); sai = s.getOutputStream()
        val ola = lerResposta()
        if (!ola.startsWith("* OK") && !ola.startsWith("* PREAUTH")) throw Falha("servidor não respondeu")
    }

    fun fechar() { try { sock?.close() } catch (e: Exception) { } }

    /** envia o comando e devolve as linhas até a resposta final (tag OK/NO/BAD) */
    fun cmd(texto: String, oculto: String = texto): List<String> {
        val tag = "h" + (++n)
        sai!!.write("$tag $texto\r\n".toByteArray(Charsets.UTF_8)); sai!!.flush()
        val l = mutableListOf<String>()
        while (true) {
            val r = lerResposta()
            if (r.startsWith("$tag ")) {
                val st = r.substring(tag.length + 1)
                if (!st.startsWith("OK")) throw Falha(if (texto.startsWith("LOGIN")) "login recusado" else "${oculto.substringBefore(' ')} recusado")
                return l
            }
            l += r
        }
    }

    private fun q(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    fun entrar(usuario: String, senha: String) { cmd("LOGIN ${q(usuario)} ${q(senha)}", "LOGIN") }

    /** não lidos da caixa de entrada (mais novos primeiro). No Gmail, só a aba Principal. */
    fun naoLidos(maximo: Int, gmail: Boolean): List<EmailMsg> {
        cmd("EXAMINE INBOX")
        var ids: List<Int>
        try {
            val busca = if (gmail) "SEARCH X-GM-RAW \"category:primary is:unread\"" else "SEARCH UNSEEN"
            ids = acharIds(cmd(busca))
        } catch (e: Falha) { ids = acharIds(cmd("SEARCH UNSEEN")) }
        val ult = ids.sortedDescending().take(maximo)
        val out = mutableListOf<EmailMsg>()
        for (id in ult) {
            val r = cmd("FETCH $id (BODY.PEEK[HEADER.FIELDS (FROM SUBJECT DATE)])")
            val cab = r.joinToString("\n")
            out += EmailParse.cabecalho(cab)
        }
        try { cmd("LOGOUT") } catch (e: Exception) { }
        return out
    }

    private fun acharIds(l: List<String>): List<Int> =
        l.filter { it.startsWith("* SEARCH") }.flatMap { it.removePrefix("* SEARCH").trim().split(" ") }.mapNotNull { it.toIntOrNull() }
}

/** Interpretação de cabeçalhos (pura, testável). */
object EmailParse {
    private val ENC = Regex("""=\?([^?\s]+)\?([bBqQ])\?([^?]*)\?=""")

    fun decodificar(s0: String): String {
        val s = s0.replace(Regex("""(\?=)\s+(=\?)"""), "$1$2")
        return ENC.replace(s) { m ->
            try {
                val cs = try { Charset.forName(m.groupValues[1]) } catch (e: Exception) { Charsets.UTF_8 }
                val bytes: ByteArray = if (m.groupValues[2].equals("B", true)) {
                    java.util.Base64.getMimeDecoder().decode(m.groupValues[3])
                } else {
                    val t = m.groupValues[3].replace('_', ' ')
                    val bo = ByteArrayOutputStream(); var i = 0
                    while (i < t.length) {
                        if (t[i] == '=' && i + 2 < t.length) {
                            bo.write(t.substring(i + 1, i + 3).toInt(16)); i += 3
                        } else { bo.write(t[i].code); i++ }
                    }
                    bo.toByteArray()
                }
                String(bytes, cs)
            } catch (e: Exception) { m.value }
        }
    }

    /** "Myla Barros <x@y.com>" -> "Myla Barros"; sem nome -> o endereço */
    fun nomeDe(de: String): String {
        val d = decodificar(de).trim()
        val m = Regex("""^\s*"?(.*?)"?\s*<([^>]*)>\s*$""").find(d)
        if (m != null) { val nome = m.groupValues[1].trim(); return if (nome.isNotEmpty()) nome else m.groupValues[2] }
        return d
    }

    fun cabecalho(bruto: String): EmailMsg {
        val desdobrado = bruto.replace(Regex("""\r?\n[ \t]+"""), " ")
        fun campo(nome: String): String {
            val m = Regex("""(?im)^$nome:\s*(.*)$""").find(desdobrado) ?: return ""
            return m.groupValues[1].trim()
        }
        val de = nomeDe(campo("From"))
        val assunto = decodificar(campo("Subject")).ifEmpty { "(sem assunto)" }
        val d = campo("Date").replace(Regex("""\s*\(.*\)\s*$"""), "").trim()
        val data = try { ZonedDateTime.parse(d, DateTimeFormatter.RFC_1123_DATE_TIME).withZoneSameInstant(ZoneId.systemDefault()) } catch (e: Exception) { null }
        return EmailMsg(de.take(60), assunto.take(100), data)
    }

    fun deHoje(m: EmailMsg, hoje: LocalDate) = m.data?.toLocalDate() == hoje
}

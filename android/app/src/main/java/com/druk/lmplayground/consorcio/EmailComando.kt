package com.druk.lmplayground.consorcio

import java.text.Normalizer

sealed class AcaoEmail {
    /** de: parte do nome do remetente (opcional); soHoje: só os de hoje */
    data class Ler(val de: String?, val soHoje: Boolean) : AcaoEmail()
    object Ativar : AcaoEmail()
    object Desativar : AcaoEmail()
    object Limpar : AcaoEmail()
    object Diagnostico : AcaoEmail()
    data class Configurar(val email: String, val senha: String) : AcaoEmail()
    object Esquecer : AcaoEmail()
}

/** "Tem e-mail novo?", "meus e-mails de hoje"... Puro, sem Android. */
object EmailComando {
    private fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    private const val MAIL = """(e-?mails?|gmails?|correio eletronico|caixa de entrada)"""
    private val ATIVAR = Regex("""^(horus[ ,]*)?(ativa|ativar|ative|liga|ligar|ligue|habilita|habilitar|habilite|permite|permitir|quero)( a| o| meu| minha)? (leitura|monitoramento|aviso|avisos|ler)( de| dos| do| das)?( meus| os)? ?$MAIL$""")
    private val DESATIVAR = Regex("""^(horus[ ,]*)?(desliga|desligar|desligue|desativa|desativar|desative|para|pare|parar|cancela|cancelar)( a| o| meu| minha| de)? (leitura|monitoramento|aviso|avisos|ler)( de| dos| do| das)?( meus| os)? ?$MAIL$""")
    private val LIMPAR = Regex("""^(horus[ ,]*)?(limpa|limpe|limpar|apaga|apague|apagar|esquece|esqueca)( os| meus| todos os)? ?$MAIL( guardados| salvos)?$""")
    private val DIAG = Regex("""^(horus[ ,]*)?(diagnostico|diagnosticar|testa|testar|teste|verifica|verificar|checa|checar)( a| o| da| de| do)?( leitura)?( de| dos| do)? ?$MAIL$""")
    private val LER = Regex("""^(horus[ ,]*)?(tem|tenho|teve|chegou|chegaram|ha|meus|minhas|ler|leia|le|ver|veja|mostra|mostre|lista|liste|quais|quantos|quem|novos|algum|alguma|resumo dos|resume os)\b.*\b$MAIL\b.*$""")
    private val CONFIG = Regex("""^(horus[ ,]*)?(configura\w*|cadastra\w*|conecta\w*)( o| meu| minha| a)? (e-?mail|gmail|conta)( do gmail)?:? +([\w.+-]+@[\w.-]+\.\w+)[ ,:;-]* +(senha( de app| do app| de aplicativo)?)?:? *(.+)$""", RegexOption.IGNORE_CASE)
    private val ESQUECER = Regex("""^(horus[ ,]*)?(esquece|esqueca|apaga|apague|apagar|remove|remova|remover|desconecta|desconecte|desconectar)( a| o| meu| minha)? (conta|senha|login)( de| do)?( meu)?( e-?mail| gmail)?$""")
    private val DE = Regex("""\b(do|da|de)( o| a)? (.+?)( hoje)?$""")

    fun interpretar(texto: String): AcaoEmail? {
        val bruto = texto.trim().trimEnd('.', '!', '?').replace(Regex("\\s+"), " ")
        val n = norm(bruto)
        CONFIG.find(bruto)?.let { m -> return AcaoEmail.Configurar(m.groupValues[6].trim(), m.groupValues[9].replace(Regex("\\s+"), "")) }
        if (ESQUECER.matches(n)) return AcaoEmail.Esquecer
        val b = if (bruto.length == n.length) bruto else n
        if (n.isEmpty()) return null
        if (!Regex("""\b$MAIL\b""").containsMatchIn(n)) return null
        if (Regex("""^(horus[ ,]*)?(manda|mande|mandar|envia|envie|enviar|escreve|escreva|escrever|responde|responda|redige|redija)\b""").containsMatchIn(n)) return null
        if (DIAG.matches(n)) return AcaoEmail.Diagnostico
        if (ATIVAR.matches(n)) return AcaoEmail.Ativar
        if (DESATIVAR.matches(n)) return AcaoEmail.Desativar
        if (LIMPAR.matches(n)) return AcaoEmail.Limpar
        if (!LER.matches(n) && !Regex("""^(horus[ ,]*)?quem me mandou\b""").containsMatchIn(n)) return null
        val hoje = Regex("""\bhoje\b""").containsMatchIn(n)
        var de: String? = null
        Regex("""\be-?mails? (do|da|de)( o| a)? (.+?)( hoje| novos?)?$""").find(n)?.let { m ->
            val g = m.groups[3]!!
            val nome = b.substring(g.range.first, g.range.last + 1).trim()
            if (nome.isNotEmpty() && nome !in setOf("hoje", "agora", "novo", "novos")) de = nome
        }
        return AcaoEmail.Ler(de, hoje)
    }
}

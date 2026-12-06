package com.druk.lmplayground.consorcio

import java.text.Normalizer

enum class AcaoTela { LER, MOSTRAR, ATIVAR, PAUSAR, RETOMAR, DESLIGAR, STATUS, APAGAR, REGISTRO }

/** Comandos do controle de tela + regras de segurança. Puro, sem Android. */
object TelaComando {
    private fun norm(s: String) =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").trim()

    private val LER = Regex("""^(horus[ ,]*)?(le|ler|leia|resume|resuma|olha|olhe|veja|ve|analisa|analise|descreve|descreva|explica|explique)( para mim)?( a| essa| esta| minha)? tela( (aberta|atual|do celular))?$|^(horus[ ,]*)?o que (tem|esta|aparece) na (minha )?tela$""")
    private val MOSTRAR = Regex("""^(horus[ ,]*)?(mostra|mostre|ver|veja)( a| o que voce)?( tela)?( lida| que voce leu| leu)$|^(horus[ ,]*)?o que (voce )?leu( da tela)?$""")
    private val ATIVAR = Regex("""^(horus[ ,]*)?(ativa|ative|liga|ligue|habilita|habilite|configura|configure|abre)( o| a)?( controle( de| da) tela| acessibilidade| leitura( de| da) tela)( do horus)?$""")
    private val PAUSAR = Regex("""^(horus[ ,]*)?(pausa|pause|pausar|suspende|suspenda)( o| a)?( controle( de| da) tela| acessibilidade| leitura( de| da) tela)( do horus)?$""")
    private val RETOMAR = Regex("""^(horus[ ,]*)?(retoma|retome|retomar|despausa|continua|continue|volta)( o| a)?( controle( de| da) tela| acessibilidade| leitura( de| da) tela)( do horus)?$""")
    private val DESLIGAR = Regex("""^(horus[ ,]*)?(desliga|desligue|desativa|desative|encerra|encerre)( o| a)?( controle( de| da) tela| acessibilidade| leitura( de| da) tela)( do horus)?( de vez| por completo| totalmente)$""")
    private val STATUS = Regex("""^(horus[ ,]*)?(como (esta|anda)|qual (e )?o (status|estado)( d[oa])?|status( d[oa])?)( o| a)?( controle( de| da) tela| acessibilidade)( do horus)?\??$""")
    private val APAGAR = Regex("""^(horus[ ,]*)?(apaga|apague|esquece|esqueca|limpa|limpe)( a| o)?( leitura( da tela)?| que voce leu| tela lida)$""")
    private val REGISTRO = Regex("""^(horus[ ,]*)?(mostra|mostre|ver|veja)?( o| meu)? ?(registro|historico|log)( d[oa])?( controle( de| da) tela| leituras)( do horus)?\??$""")

    fun interpretar(texto: String): AcaoTela? {
        val n = norm(texto.trim().trimEnd('.', '!', '?')).replace(Regex("\\s+"), " ")
        if (n.isEmpty()) return null
        return when {
            DESLIGAR.matches(n) -> AcaoTela.DESLIGAR
            PAUSAR.matches(n) -> AcaoTela.PAUSAR
            RETOMAR.matches(n) -> AcaoTela.RETOMAR
            ATIVAR.matches(n) -> AcaoTela.ATIVAR
            STATUS.matches(n) -> AcaoTela.STATUS
            REGISTRO.matches(n) -> AcaoTela.REGISTRO
            APAGAR.matches(n) -> AcaoTela.APAGAR
            MOSTRAR.matches(n) -> AcaoTela.MOSTRAR
            LER.matches(n) -> AcaoTela.LER
            else -> null
        }
    }

    // ---------- segurança ----------
    private val BLOQUEADOS_EXATOS = setOf(
        "com.nu.production", "br.com.bb.android", "com.itau", "com.bradesco", "com.santander.app", "br.com.intermedium",
        "com.c6bank.app", "com.picpay", "com.mercadopago.wallet", "com.mercadolibre", "br.com.gabba.Caixa", "com.caixa.caixatem",
        "br.com.original.bank", "com.pagseguro.wallet", "com.google.android.apps.walletnfcrel", "com.paypal.android.p2pmobile",
        "br.com.sicredi.mobi", "br.com.sicoobnet", "br.com.neon", "com.btgpactual.pactual", "com.xpi.app",
    )
    private val BLOQUEADOS_TRECHOS = listOf(
        "bank", "banco", "bradesco", "itau", "santander", "nubank", "sicoob", "sicredi", "picpay", "mercadopago", "pagseguro",
        "paypal", "binance", "wallet", "caixa.", ".caixa", "c6bank", "btgpactual", "safra", "bancointer", "intermedium",
        "pix", "bitwarden", "lastpass", "1password", "keepass", "dashlane", "authenticator", "otp", "token", "gov.br", "govbr",
        "receita", "mobilepay", "creditcard", "cartao", "cartoes",
    )

    /** Verdadeiro se o app é de banco, pagamento, senha ou código: o Horus NÃO lê essa tela. */
    fun pacoteBloqueado(pacote: String?): Boolean {
        if (pacote.isNullOrBlank()) return true
        val p = pacote.lowercase()
        if (BLOQUEADOS_EXATOS.any { it.lowercase() == p }) return true
        return BLOQUEADOS_TRECHOS.any { p.contains(it) }
    }

    /** Esconde sequências de 6+ dígitos (cartão, CPF, códigos) e e-mails/senhas óbvias antes de qualquer uso. */
    fun mascarar(t: String): String =
        t.replace(Regex("""\d(?:[ .\-/]?\d){5,}"""), "••••")
            .replace(Regex("""(?i)(senha|password|cvv|codigo de seguranca|token)\s*[:=]?\s*\S+"""), "$1: ••••")
}

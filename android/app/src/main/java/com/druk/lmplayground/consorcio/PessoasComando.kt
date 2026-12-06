package com.druk.lmplayground.consorcio

import java.text.Normalizer
import java.time.LocalDate

sealed class AcaoPessoas {
    data class NovoContato(val nome: String, val numero: String) : AcaoPessoas()
    data class AddTelefone(val nome: String, val numero: String) : AcaoPessoas()
    data class TrocarTelefone(val nome: String, val numero: String) : AcaoPessoas()
    /** modo: QUEM (recebidas, perdidas, recusadas), PERDIDAS, TODAS */
    data class Chamadas(val modo: String, val desde: LocalDate?, val rotulo: String) : AcaoPessoas()
    data class Sms(val desde: LocalDate?, val rotulo: String) : AcaoPessoas()
}

/** Contatos por voz e leitura de ligações/SMS. Puro, sem Android. */
object PessoasComando {

    private fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    private val NOVO = Regex("""^(horus[ ,]*)?(salva|salvar|salve|adiciona|adicionar|adicione|cria|criar|crie|cadastra|cadastrar|cadastre|guarda|guardar|guarde|registra|registrar|registre)( um| o| a)?( novo)? contato( do| da| de)?( o| a)? (.+)$""")
    private val TROCAR = Regex("""^(horus[ ,]*)?(muda|mude|mudar|troca|troque|trocar|atualiza|atualize|atualizar|altera|altere|alterar|corrige|corrija|corrigir)( o| a)? (telefone|numero|celular|zap|whatsapp)( do| da| de)?( o| a)? (.+)$""")
    private val ADD = Regex("""^(horus[ ,]*)?(adiciona|adicione|adicionar|coloca|coloque|colocar|inclui|inclua|incluir|acrescenta|acrescente|acrescentar)( um| o| a| mais um)? (telefone|numero|celular)( novo)? (do|da|de)( o| a)? (.+)$""")
    private val NUM = Regex("""\+?\(?\d[\d\s().-]{6,}\d""")

    private fun achaNumero(t: String): Pair<String, IntRange>? {
        val m = NUM.find(t) ?: return null
        val d = m.value.filter { it.isDigit() }
        val dd = if (d.startsWith("55") && d.length >= 12) d.substring(2) else d
        if (dd.length !in 8..11) return null
        return dd to m.range
    }

    private val RUIDO_FIM = Regex("""\s*(,|:|-|>|=|com o n[uú]mero|com o telefone|com n[uú]mero|com telefone|telefone|n[uú]mero|celular|whatsapp|zap|para|pra|pro|e passa|e o|e|é)\s*$""", RegexOption.IGNORE_CASE)

    private fun limpaNome(s: String): String {
        var t = s.trim()
        var ant: String
        do { ant = t; t = RUIDO_FIM.replace(t, "").trim() } while (t != ant)
        t = t.trim(',', ':', '-', '.', ' ', '(')
        t = t.replace(Regex("""^(o|a|do|da|de) """, RegexOption.IGNORE_CASE), "").trim()
        if (t.isNotEmpty() && t == t.lowercase()) t = t.split(" ").joinToString(" ") { w -> if (w in setOf("da", "de", "do", "dos", "das", "e")) w else w.replaceFirstChar { it.uppercase() } }
        return t
    }

    private fun pedaco(b: String, n: String, de: Int) = if (b.length == n.length) b.substring(de) else n.substring(de)

    private fun nomeENum(b: String, n: String, ini: Int): Pair<String, String>? {
        val rest = pedaco(b, n, ini)
        val (num, r) = achaNumero(rest) ?: return null
        val nome = limpaNome(rest.removeRange(r.first, r.last + 1))
        if (nome.isEmpty() || nome.length > 60 || nome.any { it.isDigit() }) return null
        return nome to num
    }

    fun formatarNumero(n: String) = when (n.length) {
        11 -> "(${n.substring(0, 2)}) ${n.substring(2, 7)}-${n.substring(7)}"
        10 -> "(${n.substring(0, 2)}) ${n.substring(2, 6)}-${n.substring(6)}"
        9 -> "${n.substring(0, 5)}-${n.substring(5)}"
        8 -> "${n.substring(0, 4)}-${n.substring(4)}"
        else -> n
    }

    private val INICIO_LER = Regex("""^(horus[ ,]*)?(quem|quais|quantas|quantos|minhas|meus|ultimas|ultimos|ver|veja|mostra|mostre|lista|liste|tenho|tive|teve|perdi|alguem|alguma|algum|chamadas|ligacoes|ler|leia|le|sms|mensagens|chegou|cheguei)\b""")

    fun interpretar(texto: String, hoje: LocalDate): AcaoPessoas? {
        val bruto = texto.trim().trimEnd('.', '!', '?').replace(Regex("\\s+"), " ")
        val n = norm(bruto)
        val b = if (bruto.length == n.length) bruto else n
        if (n.isEmpty()) return null

        NOVO.matchEntire(n)?.let { m ->
            nomeENum(b, n, m.groups[7]!!.range.first)?.let { return AcaoPessoas.NovoContato(it.first, it.second) }
            return null
        }
        TROCAR.matchEntire(n)?.let { m ->
            nomeENum(b, n, m.groups[7]!!.range.first)?.let { return AcaoPessoas.TrocarTelefone(it.first, it.second) }
            return null
        }
        ADD.matchEntire(n)?.let { m ->
            nomeENum(b, n, m.groups[8]!!.range.first)?.let { return AcaoPessoas.AddTelefone(it.first, it.second) }
            return null
        }

        if (!INICIO_LER.containsMatchIn(n)) return null
        if (Regex("""^(horus[ ,]*)?(liga|ligar|ligue|manda|mande|envia|envie)\b""").containsMatchIn(n)) return null
        val periodo: Pair<LocalDate?, String> = when {
            Regex("""\bontem\b""").containsMatchIn(n) -> hoje.minusDays(1) to "desde ontem"
            Regex("""\bhoje\b""").containsMatchIn(n) -> hoje to "hoje"
            Regex("""\b(semana|7 dias)\b""").containsMatchIn(n) -> hoje.minusDays(6) to "nos últimos 7 dias"
            else -> null to "mais recentes"
        }
        if (Regex("""\bsms\b|\bmensagens? de texto\b|\btorpedos?\b""").containsMatchIn(n))
            return AcaoPessoas.Sms(periodo.first, periodo.second)
        if (Regex("""\b(ligou|telefonou|chamou|ligacao|ligacoes|chamada|chamadas)\b""").containsMatchIn(n)) {
            val modo = when {
                Regex("""\bperdid|\bperdi\b|\bnao atendi""").containsMatchIn(n) -> "PERDIDAS"
                Regex("""\bquem\b|\bligou\b|\btelefonou\b|\bchamou\b|\balguem\b""").containsMatchIn(n) -> "QUEM"
                else -> "TODAS"
            }
            return AcaoPessoas.Chamadas(modo, periodo.first, periodo.second)
        }
        return null
    }
}

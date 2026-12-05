package com.druk.lmplayground.consorcio

import android.Manifest
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.AndroidViewModel
import androidx.navigation.fragment.findNavController
import com.druk.lmplayground.theme.PlaygroundTheme
import java.time.LocalDateTime

class AgenteViewModel(app: Application) : AndroidViewModel(app) {
    val mensagens = mutableStateListOf<MensagemAgente>()
    val historico = mutableStateListOf<ItemHistorico>()
    var opcoes by mutableStateOf<List<String>>(emptyList())
        private set
    var aSalvar by mutableStateOf<Pair<Compromisso, List<Int>>?>(null)

    private var pendente: Compromisso? = null
    private var ultimoPedido: String = ""

    init {
        historico.addAll(Historico.listar(app))
    }

    private fun atualizarHistorico(nova: List<ItemHistorico>) {
        historico.clear()
        historico.addAll(nova)
    }

    fun enviar(texto: String) {
        val t = texto.trim()
        if (t.isEmpty()) return
        mensagens.add(MensagemAgente(doUsuario = true, texto = t))
        ultimoPedido = t

        val agenda = try {
            AgendaAgente.tratar(t, LocalDateTime.now(), pendente)
        } catch (e: Exception) {
            null
        }
        if (agenda != null) {
            pendente = agenda.pendente
            opcoes = agenda.opcoes
            if (agenda.criar != null) {
                aSalvar = agenda.criar
            } else {
                mensagens.add(MensagemAgente(doUsuario = false, texto = agenda.texto))
            }
            return
        }
        pendente = null
        opcoes = emptyList()

        val resposta = try {
            ConsorcioAgente.responder(t)
        } catch (e: Exception) {
            "Não consegui entender esse pedido. Tente de outro jeito, por exemplo: " +
                "grupo 6907 carta 140 mil 90 meses 30% embutido."
        }
        mensagens.add(MensagemAgente(doUsuario = false, texto = resposta))
        runCatching { atualizarHistorico(Historico.adicionar(getApplication(), t, resposta)) }
    }

    fun resultadoAgenda(texto: String) {
        pendente = null
        opcoes = emptyList()
        mensagens.add(MensagemAgente(doUsuario = false, texto = texto))
        runCatching { atualizarHistorico(Historico.adicionar(getApplication(), ultimoPedido, texto)) }
    }

    fun apagarItem(id: Long) {
        runCatching { atualizarHistorico(Historico.apagar(getApplication(), id)) }
    }

    fun apagarTudo() {
        runCatching { atualizarHistorico(Historico.apagarTudo(getApplication())) }
    }

    fun limpar() {
        mensagens.clear()
        pendente = null
        opcoes = emptyList()
    }
}

class AgenteFragment : Fragment() {

    private val viewModel: AgenteViewModel by viewModels()
    private var jaPediuPermissao = false

    private val pedirPermissoes = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { executarAgenda() }

    private val lancadorVoz = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { r ->
        if (r.resultCode == android.app.Activity.RESULT_OK) {
            val dito = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!dito.isNullOrBlank()) viewModel.enviar(dito)
        }
    }

    private fun falar() {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Fale agora")
        }
        try {
            lancadorVoz.launch(i)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(requireContext(), "Este celular não tem reconhecimento de voz instalado.", Toast.LENGTH_LONG).show()
        }
    }

    private fun pedirOuExecutar() {
        val ctx = requireContext()
        val faltam = mutableListOf<String>()
        for (p in listOf(Manifest.permission.WRITE_CALENDAR, Manifest.permission.READ_CALENDAR)) {
            if (ContextCompat.checkSelfPermission(ctx, p) != PackageManager.PERMISSION_GRANTED) faltam += p
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) faltam += Manifest.permission.POST_NOTIFICATIONS

        if (faltam.isEmpty() || jaPediuPermissao) {
            executarAgenda()
        } else {
            jaPediuPermissao = true
            pedirPermissoes.launch(faltam.toTypedArray())
        }
    }

    private fun executarAgenda() {
        val par = viewModel.aSalvar ?: return
        viewModel.aSalvar = null
        val texto = try {
            AgendaLocal.salvar(requireContext().applicationContext, par.first, par.second)
        } catch (e: Exception) {
            "Não consegui salvar o compromisso agora. Tente de novo."
        }
        viewModel.resultadoAgenda(texto)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = ComposeView(inflater.context).apply {
        layoutParams = LayoutParams(MATCH_PARENT, MATCH_PARENT)
        setContent {
            PlaygroundTheme {
                val salvar = viewModel.aSalvar
                LaunchedEffect(salvar) {
                    if (salvar != null) pedirOuExecutar()
                }
                AgenteScreen(
                    mensagens = viewModel.mensagens,
                    onEnviar = viewModel::enviar,
                    onLimpar = viewModel::limpar,
                    onVoltar = { findNavController().popBackStack() },
                    opcoes = viewModel.opcoes,
                    historico = viewModel.historico,
                    onFalar = { falar() },
                    onApagarItem = viewModel::apagarItem,
                    onApagarTudo = viewModel::apagarTudo,
                )
            }
        }
    }
}

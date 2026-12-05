package com.druk.lmplayground.consorcio

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.platform.ComposeView
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.ViewModel
import androidx.navigation.fragment.findNavController
import com.druk.lmplayground.theme.PlaygroundTheme

class AgenteViewModel : ViewModel() {
    val mensagens = mutableStateListOf<MensagemAgente>()

    fun enviar(texto: String) {
        val t = texto.trim()
        if (t.isEmpty()) return
        mensagens.add(MensagemAgente(doUsuario = true, texto = t))
        val resposta = try {
            ConsorcioAgente.responder(t)
        } catch (e: Exception) {
            "Não consegui entender esse pedido. Tente de outro jeito, por exemplo: " +
                "grupo 6907 carta 140 mil 90 meses 30% embutido."
        }
        mensagens.add(MensagemAgente(doUsuario = false, texto = resposta))
    }

    fun limpar() {
        mensagens.clear()
    }
}

class AgenteFragment : Fragment() {

    private val viewModel: AgenteViewModel by viewModels()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = ComposeView(inflater.context).apply {
        layoutParams = LayoutParams(MATCH_PARENT, MATCH_PARENT)
        setContent {
            PlaygroundTheme {
                AgenteScreen(
                    mensagens = viewModel.mensagens,
                    onEnviar = viewModel::enviar,
                    onLimpar = viewModel::limpar,
                    onVoltar = { findNavController().popBackStack() },
                )
            }
        }
    }
}

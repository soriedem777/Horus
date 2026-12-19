package com.druk.lmplayground.imagem

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.Toast
import androidx.compose.ui.platform.ComposeView
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.navigation.fragment.findNavController
import com.druk.lmplayground.theme.PlaygroundTheme
import java.io.File

/** Tela "Criar imagem" (menu lateral → Imagem). */
class ImagemFragment : Fragment() {

    private val viewModel: ImagemViewModel by viewModels()

    // Seletor de fotos do sistema: não precisa de permissão de galeria.
    private val escolherFoto = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()
    ) { uri -> if (uri != null) viewModel.definirFoto(uri) }

    // "Prompt a partir de foto": a foto vai para o leitor, que escreve o pedido.
    private val escolherFotoLeitura = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()
    ) { uri -> if (uri != null) viewModel.lerFoto(uri) }

    // Qualquer arquivo de modelo do celular (Downloads, cartão SD...). A permissão de leitura fica guardada.
    private val escolherArquivo = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                requireContext().contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
            }
            viewModel.adicionarArquivo(uri)
        }
    }

    // Uma pasta inteira de modelos.
    private val escolherPasta = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            try {
                requireContext().contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
            }
            viewModel.adicionarPasta(uri)
        }
    }

    // Foto de referência da pessoa: guarda para qual posição era.
    private var posicaoPendente: PosicaoReferencia? = null
    private val escolherReferencia = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        val pos = posicaoPendente
        posicaoPendente = null
        if (uri != null && pos != null) viewModel.definirReferencia(pos, uri)
    }

    // Segurar o dedo no quadrado: escolhe a imagem pelo gerenciador de arquivos
    // (Downloads, WhatsApp...), para fotos ou desenhos que não aparecem na galeria.
    private val escolherReferenciaArquivo = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        val pos = posicaoPendente
        posicaoPendente = null
        if (uri != null && pos != null) viewModel.definirReferencia(pos, uri)
    }

    private val motorDisponivel: Boolean
        get() = Build.SUPPORTED_64_BIT_ABIS.contains("arm64-v8a")

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = ComposeView(inflater.context).apply {
        layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT)
        setContent {
            PlaygroundTheme {
                ImagemScreen(
                    vm = viewModel,
                    motorDisponivel = motorDisponivel,
                    onVoltar = { findNavController().popBackStack() },
                    onCompartilhar = { compartilhar(it) },
                    onEscolherFoto = {
                        try {
                            escolherFoto.launch(
                                androidx.activity.result.PickVisualMediaRequest(
                                    androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly
                                )
                            )
                        } catch (e: Exception) {
                            Toast.makeText(requireContext(), "Não consegui abrir as fotos.", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onLerFoto = {
                        try {
                            escolherFotoLeitura.launch(
                                androidx.activity.result.PickVisualMediaRequest(
                                    androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly
                                )
                            )
                        } catch (e: Exception) {
                            Toast.makeText(requireContext(), "Não consegui abrir as fotos.", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onEscolherReferencia = { pos ->
                        posicaoPendente = pos
                        try {
                            escolherReferencia.launch(
                                androidx.activity.result.PickVisualMediaRequest(
                                    androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly
                                )
                            )
                        } catch (e: Exception) {
                            Toast.makeText(requireContext(), "Não consegui abrir as fotos.", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onEscolherReferenciaArquivo = { pos ->
                        posicaoPendente = pos
                        try {
                            escolherReferenciaArquivo.launch(arrayOf("image/*"))
                        } catch (e: Exception) {
                            Toast.makeText(requireContext(), "Não consegui abrir os arquivos.", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onEscolherArquivo = {
                        try {
                            escolherArquivo.launch(arrayOf("*/*"))
                        } catch (e: Exception) {
                            Toast.makeText(requireContext(), "Não consegui abrir os arquivos.", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onAdicionarPasta = {
                        try {
                            escolherPasta.launch(null)
                        } catch (e: Exception) {
                            Toast.makeText(requireContext(), "Não consegui abrir as pastas.", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onAviso = { Toast.makeText(requireContext(), it, Toast.LENGTH_SHORT).show() },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.procurarModelos()
    }

    private fun compartilhar(f: File) {
        val ctx = requireContext()
        try {
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", f)
            val envio = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(envio, "Enviar imagem"))
        } catch (e: Exception) {
            Toast.makeText(ctx, "Não consegui compartilhar: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }
}

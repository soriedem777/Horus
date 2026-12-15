package com.druk.lmplayground.imagem

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

// Mesma paleta do cérebro do Hórus: azul-escuro com brilho ciano.
private val Fundo1 = Color(0xFF020817)
private val Fundo2 = Color(0xFF07163A)
private val Ciano = Color(0xFF22D3EE)
private val CianoFraco = Color(0x5522D3EE)
private val CorCartao = Color(0xFF0B1B3F)
private val TextoClaro = Color(0xFFE6F6FF)
private val TextoApagado = Color(0xFF8AA4C8)
private val Vermelho = Color(0xFFFF6B6B)
private val Amarelo = Color(0xFFFFC857)

@Composable
fun ImagemScreen(
    vm: ImagemViewModel,
    motorDisponivel: Boolean,
    onVoltar: () -> Unit,
    onCompartilhar: (File) -> Unit,
    onEscolherFoto: () -> Unit,
    onEscolherReferencia: (PosicaoReferencia) -> Unit,
    onEscolherReferenciaArquivo: (PosicaoReferencia) -> Unit,
    onEscolherArquivo: () -> Unit,
    onAdicionarPasta: () -> Unit,
    onAviso: (String) -> Unit,
    onImportarDriver: () -> Unit = {},
) {
    LaunchedEffect(vm.aviso) {
        vm.aviso?.let { onAviso(it); vm.aviso = null }
    }

    vm.avisoMemoria?.let { texto ->
        AlertDialog(
            onDismissRequest = { vm.cancelarAvisoMemoria() },
            title = { Text("Pode faltar memória") },
            text = { Text(texto) },
            confirmButton = { TextButton(onClick = { vm.confirmarMemoria() }) { Text("Gerar mesmo assim") } },
            dismissButton = { TextButton(onClick = { vm.cancelarAvisoMemoria() }) { Text("Voltar") } },
        )
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Fundo2, Fundo1)))
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            Cabecalho(onVoltar)
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                if (!motorDisponivel) {
                    Aviso("A geração de imagem precisa de um celular ARM 64 bits. Este aparelho não é compatível.")
                }
                SeletorModelo(vm)
                ModeloDoLivro(vm)
                MeusArquivos(vm, onEscolherArquivo, onAdicionarPasta)
                CampoPedido(vm)
                PessoaReferencia(vm, onEscolherReferencia, onEscolherReferenciaArquivo)
                Realismo(vm)
                FotoPartida(vm, onEscolherFoto)
                Ajustes(vm)
                if (vm.gpuDisponivel && motorDisponivel) PlacaDeVideo(vm, onImportarDriver)
                BotaoGerar(vm, motorDisponivel)
                vm.erro?.let { Aviso(it, cor = Vermelho) }
                Resultado(vm, onCompartilhar)
                Galeria(vm)
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun Cabecalho(onVoltar: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onVoltar) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Voltar", tint = TextoClaro)
        }
        Column {
            Text("Criar imagem", color = TextoClaro, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Text("Tudo no seu celular, sem internet", color = TextoApagado, fontSize = 12.sp)
        }
    }
}

@Composable
private fun Cartao(conteudo: @Composable () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CorCartao)
            .border(1.dp, CianoFraco, RoundedCornerShape(16.dp))
            .padding(14.dp)
    ) { conteudo() }
}

@Composable
private fun Rotulo(texto: String) {
    Text(texto, color = Ciano, fontSize = 13.sp, fontWeight = FontWeight.Medium)
}

@Composable
private fun Explicacao(texto: String) {
    Text(texto, color = TextoApagado, fontSize = 12.sp)
}

@Composable
private fun Aviso(texto: String, cor: Color = Ciano) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(cor.copy(alpha = 0.12f))
            .border(1.dp, cor.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
            .padding(12.dp)
    ) { Text(texto, color = TextoClaro, fontSize = 14.sp) }
}

internal fun tamanhoLegivel(bytes: Long): String {
    val gb = bytes / (1024.0 * 1024 * 1024)
    return if (gb >= 1) String.format(Locale("pt", "BR"), "%.1f GB", gb)
    else String.format(Locale("pt", "BR"), "%.0f MB", bytes / (1024.0 * 1024))
}

@Composable
private fun Escolha(
    titulo: String,
    atual: String,
    opcoes: List<Pair<String, () -> Unit>>,
    habilitado: Boolean,
) {
    var aberto by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Explicacao(titulo)
        Box {
            OutlinedButton(
                onClick = { aberto = true },
                enabled = habilitado,
                modifier = Modifier.fillMaxWidth(),
                border = BorderStroke(1.dp, CianoFraco)
            ) {
                Text(atual, color = TextoClaro, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            DropdownMenu(expanded = aberto, onDismissRequest = { aberto = false }) {
                opcoes.forEach { (rotulo, acao) ->
                    DropdownMenuItem(text = { Text(rotulo) }, onClick = { acao(); aberto = false })
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SeletorModelo(vm: ImagemViewModel) {
    var partesAbertas by remember { mutableStateOf(false) }
    val arqs = vm.arquivos
    Cartao {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Rotulo("Modelo de imagem")
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { vm.procurarModelos() }, enabled = !vm.ocupado) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Procurar de novo", tint = TextoApagado)
                }
            }
            if (arqs.modelos.isEmpty()) {
                Text(
                    if (vm.procurando) "Procurando modelos…"
                    else "Nenhum modelo de imagem ainda.\n\n" +
                        "Use \"Meus arquivos de modelo\" logo abaixo: escolha um arquivo que você já baixou " +
                        "(qualquer pasta ou cartão), adicione uma pasta inteira ou baixe por link. " +
                        "Vale qualquer modelo de imagem: foto, anime, desenho, pintura…",
                    color = TextoApagado, fontSize = 14.sp
                )
                return@Column
            }
            val m = vm.modeloEscolhido
            Escolha(
                titulo = "Modelo",
                atual = if (m == null) "Escolher modelo" else "${m.nome}  ·  ${tamanhoLegivel(m.tamanhoBytes)}",
                opcoes = arqs.modelos.map { o ->
                    val tipo = if (o.tipo == TipoArquivoImagem.DIFUSAO) " (só difusão)" else ""
                    "${o.nome}$tipo  ·  ${tamanhoLegivel(o.tamanhoBytes)}" to { vm.escolherModelo(o) }
                },
                habilitado = !vm.ocupado
            )
            if (m?.tipo == TipoArquivoImagem.DIFUSAO) {
                Explicacao("Este arquivo tem só a parte de difusão: precisa de codificador de texto e VAE (em \"Partes do modelo\").")
            }

            val temPartes = arqs.vaes.isNotEmpty() || arqs.codificadores.isNotEmpty() || arqs.loras.isNotEmpty()
            if (temPartes) {
                TextButton(onClick = { partesAbertas = !partesAbertas }) {
                    Text(
                        if (partesAbertas) "Esconder partes do modelo"
                        else "Partes do modelo (VAE, codificadores, LoRA)",
                        color = Ciano
                    )
                }
            }
            if (partesAbertas && temPartes) {
                if (arqs.vaes.isNotEmpty()) {
                    Escolha(
                        titulo = "VAE (cores e detalhes finais)",
                        atual = vm.vaeEscolhido?.nome ?: "O do próprio modelo",
                        opcoes = listOf<Pair<String, () -> Unit>>("O do próprio modelo" to { vm.vaeEscolhido = null }) +
                            arqs.vaes.map { v -> v.nome to { vm.vaeEscolhido = v } },
                        habilitado = !vm.ocupado
                    )
                }
                if (arqs.codificadores.isNotEmpty()) {
                    Explicacao("Codificadores de texto (para Flux, SD3 e outros em partes)")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        arqs.codificadores.forEach { c ->
                            FilterChip(
                                selected = vm.codificadoresEscolhidos.any { it.nome == c.nome },
                                onClick = { if (!vm.ocupado) vm.alternarCodificador(c) },
                                label = { Text(c.nome, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            )
                        }
                    }
                }
                if (arqs.loras.isNotEmpty()) {
                    Explicacao("LoRA (estilos e personagens). Toque para ligar e ajuste o peso.")
                    arqs.loras.forEach { l ->
                        val peso = vm.lorasEscolhidas[l.nome]
                        Column {
                            FilterChip(
                                selected = peso != null,
                                onClick = { if (!vm.ocupado) vm.alternarLora(l) },
                                label = { Text(l.nome, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            )
                            if (peso != null) {
                                Text("Peso: ${String.format(Locale.US, "%.2f", peso)}", color = TextoClaro, fontSize = 12.sp)
                                Slider(
                                    value = peso,
                                    onValueChange = { vm.lorasEscolhidas[l.nome] = (it * 20).roundToInt() / 20f },
                                    valueRange = 0f..1.5f,
                                    enabled = !vm.ocupado,
                                    colors = SliderDefaults.colors(thumbColor = Ciano, activeTrackColor = Ciano)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Escolher modelos de qualquer lugar do celular, pastas extras e download por link. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MeusArquivos(vm: ImagemViewModel, onEscolherArquivo: () -> Unit, onAdicionarPasta: () -> Unit) {
    var gerenciar by remember { mutableStateOf(false) }
    var dialogoLink by remember { mutableStateOf(false) }
    if (dialogoLink) DialogoLink(vm) { dialogoLink = false }
    Cartao {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Rotulo("Meus arquivos de modelo")
            Explicacao(
                "Use o modelo de imagem que quiser (anime, foto, desenho, pintura...). Formatos: " +
                    ModelosImagem.EXTENSOES.joinToString(" ") + ". O Hórus descobre sozinho se é modelo, VAE, " +
                    "LoRA, codificador ou ampliador, e você pode corrigir."
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AcaoResultado(Icons.Outlined.Description, "Escolher arquivo") { if (!vm.ocupado) onEscolherArquivo() }
                AcaoResultado(Icons.Outlined.CreateNewFolder, "Adicionar pasta") { if (!vm.ocupado) onAdicionarPasta() }
                AcaoResultado(Icons.Outlined.Link, "Baixar por link") { dialogoLink = true }
            }
            vm.downloadTexto?.let { t ->
                Text(t, color = TextoClaro, fontSize = 13.sp)
                val f = vm.downloadFracao
                if (f != null) {
                    LinearProgressIndicator(progress = { f.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(), color = Ciano, trackColor = CianoFraco)
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Ciano, trackColor = CianoFraco)
                }
                TextButton(onClick = { vm.cancelarDownload() }) { Text("Cancelar download", color = Vermelho) }
            }
            val todos = vm.arquivos.todos
            TextButton(onClick = { gerenciar = !gerenciar }) {
                Text(if (gerenciar) "Esconder arquivos" else "Gerenciar arquivos (${todos.size})", color = Ciano)
            }
            if (gerenciar) {
                if (todos.isEmpty()) Explicacao("Nenhum arquivo de imagem encontrado ainda.")
                todos.forEach { arq -> LinhaArquivo(vm, arq) }
                if (vm.bytesCopias > 0) {
                    Explicacao(
                        "Cópias internas: ${tamanhoLegivel(vm.bytesCopias)}. O Android não deixa o motor abrir " +
                            "direto arquivos de pastas como Download, então o Hórus faz uma cópia na primeira vez."
                    )
                    TextButton(onClick = { vm.limparCopias() }, enabled = !vm.ocupado) {
                        Text("Apagar cópias internas", color = Vermelho, fontSize = 12.sp)
                    }
                }
                val pastas = vm.pastasExtras
                if (pastas.isNotEmpty()) {
                    Rotulo("Pastas extras")
                    pastas.forEach { p ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                android.net.Uri.decode(p).substringAfterLast(':').ifBlank { p },
                                color = TextoClaro, fontSize = 12.sp, modifier = Modifier.weight(1f),
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            TextButton(onClick = { vm.esquecerPasta(p) }) { Text("Tirar", color = Vermelho) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LinhaArquivo(vm: ImagemViewModel, arq: ModeloImagem) {
    var menu by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Fundo1)
            .padding(10.dp)
    ) {
        Text(arq.nome, color = TextoClaro, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            "${arq.tipo.rotulo}${if (arq.tipoManual) " (você escolheu)" else ""} · ${tamanhoLegivel(arq.tamanhoBytes)} · ${arq.origem}",
            color = TextoApagado, fontSize = 11.sp
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box {
                TextButton(onClick = { menu = true }, enabled = !vm.ocupado) { Text("Mudar tipo", color = Ciano, fontSize = 12.sp) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Detectar sozinho") }, onClick = { vm.definirTipo(arq, null); menu = false })
                    TipoArquivoImagem.entries.forEach { t ->
                        DropdownMenuItem(text = { Text(t.rotulo) }, onClick = { vm.definirTipo(arq, t); menu = false })
                    }
                }
            }
            if (arq.avulso) {
                TextButton(onClick = { vm.esquecer(arq) }, enabled = !vm.ocupado) {
                    Text("Tirar da lista", color = Vermelho, fontSize = 12.sp)
                }
            }
            if (arq.origem == "Baixado em peças") {
                TextButton(onClick = { vm.apagarModeloPecas(arq) }, enabled = !vm.ocupado) {
                    Text("Apagar", color = Vermelho, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun DialogoLink(vm: ImagemViewModel, linkInicial: String = "", fechar: () -> Unit) {
    var link by remember { mutableStateOf(linkInicial) }
    // Aberto a partir da lista de modelos: já procura os arquivos.
    LaunchedEffect(linkInicial) {
        if (linkInicial.isNotBlank()) vm.procurarNoRepo(linkInicial)
    }
    var nome by remember { mutableStateOf("") }
    val fecharTudo = { vm.limparBuscaRepo(); fechar() }
    val deArquivo = link.isNotBlank() && vm.ehLinkDeArquivo(link)
    AlertDialog(
        onDismissRequest = fecharTudo,
        title = { Text("Baixar modelo") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Cole o link da PÁGINA do modelo no Hugging Face (ex.: huggingface.co/dono/modelo) e toque em " +
                        "\"Procurar\": o Hórus mostra os arquivos completos para você escolher. " +
                        "Também aceita o link direto de um arquivo.",
                    fontSize = 13.sp
                )
                OutlinedTextField(
                    value = link, onValueChange = { link = it; vm.limparBuscaRepo() },
                    label = { Text("Link (https://...)") }, singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                if (deArquivo) {
                    OutlinedTextField(
                        value = nome, onValueChange = { nome = it },
                        label = { Text("Nome do arquivo (opcional)") }, singleLine = true, modifier = Modifier.fillMaxWidth()
                    )
                }
                if (vm.procurandoRepo) {
                    Text("Procurando arquivos completos…", fontSize = 13.sp)
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                vm.erroRepo?.let { Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.error) }
                vm.pecasRepo?.takeIf { it.isNotEmpty() }?.let { pecas ->
                    val total = pecas.sumOf { it.tamanho }
                    Text(
                        "Modelo em peças: ${pecas.joinToString { it.pasta }} (${tamanhoLegivel(total)} no total). " +
                            "O Hórus baixa todas e junta sozinho.",
                        fontSize = 13.sp
                    )
                    Button(onClick = { vm.baixarPecas(); fecharTudo() }, modifier = Modifier.fillMaxWidth()) {
                        Text("Baixar em peças (com todas as partes)")
                    }
                    if (!vm.arquivosRepo.isNullOrEmpty()) {
                        Text("Ou um arquivo completo:", fontSize = 13.sp)
                    }
                }
                vm.arquivosRepo?.takeIf { it.isNotEmpty() }?.let { lista ->
                    Text("Toque no arquivo para baixar:", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    lista.forEach { a ->
                        OutlinedButton(
                            onClick = { vm.baixarPorLink(a.url, a.nome); fecharTudo() },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(a.nome, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(
                                    tamanhoLegivel(a.tamanho) + (a.aviso?.let { " · $it" } ?: ""),
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (deArquivo) {
                TextButton(onClick = { vm.baixarPorLink(link, nome); fecharTudo() }) { Text("Baixar") }
            } else {
                TextButton(
                    onClick = { vm.procurarNoRepo(link) },
                    enabled = link.isNotBlank() && !vm.procurandoRepo
                ) { Text("Procurar") }
            }
        },
        dismissButton = { TextButton(onClick = fecharTudo) { Text("Fechar") } },
    )
}

@Composable
private fun campoCores() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = TextoClaro,
    unfocusedTextColor = TextoClaro,
    disabledTextColor = TextoApagado,
    focusedBorderColor = Ciano,
    unfocusedBorderColor = CianoFraco,
    cursorColor = Ciano,
    focusedLabelColor = Ciano,
    unfocusedLabelColor = TextoApagado,
)

@Composable
private fun CampoPedido(vm: ImagemViewModel) {
    Cartao {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Rotulo("O que você quer na imagem")
            OutlinedTextField(
                value = vm.prompt,
                onValueChange = { vm.prompt = it },
                enabled = !vm.ocupado,
                modifier = Modifier.fillMaxWidth(),
                minLines = 3,
                placeholder = { Text("ex.: um falcão dourado voando sobre montanhas ao pôr do sol", color = TextoApagado) },
                colors = campoCores()
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(
                    onClick = { vm.melhorarPedido() },
                    enabled = !vm.ocupado,
                    border = BorderStroke(1.dp, CianoFraco)
                ) {
                    Icon(Icons.Outlined.AutoAwesome, contentDescription = null, tint = Ciano, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (vm.melhorando) "Melhorando…" else "Melhorar pedido", color = TextoClaro)
                }
                if (vm.promptAnterior != null && !vm.ocupado) {
                    TextButton(onClick = { vm.desfazerMelhoria() }) { Text("Desfazer", color = Ciano) }
                }
                if (vm.melhorando) {
                    TextButton(onClick = { vm.cancelarMelhoria() }) { Text("Cancelar", color = Vermelho) }
                }
            }
            if (vm.melhorando) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Ciano, trackColor = CianoFraco)
            }
            Explicacao(
                "Escreva em português: \"Melhorar pedido\" usa o modelo de conversa para traduzir " +
                    "e detalhar em inglês, que é o que os modelos de imagem entendem melhor. " +
                    "Também dá para pedir na conversa ou por voz: \"Hórus, cria uma imagem de…\"."
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Realismo(vm: ImagemViewModel) {
    var verModelos by remember { mutableStateOf(false) }
    Cartao {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Rotulo("Estilo")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                EstiloImagem.entries.forEach { e ->
                    FilterChip(
                        selected = vm.estilo == e,
                        onClick = { if (!vm.ocupado) vm.escolherEstilo(e) },
                        label = { Text(e.rotulo, fontSize = 13.sp) }
                    )
                }
            }
            if (vm.estilo.realista) {
                Explicacao(
                    "Na hora de gerar, o Hórus junta ao pedido termos de fotografia (câmera, lente, luz, textura) " +
                        "e um prompt negativo contra cara de desenho e pele de plástico."
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Alta definição", color = TextoClaro, fontSize = 14.sp)
                    Explicacao(
                        "Desenha e depois refaz em tamanho maior, acrescentando detalhe fino (pele, cabelo, folhas). " +
                            "Leva mais ou menos o dobro do tempo." +
                            if (vm.arquivos.ampliadores.isNotEmpty()) " Usa o seu ampliador ESRGAN." else ""
                    )
                }
                Switch(
                    checked = vm.altaDefinicao,
                    onCheckedChange = { if (!vm.ocupado) vm.altaDefinicao = it },
                    colors = SwitchDefaults.colors(checkedThumbColor = Fundo1, checkedTrackColor = Ciano)
                )
            }
            if (vm.altaDefinicao) {
                val finalW = (vm.largura * vm.escalaHd).roundToInt()
                val finalH = (vm.altura * vm.escalaHd).roundToInt()
                Explicacao("Tamanho final: cerca de ${finalW}×${finalH}")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(1.25f, 1.5f, 2f).forEach { e ->
                        FilterChip(
                            selected = vm.escalaHd == e,
                            onClick = { if (!vm.ocupado) vm.escalaHd = e },
                            label = { Text("${String.format(Locale.US, "%.2f", e).trimEnd('0').trimEnd('.')}×") }
                        )
                    }
                }
                Text("Força do refinamento: ${(vm.forcaHd * 100).roundToInt()}%", color = TextoClaro, fontSize = 14.sp)
                Slider(
                    value = vm.forcaHd,
                    onValueChange = { vm.forcaHd = (it * 20).roundToInt() / 20f },
                    valueRange = 0.2f..0.7f,
                    enabled = !vm.ocupado,
                    colors = SliderDefaults.colors(thumbColor = Ciano, activeTrackColor = Ciano)
                )
                Explicacao("Entre 35% e 50% costuma dar o melhor: acima disso o rosto pode mudar.")
            }
            TextButton(onClick = { verModelos = !verModelos }) {
                Text(if (verModelos) "Esconder modelos recomendados" else "Modelos recomendados para fotos reais", color = Ciano)
            }
            if (verModelos) {
                Explicacao(
                    "O que mais muda o realismo é o modelo. Procure no Hugging Face (versões .safetensors ou .gguf) " +
                        "e coloque na pasta de modelos:"
                )
                MODELOS_REALISTAS.forEach { r ->
                    Column(Modifier.padding(vertical = 2.dp)) {
                        Text(r.nome, color = TextoClaro, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(r.repo, color = Ciano, fontSize = 12.sp)
                        Explicacao(r.nota)
                    }
                }
                Explicacao(
                    "Dicas: descreva luz e lugar (\"luz da janela\", \"fim de tarde\"), use poucas pessoas por imagem, " +
                        "formato retrato para pessoas e evite pedir texto escrito na imagem."
                )
            }
        }
    }
}

@Composable
private fun ModeloDoLivro(vm: ImagemViewModel) {
    val baixado = vm.modeloDoLivroBaixado()
    val emUso = baixado != null && vm.modeloEscolhido?.nome == baixado.nome
    // Assim que terminar de baixar, já fica escolhido.
    LaunchedEffect(baixado?.nome) {
        val atual = vm.modeloEscolhido
        if (baixado != null && !vm.ocupado && (atual == null || atual.nome == "diffusion_pytorch_model.safetensors")) {
            vm.escolherModelo(baixado)
        }
    }
    Cartao {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Rotulo("Modelo do livro")
            Text(MODELO_DO_LIVRO.nome, color = TextoClaro, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            when {
                emUso -> Explicacao("Em uso. Pronto para gerar as ilustrações.")
                baixado != null -> OutlinedButton(
                    onClick = { vm.escolherModelo(baixado) },
                    enabled = !vm.ocupado,
                    border = BorderStroke(1.dp, CianoFraco)
                ) { Text("Usar o modelo do livro", color = Ciano) }
                vm.downloadTexto != null -> Explicacao("Baixando… acompanhe a barra em \"Meus arquivos de modelo\".")
                else -> {
                    Explicacao(MODELO_DO_LIVRO.nota)
                    OutlinedButton(
                        onClick = { vm.baixarModeloDoLivro() },
                        enabled = !vm.ocupado,
                        border = BorderStroke(1.dp, CianoFraco)
                    ) { Text("Baixar o modelo do livro (6,9 GB)", color = Ciano) }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun PessoaReferencia(
    vm: ImagemViewModel,
    onEscolher: (PosicaoReferencia) -> Unit,
    onEscolherArquivo: (PosicaoReferencia) -> Unit,
) {
    var verModelos by remember { mutableStateOf(false) }
    var linkModelo by remember { mutableStateOf<String?>(null) }
    linkModelo?.let { DialogoLink(vm, linkInicial = it) { linkModelo = null } }
    val m = vm.modeloEscolhido
    Cartao {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Rotulo("Pessoa de referência (manter o mesmo rosto)")
            Explicacao(
                "Coloque fotos da pessoa: rosto de frente, os dois perfis, corpo inteiro e meio corpo " +
                    "(e até 3 extras). Fotos nítidas, boa luz, uma pessoa só por foto. " +
                    "Toque para escolher da galeria; segure o dedo para escolher de arquivos " +
                    "(Downloads, WhatsApp, desenhos salvos)."
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PosicaoReferencia.entries.forEach { pos ->
                    val f = vm.referencias[pos]
                    val bmp: Bitmap? = remember(f, f?.lastModified()) { f?.let { vm.carregarBitmap(it, maxLado = 200) } }
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(92.dp)) {
                        Box(
                            Modifier
                                .size(88.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Fundo1)
                                .border(1.dp, if (f != null) Ciano else CianoFraco, RoundedCornerShape(12.dp))
                                // Sempre responde ao toque: se estiver ocupado, explica o motivo.
                                .combinedClickable(
                                    onClick = { if (vm.ocupado) vm.avisarOcupado() else onEscolher(pos) },
                                    onLongClick = { if (vm.ocupado) vm.avisarOcupado() else onEscolherArquivo(pos) },
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp.asImageBitmap(), contentDescription = pos.rotulo,
                                    modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop
                                )
                                Box(
                                    Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(2.dp)
                                        .size(26.dp)
                                        .clip(RoundedCornerShape(13.dp))
                                        .background(Color(0xAA000000))
                                        .clickable { if (vm.ocupado) vm.avisarOcupado() else vm.removerReferencia(pos) },
                                    contentAlignment = Alignment.Center
                                ) { Text("✕", color = TextoClaro, fontSize = 13.sp) }
                            } else {
                                Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = pos.rotulo, tint = TextoApagado)
                            }
                        }
                        Text(pos.rotulo, color = TextoClaro, fontSize = 11.sp, maxLines = 2)
                    }
                }
            }
            if (vm.referencias.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Usar as fotos (manter a mesma pessoa)", color = TextoClaro, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Switch(
                        checked = vm.usarReferencias,
                        onCheckedChange = { if (!vm.ocupado) vm.usarReferencias = it },
                        colors = SwitchDefaults.colors(checkedThumbColor = Fundo1, checkedTrackColor = Ciano)
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(
                        checked = vm.autorizacaoReferencias,
                        onCheckedChange = { vm.autorizacaoReferencias = it },
                        enabled = !vm.ocupado
                    )
                    Text(
                        "As fotos são minhas ou a pessoa autorizou o uso.",
                        color = TextoClaro, fontSize = 13.sp
                    )
                }
            }
            if (vm.usarReferencias && vm.referencias.isNotEmpty()) {
                val liberados = IdentidadeImagem.liberados(vm.prompt)
                Explicacao(
                    "Fica igual: rosto, sobrancelhas, cabelo, sorriso, peso e musculatura. Não aparecem alianças, " +
                        "anéis, brincos, colares, piercings, tatuagens, óculos ou relógio que não estejam nas fotos. " +
                        "Para mudar algo, escreva no pedido (ex.: \"com cabelo curto\", \"usando um colar\")."
                )
                if (liberados.isNotEmpty()) {
                    Explicacao("Seu pedido libera mudar: ${liberados.joinToString()}.")
                }
                when {
                    m == null -> {}
                    m.maxReferencias == 0 && m.tipo == TipoArquivoImagem.COMPLETO -> {
                        if (vm.arquivos.fotomakers.isNotEmpty()) {
                            Explicacao(
                                "Com este modelo, o rosto vem pelo PhotoMaker: o modelo desenha a cena do jeito do " +
                                    "pedido e o rosto fica parecido com as fotos (funciona com modelos SDXL, como o do livro). " +
                                    "Fotos só do rosto, de frente e de perfil, funcionam melhor."
                            )
                        } else {
                            Aviso(
                                "Para manter o rosto com este modelo, falta o PhotoMaker (${FotoMaker.TAMANHO_TEXTO}, uma vez só).",
                                cor = Amarelo
                            )
                            OutlinedButton(
                                onClick = { if (vm.ocupado) vm.avisarOcupado() else vm.baixarFotoMaker() },
                                border = BorderStroke(1.dp, CianoFraco)
                            ) {
                                Icon(Icons.Outlined.Link, contentDescription = null, tint = Ciano, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Baixar o PhotoMaker", color = TextoClaro, fontSize = 13.sp)
                            }
                        }
                    }
                    m.maxReferencias == 0 -> Aviso(
                        "O modelo escolhido não mantém a pessoa (só redesenha). Use FLUX.2 Klein, Qwen Image Edit ou Kontext.",
                        cor = Amarelo
                    )
                    vm.referencias.size > m.maxReferencias -> Explicacao(
                        "Este modelo usa até ${m.maxReferencias} foto(s): vou usar as primeiras na ordem (frente, perfis, corpo…)."
                    )
                }
            }
            TextButton(onClick = { verModelos = !verModelos }) {
                Text(if (verModelos) "Esconder modelos" else "Modelos que mantêm a pessoa", color = Ciano)
            }
            if (verModelos) {
                MODELOS_IDENTIDADE.forEach { r ->
                    Column(Modifier.padding(vertical = 2.dp)) {
                        Text(r.nome, color = TextoClaro, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(r.repo, color = Ciano, fontSize = 12.sp)
                        Explicacao(r.nota)
                        // Abre a janela "Baixar modelo" já procurando os arquivos deste modelo.
                        OutlinedButton(
                            onClick = {
                                if (vm.ocupado) vm.avisarOcupado()
                                else linkModelo = "https://huggingface.co/${r.repo}"
                            },
                            border = BorderStroke(1.dp, CianoFraco)
                        ) {
                            Icon(Icons.Outlined.Link, contentDescription = null, tint = Ciano, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Ver arquivos e baixar", color = TextoClaro, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FotoPartida(vm: ImagemViewModel, onEscolherFoto: () -> Unit) {
    val foto = vm.fotoPartida
    Cartao {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Rotulo("Partir de uma foto (opcional)")
            if (foto == null) {
                Explicacao("Escolha uma foto para o modelo redesenhar no estilo do pedido, ou toque em \"Variar\" numa imagem pronta.")
                OutlinedButton(onClick = onEscolherFoto, enabled = !vm.ocupado, border = BorderStroke(1.dp, CianoFraco)) {
                    Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = null, tint = Ciano, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Escolher foto", color = TextoClaro)
                }
            } else {
                val bmp: Bitmap? = remember(foto) { vm.carregarBitmap(foto, maxLado = 240) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(), contentDescription = "Foto de partida",
                            modifier = Modifier.size(72.dp).clip(RoundedCornerShape(10.dp)),
                            contentScale = ContentScale.Crop
                        )
                        Spacer(Modifier.width(10.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text("Força da mudança: ${(vm.forca * 100).roundToInt()}%", color = TextoClaro, fontSize = 14.sp)
                        Explicacao("Pouca = fica parecida com a foto. Muita = muda bastante.")
                    }
                    IconButton(onClick = { vm.tirarFoto() }, enabled = !vm.ocupado) {
                        Icon(Icons.Filled.Delete, contentDescription = "Tirar foto", tint = Vermelho)
                    }
                }
                Slider(
                    value = vm.forca,
                    onValueChange = { vm.forca = (it * 20).roundToInt() / 20f },
                    valueRange = 0.1f..1f,
                    enabled = !vm.ocupado,
                    colors = SliderDefaults.colors(thumbColor = Ciano, activeTrackColor = Ciano)
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Ajustes(vm: ImagemViewModel) {
    var avancado by remember { mutableStateOf(false) }
    Cartao {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Rotulo("Formato")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Formato.entries.forEach { f ->
                    FilterChip(selected = vm.formato == f, onClick = { if (!vm.ocupado) vm.formato = f }, label = { Text(f.rotulo) })
                }
            }
            Rotulo("Tamanho (lado maior): ${vm.largura}×${vm.altura}")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(256, 384, 512, 768, 1024).forEach { t ->
                    FilterChip(selected = vm.tamanho == t, onClick = { if (!vm.ocupado) vm.tamanho = t }, label = { Text("$t") })
                }
            }
            Rotulo("Quantas de uma vez")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (1..4).forEach { n ->
                    FilterChip(selected = vm.lote == n, onClick = { if (!vm.ocupado) vm.lote = n }, label = { Text("$n") })
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Economizar memória", color = TextoClaro, fontSize = 14.sp)
                    Explicacao("Comprime o modelo na hora de carregar: usa quase metade da memória, com diferença quase invisível na imagem. Deixe ligado em modelos grandes (SDXL, Flux).")
                }
                Switch(
                    checked = vm.economizarMemoria,
                    onCheckedChange = { if (!vm.ocupado) vm.economizarMemoria = it },
                    colors = SwitchDefaults.colors(checkedThumbColor = Fundo1, checkedTrackColor = Ciano)
                )
            }
            if (vm.gpuDisponivel) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Usar a placa de vídeo (GPU)", color = TextoClaro, fontSize = 14.sp)
                        Explicacao("Experimental: costuma ser bem mais rápido, mas alguns celulares travam ou geram imagem errada. Em \"Placa de vídeo e drivers\" (logo abaixo) o Hórus testa e escolhe o melhor driver sozinho.")
                    }
                    Switch(
                        checked = vm.usarGpu,
                        onCheckedChange = { if (!vm.ocupado) vm.usarGpu = it },
                        colors = SwitchDefaults.colors(checkedThumbColor = Fundo1, checkedTrackColor = Ciano)
                    )
                }
            }
            Text("Passos: ${vm.passos}", color = TextoClaro, fontSize = 14.sp)
            Slider(
                value = vm.passos.toFloat(),
                onValueChange = { vm.passos = it.roundToInt() },
                valueRange = 1f..50f,
                enabled = !vm.ocupado,
                colors = SliderDefaults.colors(thumbColor = Ciano, activeTrackColor = Ciano)
            )
            Text(
                "CFG (quanto seguir o pedido): ${String.format(Locale.US, "%.1f", vm.cfg)}",
                color = TextoClaro, fontSize = 14.sp
            )
            Slider(
                value = vm.cfg,
                onValueChange = { vm.cfg = (it * 2).roundToInt() / 2f },
                valueRange = 1f..12f,
                enabled = !vm.ocupado,
                colors = SliderDefaults.colors(thumbColor = Ciano, activeTrackColor = Ciano)
            )
            TextButton(onClick = { avancado = !avancado }) {
                Text(if (avancado) "Esconder ajustes avançados" else "Ajustes avançados", color = Ciano)
            }
            if (avancado) {
                OutlinedTextField(
                    value = vm.negativo,
                    onValueChange = { vm.negativo = it },
                    enabled = !vm.ocupado,
                    label = { Text("O que evitar (prompt negativo)") },
                    modifier = Modifier.fillMaxWidth(),
                    colors = campoCores()
                )
                Rotulo("Amostrador")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        "euler_a" to "Euler a", "euler" to "Euler", "dpm++2m" to "DPM++ 2M",
                        "dpm++2m_sde" to "DPM++ 2M SDE", "lcm" to "LCM"
                    ).forEach { (id, nome) ->
                        FilterChip(
                            selected = vm.metodo == id,
                            onClick = { if (!vm.ocupado) vm.metodo = id },
                            label = { Text(nome, fontSize = 12.sp) }
                        )
                    }
                }
                Rotulo("Agenda de ruído")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("" to "Do modelo", "karras" to "Karras", "exponential" to "Exponencial", "ays" to "AYS").forEach { (id, nome) ->
                        FilterChip(
                            selected = vm.agenda == id,
                            onClick = { if (!vm.ocupado) vm.agenda = id },
                            label = { Text(nome, fontSize = 12.sp) }
                        )
                    }
                }
                OutlinedTextField(
                    value = if (vm.semente < 0) "" else vm.semente.toString(),
                    onValueChange = { t -> vm.semente = t.filter { it.isDigit() }.take(10).toLongOrNull() ?: -1L },
                    enabled = !vm.ocupado,
                    label = { Text("Semente (vazio = aleatória)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                    colors = campoCores()
                )
                Text("Núcleos do processador: ${vm.threads}", color = TextoClaro, fontSize = 14.sp)
                Slider(
                    value = vm.threads.toFloat(),
                    onValueChange = { vm.threads = it.roundToInt() },
                    valueRange = 1f..Runtime.getRuntime().availableProcessors().coerceAtLeast(2).toFloat(),
                    enabled = !vm.ocupado,
                    colors = SliderDefaults.colors(thumbColor = Ciano, activeTrackColor = Ciano)
                )
                if (vm.arquivos.ampliadores.size > 1) {
                    Escolha(
                        titulo = "Ampliador",
                        atual = vm.ampliadorEscolhido?.nome ?: "Nenhum",
                        opcoes = vm.arquivos.ampliadores.map { a -> a.nome to { vm.ampliadorEscolhido = a } },
                        habilitado = !vm.ocupado
                    )
                }
            }
        }
    }
}

@Composable
private fun BotaoGerar(vm: ImagemViewModel, motorDisponivel: Boolean) {
    val e = vm.estado
    if (e == EstadoGeracao.Parado) {
        Button(
            onClick = { vm.gerar() },
            enabled = motorDisponivel && vm.modeloEscolhido != null && !vm.melhorando,
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Ciano, contentColor = Fundo1)
        ) {
            Icon(Icons.Outlined.AutoAwesome, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(if (vm.lote > 1) "Gerar ${vm.lote} imagens" else "Gerar imagem", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        }
        return
    }
    Cartao {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val (texto, fracao) = when (e) {
                EstadoGeracao.LiberandoConversa -> "Liberando a memória do modelo de conversa…" to null
                EstadoGeracao.CarregandoModelo -> "Carregando o modelo de imagem… (pode levar um pouco)" to null
                is EstadoGeracao.Gerando -> {
                    val qual = if (e.lote > 1) "Imagem ${e.imagem.coerceAtMost(e.lote)} de ${e.lote}: " else ""
                    (if (e.total > 0) "${qual}passo ${e.passo} de ${e.total}" else "${qual}desenhando…") to
                        (if (e.total > 0) e.passo.toFloat() / e.total else null)
                }
                EstadoGeracao.Finalizando -> "Finalizando a imagem…" to null
                is EstadoGeracao.Copiando ->
                    "Preparando o modelo (só na primeira vez): ${tamanhoLegivel(e.feito)} de ${tamanhoLegivel(e.total)}" to
                        (if (e.total > 0) e.feito.toFloat() / e.total else null)
                is EstadoGeracao.Ampliando ->
                    (if (e.total > 0) "Ampliando: parte ${e.feito} de ${e.total}" else "Ampliando…") to
                        (if (e.total > 0) e.feito.toFloat() / e.total else null)
                EstadoGeracao.Parado -> "" to null
            }
            vm.previa?.let { p ->
                Image(
                    bitmap = p.asImageBitmap(),
                    contentDescription = "Prévia",
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(p.width.toFloat() / p.height)
                        .clip(RoundedCornerShape(12.dp)),
                    contentScale = ContentScale.Fit
                )
            }
            Text(texto, color = TextoClaro, fontSize = 14.sp)
            if (fracao != null) {
                LinearProgressIndicator(
                    progress = { fracao.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                    color = Ciano, trackColor = CianoFraco
                )
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Ciano, trackColor = CianoFraco)
            }
            Explicacao("Pode sair do app: o Hórus continua desenhando e avisa na notificação.")
            OutlinedButton(
                onClick = { vm.cancelar() },
                border = BorderStroke(1.dp, Vermelho.copy(alpha = 0.6f))
            ) { Text("Cancelar", color = Vermelho) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Resultado(vm: ImagemViewModel, onCompartilhar: (File) -> Unit) {
    val f = vm.resultado ?: return
    val bmp: Bitmap? = remember(f) { vm.carregarBitmap(f) }
    Cartao {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "Imagem gerada",
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(bmp.width.toFloat() / bmp.height)
                        .clip(RoundedCornerShape(12.dp)),
                    contentScale = ContentScale.Fit
                )
            }
            if (vm.resultados.size > 1) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(vm.resultados, key = { "lote_" + it.absolutePath }) { r ->
                        Miniatura(vm, r, selecionada = r == f, lado = 56) { vm.mostrar(r) }
                    }
                }
            }
            vm.infoResultado?.let { Explicacao(it) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AcaoResultado(Icons.Outlined.Download, "Galeria") { vm.salvarNaGaleria(f) }
                AcaoResultado(Icons.Filled.Share, "Enviar") { onCompartilhar(f) }
                AcaoResultado(Icons.Outlined.Shuffle, "Variar") { vm.usarComoPartida(f) }
                AcaoResultado(Icons.Outlined.Replay, "Repetir ajustes") { vm.repetirAjustes(f) }
                if (vm.arquivos.ampliadores.isNotEmpty()) {
                    AcaoResultado(Icons.Outlined.OpenInFull, "Ampliar") { vm.ampliar(f) }
                }
                IconButton(onClick = { vm.apagar(f) }, enabled = !vm.ocupado) {
                    Icon(Icons.Filled.Delete, contentDescription = "Apagar", tint = Vermelho)
                }
            }
        }
    }
}

@Composable
private fun AcaoResultado(icone: androidx.compose.ui.graphics.vector.ImageVector, texto: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, border = BorderStroke(1.dp, CianoFraco)) {
        Icon(icone, contentDescription = null, tint = Ciano, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(texto, color = TextoClaro, fontSize = 13.sp)
    }
}

@Composable
private fun Miniatura(vm: ImagemViewModel, f: File, selecionada: Boolean, lado: Int, onClick: () -> Unit) {
    val miniatura: Bitmap? = remember(f) { vm.carregarBitmap(f, maxLado = 160) }
    Box(
        Modifier
            .size(lado.dp)
            .clip(RoundedCornerShape(10.dp))
            .border(if (selecionada) 2.dp else 1.dp, if (selecionada) Ciano else CianoFraco, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
    ) {
        if (miniatura != null) {
            Image(
                bitmap = miniatura.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        }
    }
}

@Composable
private fun Galeria(vm: ImagemViewModel) {
    if (vm.galeria.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Rotulo("Suas imagens (${vm.galeria.size})")
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(vm.galeria, key = { it.absolutePath }) { f ->
                Miniatura(vm, f, selecionada = vm.resultado == f, lado = 84) { vm.mostrar(f) }
            }
        }
    }
}

/** Linha de um arquivo de imagem na tela de Modelos (com botão de apagar). */
@Composable
fun ArquivoImagemItem(arquivo: ModeloImagem, onApagar: () -> Unit) {
    var confirmar by remember { mutableStateOf(false) }
    if (confirmar) {
        AlertDialog(
            onDismissRequest = { confirmar = false },
            title = { Text("Apagar arquivo?") },
            text = { Text("${arquivo.nome} (${tamanhoLegivel(arquivo.tamanhoBytes)}) será apagado da pasta de modelos.") },
            confirmButton = { TextButton(onClick = { confirmar = false; onApagar() }) { Text("Apagar") } },
            dismissButton = { TextButton(onClick = { confirmar = false }) { Text("Cancelar") } },
        )
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Outlined.Image, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(arquivo.nome, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(Amarelo.copy(alpha = 0.18f))
                        .padding(horizontal = 6.dp, vertical = 1.dp)
                ) {
                    Text("Imagem · ${arquivo.tipo.rotulo}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface)
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    tamanhoLegivel(arquivo.tamanhoBytes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        IconButton(onClick = { confirmar = true }) {
            Icon(Icons.Filled.Delete, contentDescription = "Apagar", tint = MaterialTheme.colorScheme.error)
        }
    }
}


// ---------- placa de vídeo e drivers ----------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlacaDeVideo(vm: ImagemViewModel, onImportarDriver: () -> Unit) {
    var aberto by remember { mutableStateOf(false) }
    val trabalhando = vm.trabalhoDrivers != null
    val livre = !trabalhando && !vm.ocupado
    Cartao {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { aberto = !aberto },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Rotulo("Placa de vídeo e drivers")
                    val emUso = when {
                        !vm.usarGpu -> "Usando o processador"
                        vm.driverEscolha == DriversGpu.ESCOLHA_AUTO -> "Automático: ${vm.driverAutomatico()}"
                        vm.driverEscolha == DriversGpu.ID_SISTEMA -> "Driver do sistema"
                        else -> vm.driversInstalados.firstOrNull { it.id == vm.driverEscolha }?.nome ?: vm.driverEscolha
                    }
                    Explicacao((if (vm.nomeGpu.isNotBlank()) vm.nomeGpu + " · " else "") + emUso)
                }
                Text(if (aberto) "Fechar" else "Abrir", color = Ciano, fontSize = 13.sp)
            }

            Button(
                onClick = { vm.procurarMelhorDriver() },
                enabled = livre,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Ciano, contentColor = Fundo1)
            ) {
                Icon(Icons.Outlined.AutoAwesome, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Procurar o melhor driver", fontWeight = FontWeight.SemiBold)
            }
            if (!aberto) {
                Explicacao("Testa o driver do sistema e o processador, baixa do GitHub até 3 drivers feitos para a sua placa (Turnip e Qualcomm, uns 30–60 MB), testa cada um e deixa escolhido o mais rápido que calcula certo.")
            }

            vm.trabalhoDrivers?.let { t ->
                LinearProgressIndicator(Modifier.fillMaxWidth(), color = Ciano)
                Text(t, color = TextoClaro, fontSize = 13.sp)
            }
            vm.avisoDrivers?.let { t ->
                Aviso(t)
                TextButton(onClick = { vm.avisoDrivers = null }) { Text("OK", color = Ciano) }
            }

            if (aberto) {
                Escolha(
                    titulo = "Driver usado ao gerar com a placa de vídeo",
                    atual = when (vm.driverEscolha) {
                        DriversGpu.ESCOLHA_AUTO -> "Automático (${vm.driverAutomatico()})"
                        DriversGpu.ID_SISTEMA -> "Sistema"
                        else -> vm.driversInstalados.firstOrNull { it.id == vm.driverEscolha }?.nome ?: vm.driverEscolha
                    },
                    opcoes = buildList<Pair<String, () -> Unit>> {
                        add("Automático (o mais rápido nos testes)" to { vm.escolherDriver(DriversGpu.ESCOLHA_AUTO) })
                        add("Sistema (o que veio no celular)" to { vm.escolherDriver(DriversGpu.ID_SISTEMA) })
                        vm.driversInstalados.forEach { d -> add(d.nome to { vm.escolherDriver(d.id) }) }
                    },
                    habilitado = livre
                )
                if (vm.processadorMaisRapido() && vm.usarGpu) {
                    Aviso("No último teste o processador foi mais rápido que a placa de vídeo. Vale desligar \"Usar a placa de vídeo\".", cor = Amarelo)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Turbo da placa de vídeo", color = TextoClaro, fontSize = 14.sp)
                        Explicacao("Pede o clock máximo da GPU Adreno enquanto gera. Mais rápido, mas esquenta e gasta bateria; o celular ainda reduz se esquentar demais.")
                    }
                    Switch(
                        checked = vm.turboGpu,
                        onCheckedChange = { if (livre) { vm.turboGpu = it; vm.salvarPreferencias() } },
                        colors = SwitchDefaults.colors(checkedThumbColor = Fundo1, checkedTrackColor = Ciano)
                    )
                }

                Rotulo("Resultados dos testes")
                LinhaTeste(vm, DriversGpu.ID_CPU, "Processador", null, livre)
                LinhaTeste(vm, DriversGpu.ID_SISTEMA, "Sistema", null, livre)
                vm.driversInstalados.forEach { d -> LinhaTeste(vm, d.id, d.nome, d, livre) }

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.carregarCatalogo() }, enabled = livre, border = BorderStroke(1.dp, CianoFraco)) {
                        Icon(Icons.Outlined.Download, contentDescription = null, tint = Ciano)
                        Spacer(Modifier.width(6.dp))
                        Text("Lista do GitHub", color = TextoClaro)
                    }
                    OutlinedButton(onClick = onImportarDriver, enabled = livre, border = BorderStroke(1.dp, CianoFraco)) {
                        Icon(Icons.Outlined.CreateNewFolder, contentDescription = null, tint = Ciano)
                        Spacer(Modifier.width(6.dp))
                        Text("Importar .zip", color = TextoClaro)
                    }
                }
                if (vm.catalogoDrivers.isNotEmpty()) {
                    Rotulo("Drivers para a sua placa (melhores primeiro)")
                    vm.catalogoDrivers.take(12).forEach { d ->
                        val jaTem = vm.driversInstalados.any { it.origem == "${d.repo}/${d.tag}/${d.arquivo}" }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(d.rotulo, color = TextoClaro, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Explicacao("${d.familia} · ${d.repo.substringBefore('/')} · ${tamanhoLegivel(d.tamanho)} · ${d.publicado.take(10)}")
                            }
                            TextButton(onClick = { vm.baixarDriver(d) }, enabled = livre && !jaTem) {
                                Text(if (jaTem) "Baixado" else "Baixar", color = if (jaTem) TextoApagado else Ciano)
                            }
                        }
                    }
                }
                Explicacao("Drivers da comunidade (Mesa Turnip e drivers Qualcomm de outros aparelhos, publicados por K11MCH1 e The412Banner no GitHub), no mesmo formato do Winlator. São experimentais: se a imagem sair estranha, volte para \"Sistema\". Só servem em placas Adreno (Snapdragon).")
            }
        }
    }
}

@Composable
private fun LinhaTeste(vm: ImagemViewModel, id: String, nome: String, driver: DriverGpu?, livre: Boolean) {
    val r = vm.testesDrivers[id]
    val melhor = DriversGpu.melhorGpu(vm.testesDrivers, vm.driversInstalados.map { it.id }.toSet())
    val cor = when {
        r == null -> TextoApagado
        r.utilizavel -> if (melhor?.id == id) Ciano else TextoClaro
        else -> Vermelho
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                (if (melhor?.id == id) "★ " else "") + nome,
                color = TextoClaro, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            Text(r?.resumo() ?: "ainda não testado", color = cor, fontSize = 12.sp)
            if (r != null && r.driverInfo.isNotBlank()) {
                Text(r.driverInfo, color = TextoApagado, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        TextButton(onClick = { vm.testarDriver(id) }, enabled = livre) { Text("Testar", color = Ciano, fontSize = 12.sp) }
        if (driver != null) {
            IconButton(onClick = { vm.removerDriver(driver) }, enabled = livre) {
                Icon(Icons.Filled.Delete, contentDescription = "Apagar driver", tint = TextoApagado)
            }
        }
    }
}

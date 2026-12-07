package com.druk.lmplayground.imagem

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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

@Composable
fun ImagemScreen(
    vm: ImagemViewModel,
    motorDisponivel: Boolean,
    onVoltar: () -> Unit,
    onCompartilhar: (File) -> Unit,
    onAviso: (String) -> Unit,
) {
    LaunchedEffect(vm.aviso) {
        vm.aviso?.let { onAviso(it); vm.aviso = null }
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
                CampoPedido(vm)
                Ajustes(vm)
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

private fun tamanhoLegivel(bytes: Long): String {
    val gb = bytes / (1024.0 * 1024 * 1024)
    return if (gb >= 1) String.format(Locale("pt", "BR"), "%.1f GB", gb)
    else String.format(Locale("pt", "BR"), "%.0f MB", bytes / (1024.0 * 1024))
}

@Composable
private fun SeletorModelo(vm: ImagemViewModel) {
    var aberto by remember { mutableStateOf(false) }
    Cartao {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Rotulo("Modelo de imagem")
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { vm.procurarModelos() }, enabled = !vm.ocupado) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Procurar de novo", tint = TextoApagado)
                }
            }
            if (vm.modelos.isEmpty()) {
                Text(
                    if (vm.procurando) "Procurando na pasta de modelos…"
                    else "Nenhum modelo de imagem na pasta de modelos.\n\n" +
                        "Baixe do Hugging Face um modelo .gguf ou .safetensors " +
                        "(ex.: Stable Diffusion 1.5, SD-Turbo, SDXL-Turbo) e coloque na " +
                        "mesma pasta dos modelos de conversa. Depois toque em ↻.",
                    color = TextoApagado, fontSize = 14.sp
                )
            } else {
                Box {
                    OutlinedButton(
                        onClick = { aberto = true },
                        enabled = !vm.ocupado,
                        modifier = Modifier.fillMaxWidth(),
                        border = BorderStroke(1.dp, CianoFraco)
                    ) {
                        val m = vm.modeloEscolhido
                        Text(
                            if (m == null) "Escolher modelo" else "${m.nome}  ·  ${tamanhoLegivel(m.tamanhoBytes)}",
                            color = TextoClaro, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                    DropdownMenu(expanded = aberto, onDismissRequest = { aberto = false }) {
                        vm.modelos.forEach { m ->
                            DropdownMenuItem(
                                text = { Text("${m.nome}  ·  ${tamanhoLegivel(m.tamanhoBytes)}") },
                                onClick = { vm.escolherModelo(m); aberto = false }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun campoCores() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = TextoClaro,
    unfocusedTextColor = TextoClaro,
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
            }
            if (vm.melhorando) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Ciano, trackColor = CianoFraco)
            }
            Text(
                "Escreva em português: \"Melhorar pedido\" usa o modelo de conversa para traduzir " +
                    "e detalhar em inglês, que é o que os modelos de imagem entendem melhor.",
                color = TextoApagado, fontSize = 12.sp
            )
        }
    }
}

@Composable
private fun Ajustes(vm: ImagemViewModel) {
    var avancado by remember { mutableStateOf(false) }
    Cartao {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Rotulo("Tamanho")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(256, 384, 512, 768).forEach { t ->
                    FilterChip(
                        selected = vm.tamanho == t,
                        onClick = { if (!vm.ocupado) vm.tamanho = t },
                        label = { Text("$t") }
                    )
                }
            }
            Text("Passos: ${vm.passos}", color = TextoClaro, fontSize = 14.sp)
            Slider(
                value = vm.passos.toFloat(),
                onValueChange = { vm.passos = it.roundToInt() },
                valueRange = 1f..40f,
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
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("euler_a" to "Euler a", "euler" to "Euler", "dpm++2m" to "DPM++ 2M", "lcm" to "LCM").forEach { (id, nome) ->
                        FilterChip(
                            selected = vm.metodo == id,
                            onClick = { if (!vm.ocupado) vm.metodo = id },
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
            Text("Gerar imagem", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        }
        return
    }
    Cartao {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val (texto, fracao) = when (e) {
                EstadoGeracao.LiberandoConversa -> "Liberando a memória do modelo de conversa…" to null
                EstadoGeracao.CarregandoModelo -> "Carregando o modelo de imagem… (pode levar um pouco)" to null
                is EstadoGeracao.Gerando ->
                    (if (e.total > 0) "Desenhando: passo ${e.passo} de ${e.total}" else "Desenhando…") to
                        (if (e.total > 0) e.passo.toFloat() / e.total else null)
                EstadoGeracao.Finalizando -> "Finalizando a imagem…" to null
                EstadoGeracao.Parado -> "" to null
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
            OutlinedButton(
                onClick = { vm.cancelar() },
                border = BorderStroke(1.dp, Vermelho.copy(alpha = 0.6f))
            ) { Text("Cancelar", color = Vermelho) }
        }
    }
}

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
            vm.infoResultado?.let { Text(it, color = TextoApagado, fontSize = 12.sp) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.salvarNaGaleria(f) }, border = BorderStroke(1.dp, CianoFraco)) {
                    Icon(Icons.Outlined.Download, contentDescription = null, tint = Ciano, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp)); Text("Galeria", color = TextoClaro)
                }
                OutlinedButton(onClick = { onCompartilhar(f) }, border = BorderStroke(1.dp, CianoFraco)) {
                    Icon(Icons.Filled.Share, contentDescription = null, tint = Ciano, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp)); Text("Enviar", color = TextoClaro)
                }
                IconButton(onClick = { vm.apagar(f) }) {
                    Icon(Icons.Filled.Delete, contentDescription = "Apagar", tint = Vermelho)
                }
            }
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
                val miniatura: Bitmap? = remember(f) { vm.carregarBitmap(f, maxLado = 160) }
                Box(
                    Modifier
                        .size(84.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .border(
                            if (vm.resultado == f) 2.dp else 1.dp,
                            if (vm.resultado == f) Ciano else CianoFraco,
                            RoundedCornerShape(10.dp)
                        )
                        .clickable { vm.mostrar(f) }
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
        }
    }
}

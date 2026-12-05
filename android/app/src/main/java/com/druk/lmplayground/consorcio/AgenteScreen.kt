@file:OptIn(ExperimentalMaterial3Api::class)

package com.druk.lmplayground.consorcio

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

data class MensagemAgente(val doUsuario: Boolean, val texto: String)

private val Azul = Color(0xFF4DA3FF)
private val Ciano = Color(0xFF7FE3FF)
private val Fundo1 = Color(0xFF050A14)
private val Fundo2 = Color(0xFF08121F)

private val EXEMPLOS = listOf(
    "grupo 6907 carta 140 mil 90 meses 30% embutido",
    "100 mil na mão com 30% embutido",
    "lista os prazos da carta de 100 mil",
    "carta 48 mil 80 meses 30% embutido e 20% do bolso",
    "me lembra amanhã às 10 horas reunião com o fulano",
)

private fun copiar(contexto: Context, texto: String) {
    val cm = contexto.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("simulacao", texto))
    Toast.makeText(contexto, "Copiado", Toast.LENGTH_SHORT).show()
}

@Composable
fun AgenteScreen(
    mensagens: List<MensagemAgente>,
    onEnviar: (String) -> Unit,
    onLimpar: () -> Unit,
    onVoltar: () -> Unit,
    opcoes: List<String> = emptyList(),
    historico: List<ItemHistorico> = emptyList(),
    onFalar: () -> Unit = {},
    onApagarItem: (Long) -> Unit = {},
    onApagarTudo: () -> Unit = {},
) {
    var texto by remember { mutableStateOf("") }
    val escolhidas = remember { mutableStateListOf<String>() }
    var verHistorico by remember { mutableStateOf(false) }
    var itemParaApagar by remember { mutableStateOf<Long?>(null) }
    var etapaApagarTudo by remember { mutableStateOf(0) }

    LaunchedEffect(opcoes) { escolhidas.clear() }
    val listState = rememberLazyListState()
    val contexto = LocalContext.current

    LaunchedEffect(mensagens.size) {
        if (mensagens.isNotEmpty()) listState.animateScrollToItem(mensagens.size - 1)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Fundo1, Fundo2)))
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(Color(0x6638BDF8), Color.Transparent),
                        center = Offset.Infinite,
                        radius = 1100f,
                    )
                )
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onVoltar) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Voltar",
                        tint = Color.White,
                    )
                }
                Text(
                    text = "Agente IA · Simulador",
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { verHistorico = true }) { Text("Histórico", color = Ciano) }
                TextButton(onClick = onLimpar) { Text("Limpar", color = Ciano) }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (mensagens.isEmpty()) {
                    item {
                        Text(
                            text = "Escreva o pedido do cliente do seu jeito. Eu valido o grupo, " +
                                "o prazo e a carta nas tabelas e calculo o lance. " +
                                "Toque em um exemplo abaixo para começar.",
                            color = Color(0xFFB9D9F5),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                itemsIndexed(mensagens) { _, m ->
                    Balao(m = m, onCopiar = { copiar(contexto, m.texto) })
                }
            }

            if (opcoes.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (op in opcoes) {
                        val marcada = op in escolhidas
                        Surface(
                            onClick = { if (marcada) escolhidas.remove(op) else escolhidas.add(op) },
                            shape = RoundedCornerShape(16.dp),
                            color = if (marcada) Color(0xFF38BDF8) else Color(0x2238BDF8),
                            border = BorderStroke(1.dp, Color(0x554DA3FF)),
                        ) {
                            Text(
                                text = op,
                                color = if (marcada) Color(0xFF04121F) else Ciano,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }
                    Surface(
                        onClick = {
                            if (escolhidas.isNotEmpty()) onEnviar(escolhidas.joinToString(" e "))
                        },
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0xFF1E6B3A),
                    ) {
                        Text(
                            text = "Confirmar",
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (ex in EXEMPLOS) {
                    Surface(
                        onClick = { texto = ex },
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0x2238BDF8),
                        border = BorderStroke(1.dp, Color(0x554DA3FF)),
                    ) {
                        Text(
                            text = ex,
                            color = Ciano,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = texto,
                    onValueChange = { texto = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Ex.: grupo 6907 carta 140 mil 90 meses", color = Color(0x99B9D9F5)) },
                    shape = RoundedCornerShape(24.dp),
                    maxLines = 4,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = Ciano,
                        unfocusedBorderColor = Color(0x884DA3FF),
                        cursorColor = Ciano,
                    ),
                )
                TextButton(onClick = onFalar) { Text("Falar", color = Ciano) }
                Button(
                    onClick = {
                        onEnviar(texto)
                        texto = ""
                    },
                    enabled = texto.isNotBlank(),
                    shape = RoundedCornerShape(24.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF38BDF8),
                        contentColor = Color(0xFF04121F),
                    ),
                    modifier = Modifier.shadow(
                        elevation = 14.dp,
                        shape = RoundedCornerShape(24.dp),
                        ambientColor = Ciano,
                        spotColor = Ciano,
                    ),
                ) {
                    Text("Enviar")
                }
            }
        }
    }

    if (verHistorico) {
        AlertDialog(
            onDismissRequest = { verHistorico = false },
            title = { Text("Histórico (só neste celular)") },
            text = {
                if (historico.isEmpty()) {
                    Text("Nada salvo ainda.")
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                        items(historico, key = { it.id }) { item ->
                            Column(modifier = Modifier.padding(bottom = 14.dp)) {
                                Text(item.pedido, fontWeight = FontWeight.Bold, maxLines = 2)
                                Text(item.resposta, maxLines = 6, style = MaterialTheme.typography.bodySmall)
                                Row {
                                    TextButton(onClick = { copiar(contexto, item.resposta) }) { Text("Copiar") }
                                    TextButton(onClick = { itemParaApagar = item.id }) { Text("Apagar") }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { verHistorico = false }) { Text("Fechar") } },
            dismissButton = {
                if (historico.isNotEmpty()) {
                    TextButton(onClick = { etapaApagarTudo = 1 }) { Text("Apagar tudo") }
                }
            },
        )
    }

    val apagar = itemParaApagar
    if (apagar != null) {
        AlertDialog(
            onDismissRequest = { itemParaApagar = null },
            title = { Text("Apagar esta simulação?") },
            text = { Text("Ela some do histórico deste celular.") },
            confirmButton = {
                TextButton(onClick = {
                    onApagarItem(apagar)
                    itemParaApagar = null
                }) { Text("Sim, apagar") }
            },
            dismissButton = { TextButton(onClick = { itemParaApagar = null }) { Text("Não") } },
        )
    }

    if (etapaApagarTudo == 1) {
        AlertDialog(
            onDismissRequest = { etapaApagarTudo = 0 },
            title = { Text("Apagar todo o histórico?") },
            text = { Text("Todas as simulações e lembretes salvos aqui serão apagados.") },
            confirmButton = { TextButton(onClick = { etapaApagarTudo = 2 }) { Text("Continuar") } },
            dismissButton = { TextButton(onClick = { etapaApagarTudo = 0 }) { Text("Cancelar") } },
        )
    }
    if (etapaApagarTudo == 2) {
        AlertDialog(
            onDismissRequest = { etapaApagarTudo = 0 },
            title = { Text("Tem certeza?") },
            text = { Text("Isso não pode ser desfeito.") },
            confirmButton = {
                TextButton(onClick = {
                    onApagarTudo()
                    etapaApagarTudo = 0
                    verHistorico = false
                }) { Text("Apagar definitivamente") }
            },
            dismissButton = { TextButton(onClick = { etapaApagarTudo = 0 }) { Text("Não apagar") } },
        )
    }
}

@Composable
private fun Balao(m: MensagemAgente, onCopiar: () -> Unit) {
    val usuario = m.doUsuario
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = if (usuario) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = if (usuario) Color(0xFF9BD3FF) else Color(0xFF0E1D33),
            border = if (usuario) null else BorderStroke(1.dp, Color(0x554DA3FF)),
            modifier = Modifier.widthIn(max = 340.dp),
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                SelectionContainer {
                    Text(
                        text = m.texto,
                        color = if (usuario) Color(0xFF04121F) else Color(0xFFE6F2FF),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (!usuario) {
                    TextButton(onClick = onCopiar) { Text("Copiar", color = Ciano) }
                }
            }
        }
    }
}

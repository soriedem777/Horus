package com.druk.lmplayground.imagem

import android.content.Context
import android.net.Uri
import com.druk.lmplayground.storage.StorageDocuments
import com.druk.lmplayground.storage.StoragePreferences
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream

/** Um arquivo de modelo de imagem encontrado na pasta de modelos. */
data class ModeloImagem(
    val nome: String,
    val tamanhoBytes: Long,
    val uri: Uri,
) {
    /** Modelos "turbo"/"lightning"/"lcm" geram bem com poucos passos e CFG baixo. */
    val rapido: Boolean
        get() = nome.lowercase().let { n ->
            listOf("turbo", "lightning", "lcm", "hyper", "schnell", "flash").any { it in n }
        }
}

/**
 * Procura modelos de imagem na mesma pasta dos modelos de conversa.
 *
 * - `.safetensors` e `.ckpt`: sempre tratados como imagem (o Hórus só usa
 *   `.gguf` para conversa).
 * - `.gguf`: lê o cabeçalho. Modelos de conversa sempre têm
 *   `general.architecture` com uma arquitetura de texto; os de imagem não têm
 *   essa chave (convertidos pelo stable-diffusion.cpp) ou usam uma
 *   arquitetura de imagem (sd1, sdxl, flux...).
 */
object ModelosImagem {

    private const val PREFS = "modelos_imagem"

    private val ARQUITETURAS_IMAGEM = setOf(
        "sd1", "sd2", "sdxl", "sd3", "flux", "flux2", "chroma", "aura", "auraflow",
        "hidream", "lumina2", "cosmos", "ltxv", "hyvid", "wan", "qwen_image",
        "stable-diffusion", "stable_diffusion", "z_image", "zimage",
    )

    fun listar(context: Context): List<ModeloImagem> {
        val prefs = StoragePreferences(context)
        val tree = prefs.modelStorageUri ?: return emptyList()
        val pasta = StorageDocuments.fromStorageUri(context, tree) ?: return emptyList()
        val cache = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val achados = mutableListOf<ModeloImagem>()
        for (f in pasta.listFiles()) {
            val nome = f.name ?: continue
            val baixo = nome.lowercase()
            val tamanho = f.length()
            if (tamanho < 10L * 1024 * 1024) continue // pequeno demais para um modelo
            val ehImagem = when {
                baixo.endsWith(".safetensors") || baixo.endsWith(".ckpt") -> true
                baixo.endsWith(".gguf") -> {
                    if (baixo.contains("mmproj")) false else {
                        val chave = "$nome|$tamanho"
                        if (cache.contains(chave)) {
                            cache.getBoolean(chave, false)
                        } else {
                            val r = try {
                                context.contentResolver.openInputStream(f.uri)?.use { ggufEhImagem(it) } ?: false
                            } catch (_: Throwable) {
                                false
                            }
                            cache.edit().putBoolean(chave, r).apply()
                            r
                        }
                    }
                }
                else -> false
            }
            if (ehImagem) achados += ModeloImagem(nome, tamanho, f.uri)
        }
        return achados.sortedBy { it.nome.lowercase() }
    }

    /** Lê só o começo do GGUF até achar (ou não) `general.architecture`. */
    internal fun ggufEhImagem(entrada: InputStream): Boolean {
        val dados = DataInputStream(BufferedInputStream(entrada, 64 * 1024))
        val leitor = LeitorLE(dados, limite = 32L * 1024 * 1024)
        return try {
            val magic = leitor.bytes(4)
            if (String(magic, Charsets.US_ASCII) != "GGUF") return false
            val versao = leitor.u32()
            if (versao < 2) return false
            leitor.u64() // número de tensores
            val nKv = leitor.u64()
            for (i in 0 until nKv) {
                val chave = leitor.texto()
                val tipo = leitor.u32().toInt()
                if (chave == "general.architecture" && tipo == TIPO_STRING) {
                    val arq = leitor.texto().lowercase()
                    return arq in ARQUITETURAS_IMAGEM
                }
                leitor.pular(tipo)
            }
            // Nenhuma arquitetura declarada: arquivo convertido pelo stable-diffusion.cpp.
            true
        } catch (_: LimiteExcedido) {
            false
        } catch (_: EOFException) {
            false
        }
    }

    private const val TIPO_STRING = 8
    private const val TIPO_ARRAY = 9

    private class LimiteExcedido : RuntimeException()

    private class LeitorLE(private val d: DataInputStream, private val limite: Long) {
        private var lidos = 0L

        private fun conta(n: Long) {
            lidos += n
            if (lidos > limite) throw LimiteExcedido()
        }

        fun bytes(n: Int): ByteArray {
            conta(n.toLong())
            val b = ByteArray(n)
            d.readFully(b)
            return b
        }

        fun u32(): Long {
            conta(4)
            val b = ByteArray(4); d.readFully(b)
            return (b[0].toLong() and 0xff) or ((b[1].toLong() and 0xff) shl 8) or
                ((b[2].toLong() and 0xff) shl 16) or ((b[3].toLong() and 0xff) shl 24)
        }

        fun u64(): Long {
            val baixo = u32()
            val alto = u32()
            return baixo or (alto shl 32)
        }

        fun texto(): String {
            val n = u64()
            if (n < 0 || n > 1_000_000) throw LimiteExcedido()
            return String(bytes(n.toInt()), Charsets.UTF_8)
        }

        fun descartar(n: Long) {
            conta(n)
            var falta = n
            while (falta > 0) {
                val s = d.skip(falta)
                if (s <= 0) {
                    d.readByte()
                    falta -= 1
                } else {
                    falta -= s
                }
            }
        }

        private fun tamanhoFixo(tipo: Int): Int = when (tipo) {
            0, 1, 7 -> 1
            2, 3 -> 2
            4, 5, 6 -> 4
            10, 11, 12 -> 8
            else -> -1
        }

        fun pular(tipo: Int) {
            when (tipo) {
                TIPO_STRING -> { val n = u64(); descartar(n) }
                TIPO_ARRAY -> {
                    val sub = u32().toInt()
                    val n = u64()
                    if (sub == TIPO_STRING) {
                        for (i in 0 until n) { val k = u64(); descartar(k) }
                    } else {
                        val t = tamanhoFixo(sub)
                        if (t < 0) throw LimiteExcedido()
                        descartar(n * t)
                    }
                }
                else -> {
                    val t = tamanhoFixo(tipo)
                    if (t < 0) throw LimiteExcedido()
                    descartar(t.toLong())
                }
            }
        }
    }
}

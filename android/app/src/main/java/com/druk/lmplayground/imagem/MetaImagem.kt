package com.druk.lmplayground.imagem

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Pedido e ajustes de uma imagem, guardados num .json ao lado do .png.
 * Servem para "Repetir ajustes" e para lembrar como a imagem foi feita.
 */
data class MetaImagem(
    val prompt: String,
    val negativo: String,
    val largura: Int,
    val altura: Int,
    val passos: Int,
    val cfg: Float,
    val semente: Long,
    val metodo: String,
    val modelo: String,
    val forca: Float? = null,
    val loras: List<String> = emptyList(),
    val ampliada: Boolean = false,
    val estilo: String = "LIVRE",
    val agenda: String = "",
    val altaDefinicao: Boolean = false,
) {
    fun paraJson(): String = JSONObject().apply {
        put("prompt", prompt)
        put("negativo", negativo)
        put("largura", largura)
        put("altura", altura)
        put("passos", passos)
        put("cfg", cfg.toDouble())
        put("semente", semente)
        put("metodo", metodo)
        put("modelo", modelo)
        forca?.let { put("forca", it.toDouble()) }
        put("loras", JSONArray(loras))
        put("ampliada", ampliada)
        put("estilo", estilo)
        put("agenda", agenda)
        put("alta_definicao", altaDefinicao)
    }.toString()

    companion object {
        fun deJson(texto: String): MetaImagem? = try {
            val o = JSONObject(texto)
            MetaImagem(
                prompt = o.optString("prompt"),
                negativo = o.optString("negativo"),
                largura = o.optInt("largura", 512),
                altura = o.optInt("altura", 512),
                passos = o.optInt("passos", 20),
                cfg = o.optDouble("cfg", 7.0).toFloat(),
                semente = o.optLong("semente", -1),
                metodo = o.optString("metodo", "euler_a"),
                modelo = o.optString("modelo"),
                forca = if (o.has("forca")) o.optDouble("forca").toFloat() else null,
                loras = o.optJSONArray("loras")?.let { a -> List(a.length()) { a.optString(it) } } ?: emptyList(),
                ampliada = o.optBoolean("ampliada", false),
                estilo = o.optString("estilo", "LIVRE"),
                agenda = o.optString("agenda", ""),
                altaDefinicao = o.optBoolean("alta_definicao", false),
            )
        } catch (_: Throwable) {
            null
        }

        fun daImagem(png: File): MetaImagem? {
            val f = File(png.parentFile, png.name.removeSuffix(".png") + ".json")
            return if (f.exists()) try { deJson(f.readText()) } catch (_: Throwable) { null } else null
        }

        /** Em lote, cada imagem usa semente + índice. */
        fun comIndice(json: String, indice: Int): String {
            if (indice == 0) return json
            return try {
                val o = JSONObject(json)
                val s = o.optLong("semente", -1)
                if (s >= 0) o.put("semente", s + indice)
                o.toString()
            } catch (_: Throwable) {
                json
            }
        }

        fun marcarAmpliada(json: String, largura: Int, altura: Int): String = try {
            JSONObject(json).put("ampliada", true).put("largura", largura).put("altura", altura).toString()
        } catch (_: Throwable) {
            json
        }
    }
}

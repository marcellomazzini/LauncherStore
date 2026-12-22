package br.tvindoor.app

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Últimos posts de uma conta profissional do Instagram (API oficial, com login do Instagram).
 * O código de acesso vale 60 dias; a TV renova sozinha a cada semana.
 */
class Posts(private val ctx: Context, private val media: File, private val cfg: () -> JSONObject) {
    private val listaFile = File(ctx.filesDir, "posts.json")
    private val chaveFile = File(ctx.filesDir, "posts-chave.json")
    private val base = "https://graph.instagram.com"
    @Volatile private var fase = "parado"
    @Volatile private var msg = ""
    @Volatile private var tentou = 0L
    @Volatile private var rodando = false
    @Volatile private var pedido = ""

    private class Falha(m: String) : Exception(m)

    private fun le(f: File) = try { JSONObject(f.readText()) } catch (e: Exception) { JSONObject() }
    fun chave(): String = le(chaveFile).optString("t")
    fun salvaChave(k: String) {
        if (k.isBlank()) { chaveFile.delete(); listaFile.delete() }
        else chaveFile.writeText(JSONObject().put("t", k.trim()).put("quando", System.currentTimeMillis()).toString())
        tentou = 0; msg = ""; fase = "parado"
    }

    fun estado(): JSONObject {
        val s = le(listaFile)
        return JSONObject().put("fase", fase).put("msg", msg).put("chave", chave().isNotEmpty()).put("quando", s.optLong("quando"))
            .put("conta", s.optString("conta")).put("itens", s.optJSONArray("itens") ?: JSONArray())
    }

    private fun conf() = cfg().optJSONObject("posts") ?: JSONObject()
    private fun forma(p: JSONObject) = p.optInt("qtd", 10).toString() + p.optString("tipo")

    fun tique() {
        val p = conf()
        if (!p.optBoolean("on") || chave().isEmpty()) return
        if (System.currentTimeMillis() - tentou >= 15 * 60_000L || (pedido.isNotEmpty() && pedido != forma(p))) agora()
    }

    fun agora() {
        synchronized(this) { if (rodando) return; rodando = true }
        tentou = System.currentTimeMillis()
        Thread {
            try { fase = "lendo"; msg = ""; sincroniza(); fase = "ok" }
            catch (e: Falha) { fase = "erro"; msg = e.message ?: "Erro" }
            catch (e: Throwable) { fase = "erro"; msg = "Sem internet ou Instagram fora do ar. A TV continua com os posts que já baixou." }
            finally { rodando = false }
        }.start()
    }

    private fun pede(caminho: String): JSONObject {
        val c = URL(base + caminho + (if (caminho.contains('?')) "&" else "?") + "access_token=" + URLEncoder.encode(chave(), "UTF-8")).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 30000
        val code = c.responseCode
        if (code !in 200..299) {
            val e = try { JSONObject(c.errorStream?.bufferedReader()?.readText() ?: "").optJSONObject("error") } catch (x: Exception) { null }
            throw Falha(when {
                e?.optInt("code") == 190 -> "O código de acesso venceu ou é inválido. Gere outro e cole aqui."
                e?.optInt("code") == 10 || e?.optInt("code") == 200 -> "O código não tem permissão para ler os posts desta conta."
                e?.optInt("code") == 4 || code == 429 -> "O Instagram pediu para esperar. A TV tenta de novo sozinha."
                else -> "O Instagram respondeu com erro $code."
            })
        }
        return JSONObject(c.inputStream.bufferedReader().use { it.readText() })
    }

    private fun renova() {
        val k = le(chaveFile)
        if (System.currentTimeMillis() - k.optLong("quando") < 7 * 86400_000L) return
        try {
            val t = pede("/refresh_access_token?grant_type=ig_refresh_token").optString("access_token")
            // Se a pessoa trocou o código enquanto isso, o dela vale.
            if (t.isNotEmpty() && chave() == k.optString("t")) chaveFile.writeText(JSONObject().put("t", t).put("quando", System.currentTimeMillis()).toString())
        } catch (e: Exception) { }
    }

    private fun baixa(url: String, f: File) {
        if (f.exists()) return
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 60000
        if (c.responseCode !in 200..299) throw Falha("O Instagram não entregou um arquivo.")
        if (c.contentLength > ctx.filesDir.usableSpace - 200_000_000L) throw Falha("A TV está sem espaço para os posts.")
        val tmp = File(media, f.name + ".part")
        try {
            c.inputStream.use { e -> FileOutputStream(tmp).use { s -> e.copyTo(s, 65536) } }
            if (!tmp.renameTo(f)) throw Falha("Não foi possível gravar na TV.")
        } finally { tmp.delete() }
    }

    private fun sincroniza() {
        renova()
        val p = conf()
        val forma = forma(p)
        val dono = chave()
        val conta = pede("/me?fields=username").optString("username")
        val a = pede("/me/media?fields=id,caption,media_type,media_url,thumbnail_url,timestamp&limit=50").optJSONArray("data") ?: JSONArray()
        val tipo = p.optString("tipo", "ambos")
        val itens = JSONArray()
        var i = 0
        while (i < a.length() && itens.length() < p.optInt("qtd", 10).coerceIn(1, 20)) {
            val m = a.getJSONObject(i++)
            val u = m.optString("media_url") // vem vazio quando o post tem música ou vídeo protegido
            val video = m.optString("media_type") == "VIDEO" || Regex("\\.mp4(\\?|$)").containsMatchIn(u)
            if (u.isEmpty() || (tipo == "fotos" && video) || (tipo == "videos" && !video)) continue
            val id = m.getString("id").replace(Regex("[^0-9A-Za-z_]"), "")
            val f = File(media, "insta-$id." + if (video) "mp4" else "jpg")
            baixa(u, f)
            val o = JSONObject().put("id", "i$id").put("t", if (video) "video" else "foto").put("nome", m.optString("caption").replace(Regex("\\s+"), " ").take(60).ifEmpty { "Post do Instagram" })
                .put("url", "/media/" + f.name).put("legenda", m.optString("caption").take(600)).put("data", m.optString("timestamp").take(10))
            if (video) {
                val c = File(media, "insta-$id-capa.jpg")
                if (m.optString("thumbnail_url").isNotEmpty()) try { baixa(m.getString("thumbnail_url"), c); o.put("thumb", "/media/" + c.name) } catch (e: Exception) { }
                try {
                    val r = MediaMetadataRetriever(); r.setDataSource(f.path)
                    val n = { k: Int -> r.extractMetadata(k)?.toIntOrNull() ?: 0 }
                    val gira = n(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0
                    val w = n(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH); val h = n(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    o.put("w", if (gira) h else w).put("h", if (gira) w else h); r.release()
                } catch (e: Throwable) { }
            } else {
                val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(f.path, b); o.put("w", b.outWidth).put("h", b.outHeight)
            }
            itens.put(o)
        }
        if (chave() != dono && le(chaveFile).optString("t").isEmpty()) return
        val novo = File(ctx.filesDir, "posts.novo")
        novo.writeText(JSONObject().put("quando", System.currentTimeMillis()).put("conta", conta).put("itens", itens).toString())
        novo.renameTo(listaFile)
        pedido = forma
        val usados = listaFile.readText()
        media.listFiles()?.forEach { if (it.name.startsWith("insta-") && !usados.contains(it.name) && System.currentTimeMillis() - it.lastModified() > 600_000) it.delete() }
        if (itens.length() == 0) throw Falha("Nenhum post desse tipo foi encontrado nesta conta.")
    }
}

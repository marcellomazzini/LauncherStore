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
class Posts(private val ctx: Context, private val midia: Midia, private val cfg: () -> JSONObject) {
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

    /** O feed só é baixado quando alguém usa: no lugar do conteúdo ou em um quadro das telas divididas. */
    private fun usa(): Boolean {
        val c = cfg()
        if (c.optJSONObject("posts")?.optBoolean("on") == true) return true
        val q = c.optJSONObject("div")?.optJSONObject("q")
        return c.optString("tema") == "dividida" && listOf("lado", "rod").any { q?.optJSONObject(it)?.optString("tipo") == "posts" }
    }

    private val capas = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val CAMPOS = "id,caption,media_type,media_url,thumbnail_url,permalink,timestamp"

    private fun resumo(m: JSONObject): JSONObject {
        val u = m.optString("media_url")
        val capa = m.optString("thumbnail_url").ifEmpty { if (m.optString("media_type") == "VIDEO") "" else u }
        if (capa.isNotEmpty()) capas[m.getString("id")] = capa
        return JSONObject().put("id", m.getString("id")).put("t", when (m.optString("media_type")) { "VIDEO" -> "video"; "CAROUSEL_ALBUM" -> "album"; else -> "foto" })
            .put("legenda", m.optString("caption").replace(Regex("\\s+"), " ").take(80)).put("data", m.optString("timestamp").take(10)).put("capa", capa.isNotEmpty())
            .put("serve", u.isNotEmpty() || m.optString("media_type") == "CAROUSEL_ALBUM")
    }

    /** Página do feed para escolher no painel. */
    fun pagina(depois: String): JSONObject = try {
        val j = pede("/me/media?fields=$CAMPOS&limit=24" + if (depois.isEmpty()) "" else "&after=" + URLEncoder.encode(depois, "UTF-8"))
        val a = j.optJSONArray("data") ?: JSONArray()
        JSONObject().put("itens", JSONArray().apply { for (i in 0 until a.length()) put(resumo(a.getJSONObject(i))) })
            .put("depois", if (j.optJSONObject("paging")?.has("next") == true) j.getJSONObject("paging").optJSONObject("cursors")?.optString("after") ?: "" else "")
    } catch (e: Falha) { JSONObject().put("error", e.message) } catch (e: Exception) { JSONObject().put("error", "Sem internet ou Instagram fora do ar.") }

    /** Miniatura do post, buscada pela TV: o navegador do celular pode ser barrado pelo Instagram. */
    fun capa(id: String): ByteArray? = try {
        val c = URL(capas[id] ?: "").openConnection() as HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 20000
        if (c.responseCode in 200..299 && c.contentLength < 6_000_000) c.inputStream.use { it.readBytes() } else null
    } catch (e: Exception) { null }

    private var ultimo = 0L
    @Synchronized private fun nomeNovo(slot: String, ext: String): String {
        ultimo = maxOf(System.currentTimeMillis(), ultimo + 1)
        return "$slot-$ultimo-${(100..999).random()}.$ext"
    }

    /** Baixa posts escolhidos, por id ou link, e devolve itens prontos para a lista de conteúdo. */
    fun pega(ref: String): JSONObject = try {
        val codigo = Regex("instagram\\.com/(?:[^/?#]+/)?(?:p|reel|reels|tv)/([A-Za-z0-9_-]+)").find(ref)?.groupValues?.get(1)
        val m: JSONObject = if (codigo == null) {
            if (!Regex("\\d{5,30}|[0-9]{1,30}").matches(ref)) throw Falha("Cole o link de um post, como instagram.com/p/...")
            pede("/$ref?fields=$CAMPOS")
        } else {
            var achou: JSONObject? = null
            var depois = ""
            for (n in 0 until 10) {
                val j = pede("/me/media?fields=$CAMPOS&limit=100" + if (depois.isEmpty()) "" else "&after=" + URLEncoder.encode(depois, "UTF-8"))
                val a = j.optJSONArray("data") ?: break
                achou = (0 until a.length()).map { a.getJSONObject(it) }.firstOrNull { Regex("/(?:p|reel|reels|tv)/" + Regex.escape(codigo) + "(/|$|\\?)").containsMatchIn(it.optString("permalink")) }
                if (achou != null || j.optJSONObject("paging")?.has("next") != true) break
                depois = j.getJSONObject("paging").optJSONObject("cursors")?.optString("after") ?: break
            }
            achou ?: throw Falha("Post não encontrado. O link precisa ser da conta ligada a esta TV.")
        }
        val partes = ArrayList<JSONObject>()
        if (m.optString("media_type") == "CAROUSEL_ALBUM") {
            val f = pede("/" + m.getString("id") + "/children?fields=id,media_type,media_url,thumbnail_url").optJSONArray("data") ?: JSONArray()
            for (i in 0 until f.length()) partes.add(f.getJSONObject(i))
        }
        if (partes.isEmpty()) partes.add(m)
        val nome = m.optString("caption").replace(Regex("\\s+"), " ").take(60).ifEmpty { "Post do Instagram" }
        val itens = JSONArray()
        for (x in partes) {
            val u = x.optString("media_url")
            if (u.isEmpty()) continue
            val video = ehVideo(x)
            val f = baixa(u, nomeNovo(if (video) "video" else "foto", if (video) "mp4" else "jpg"))
            val o = JSONObject().put("t", if (video) "video" else "foto").put("nome", nome).put("url", "/media/" + f.name).put("legenda", m.optString("caption").take(600))
            if (!video) o.put("thumb", "/media/" + f.name)
            else if (x.optString("thumbnail_url").isNotEmpty()) try { o.put("thumb", "/media/" + baixa(x.getString("thumbnail_url"), nomeNovo("mini", "jpg")).name) } catch (e: Exception) { }
            medidas(f, video, o)
            itens.put(o)
        }
        if (itens.length() == 0) throw Falha("O Instagram não libera este post. Acontece com vídeos que usam música protegida.")
        JSONObject().put("itens", itens)
    } catch (e: Falha) { JSONObject().put("error", e.message) } catch (e: Exception) { JSONObject().put("error", "Sem internet ou Instagram fora do ar.") }

    private fun ehVideo(m: JSONObject) = m.optString("media_type") == "VIDEO" || Regex("\\.mp4(\\?|$)").containsMatchIn(m.optString("media_url"))

    private fun medidas(f: File, video: Boolean, o: JSONObject) {
        if (!video) {
            val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, b); o.put("w", b.outWidth).put("h", b.outHeight)
            return
        }
        try {
            val r = MediaMetadataRetriever(); r.setDataSource(f.path)
            val n = { k: Int -> r.extractMetadata(k)?.toIntOrNull() ?: 0 }
            val gira = n(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0
            val w = n(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH); val h = n(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            o.put("w", if (gira) h else w).put("h", if (gira) w else h); r.release()
        } catch (e: Throwable) { }
    }

    private fun conf() = cfg().optJSONObject("posts") ?: JSONObject()
    private fun forma(p: JSONObject) = p.optInt("qtd", 10).toString() + p.optString("tipo")

    fun tique() {
        val p = conf()
        if (!usa() || chave().isEmpty()) return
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

    private fun baixa(url: String, nome: String): File {
        midia.acha(nome).let { if (it.exists()) return it }
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 60000
        if (c.responseCode !in 200..299) throw Falha("O Instagram não entregou um arquivo.")
        if (c.contentLength > midia.livrePara(nome) - Midia.FOLGA) throw Falha("A TV está sem espaço para os posts.")
        val tmp = midia.novo(nome)
        try {
            c.inputStream.use { e -> FileOutputStream(tmp).use { s -> e.copyTo(s, 65536) } }
            return midia.fecha(tmp, nome) ?: throw Falha("Não foi possível gravar na TV.")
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
            val video = ehVideo(m)
            if (u.isEmpty() || (tipo == "fotos" && video) || (tipo == "videos" && !video)) continue
            val id = m.getString("id").replace(Regex("[^0-9A-Za-z_]"), "")
            val f = baixa(u, "insta-$id." + if (video) "mp4" else "jpg")
            val o = JSONObject().put("id", "i$id").put("t", if (video) "video" else "foto").put("nome", m.optString("caption").replace(Regex("\\s+"), " ").take(60).ifEmpty { "Post do Instagram" })
                .put("url", "/media/" + f.name).put("legenda", m.optString("caption").take(600)).put("data", m.optString("timestamp").take(10))
            if (video) {
                if (m.optString("thumbnail_url").isNotEmpty()) try { val c = baixa(m.getString("thumbnail_url"), "insta-$id-capa.jpg"); o.put("thumb", "/media/" + c.name) } catch (e: Exception) { }
            }
            medidas(f, video, o)
            itens.put(o)
        }
        if (chave() != dono && le(chaveFile).optString("t").isEmpty()) return
        val novo = File(ctx.filesDir, "posts.novo")
        novo.writeText(JSONObject().put("quando", System.currentTimeMillis()).put("conta", conta).put("itens", itens).toString())
        novo.renameTo(listaFile)
        pedido = forma
        val usados = listaFile.readText()
        midia.limpa({ it.startsWith("insta-") && !usados.contains(it) }, 600_000)
        if (itens.length() == 0) throw Falha("Nenhum post desse tipo foi encontrado nesta conta.")
    }
}

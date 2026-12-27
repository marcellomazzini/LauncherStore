package br.tvindoor.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Busca de fotos no Pexels para as galerias das notícias. A chave é do usuário e fica só nesta TV. */
class Fotos(ctx: Context, private val midia: Midia) {
    private val arq = File(ctx.filesDir, "pexels.txt")
    private fun chave() = if (arq.exists()) arq.readText().trim() else ""
    fun salvaChave(k: String): String? {
        if (k.isBlank()) { arq.delete(); return null }
        if (!Regex("[A-Za-z0-9]{30,90}").matches(k.trim())) return "Essa chave não parece ser do Pexels. Copie a chave inteira, sem espaços."
        val r = pede("cinema", 1, k.trim()); if (r.has("error")) return r.getString("error")
        arq.writeText(k.trim()); return null
    }

    private fun pede(q: String, pag: Int, k: String): JSONObject {
        fun erro(m: String) = JSONObject().put("error", m)
        val c = URL("https://api.pexels.com/v1/search?locale=pt-BR&per_page=15&page=$pag&query=" + URLEncoder.encode(q, "UTF-8")).openConnection() as HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 15000; c.setRequestProperty("Authorization", k)
        return try {
            when (val n = c.responseCode) {
                in 200..299 -> JSONObject(c.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8))
                401, 403 -> erro("O Pexels não aceitou a chave. Confira se copiou inteira.")
                429 -> erro("O limite de buscas do Pexels acabou por agora. Tente em 1 hora.")
                else -> erro("O Pexels respondeu com erro $n.")
            }
        } catch (e: Exception) { erro("A TV não alcançou o Pexels. Confira a internet dela.") } finally { c.disconnect() }
    }

    fun estado() = JSONObject().put("chave", chave().isNotEmpty())
    fun busca(q: String, pag: Int): JSONObject {
        if (chave().isEmpty()) return JSONObject().put("error", "Cadastre a chave do Pexels primeiro.")
        if (q.isBlank()) return JSONObject().put("error", "Escreva o que procurar.")
        val r = pede(q.trim().take(80), pag.coerceIn(1, 50), chave()); if (r.has("error")) return r
        val a = JSONArray(); val l = r.optJSONArray("photos") ?: JSONArray()
        for (i in 0 until l.length()) { val x = l.getJSONObject(i); val s = x.optJSONObject("src") ?: continue
            a.put(JSONObject().put("id", x.optLong("id")).put("mini", s.optString("medium")).put("url", s.optString("large2x")).put("autor", x.optString("photographer").take(60))) }
        return JSONObject().put("fotos", a).put("mais", r.optString("next_page").isNotEmpty())
    }

    /** Guarda na TV a foto escolhida. Só baixa do endereço de imagens do próprio Pexels. */
    fun pega(u: String): JSONObject {
        val z = try { URL(u) } catch (e: Exception) { null }
        if (z == null || z.protocol != "https" || z.host != "images.pexels.com") return JSONObject().put("error", "Endereço de foto inválido.")
        val nome = "gal-${System.currentTimeMillis()}-${(100..999).random()}.jpg"; val tmp = midia.novo(nome)
        return try {
            val c = z.openConnection() as HttpURLConnection; c.connectTimeout = 10000; c.readTimeout = 20000; c.instanceFollowRedirects = false
            if (c.responseCode !in 200..299) throw Exception("HTTP")
            var t = 0L
            c.inputStream.use { e -> tmp.outputStream().use { s -> val b = ByteArray(65536); while (true) { val n = e.read(b); if (n < 0) break; t += n; if (t > 15_000_000) throw Exception("grande"); s.write(b, 0, n) } } }
            midia.fecha(tmp, nome) ?: throw Exception("gravação")
            JSONObject().put("url", "/media/$nome")
        } catch (e: Exception) { tmp.delete(); JSONObject().put("error", "Não foi possível baixar esta foto. Tente de novo.") }
    }
}

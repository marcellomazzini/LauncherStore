package br.tvindoor.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Procura fotos para as notícias sem imagem, sem chave, na Wikimedia Commons.
 * Só entram as que podem ser usadas em negócio e recortadas. O autor e a licença vão junto, para aparecer na TV.
 */
class Fotos(private val midia: Midia) {
    private val ua = "TVIndoor/1.0 (+https://github.com/marcellomazzini/LauncherStore)"
    private class Achada(val url: String, val cred: String)
    /** O painel pede pelo número da busca, nunca por um endereço: a TV só baixa o que ela mesma achou. */
    private val achadas = object : LinkedHashMap<String, Achada>() { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Achada>?) = size > 400 }

    private fun abre(u: String): HttpURLConnection = (URL(u).openConnection() as HttpURLConnection).apply { connectTimeout = 10000; readTimeout = 15000; setRequestProperty("User-Agent", ua) }
    private fun json(u: String): JSONObject {
        val c = abre(u)
        try { if (c.responseCode !in 200..299) throw Exception("HTTP ${c.responseCode}"); return JSONObject(c.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8)) } finally { c.disconnect() }
    }
    private fun texto(s: String) = s.replace(Regex("<span style=\"display: ?none;?\">.*?</span>"), "").replace(Regex("<[^>]*>"), " ").replace("&amp;", "&").replace("&quot;", "\"").replace("&#039;", "'").replace("&nbsp;", " ").replace(Regex("\\s+"), " ").trim()
    private fun serve(w: Int, h: Int) = w >= 900 && h >= 560 && w <= h * 3
    private fun item(id: String, mini: String, url: String, autor: String, lic: String): JSONObject {
        val a = texto(autor).take(40).let { if (it.isEmpty() || it.startsWith("Unknown", true)) "Autor não informado" else it }
        synchronized(achadas) { achadas[id] = Achada(url, "$a / $lic") }
        return JSONObject().put("id", id).put("mini", mini).put("autor", a)
    }

    private fun wikimedia(q: String, p: Int): JSONObject {
        val o = json("https://commons.wikimedia.org/w/api.php?action=query&format=json&generator=search&gsrnamespace=6&gsrlimit=40&gsroffset=${(p - 1) * 40}&prop=imageinfo&iiprop=url%7Csize%7Cmime%7Cextmetadata&iiurlwidth=1920&iiextmetadatafilter=LicenseShortName%7CArtist&gsrsearch=filetype%3Abitmap%20$q")
        if (o.has("error")) throw Exception("ocupada")
        val r = o.optJSONObject("query")?.optJSONObject("pages") ?: JSONObject()
        val l = r.keys().asSequence().map { r.getJSONObject(it) }.sortedBy { it.optInt("index") }.toList().mapNotNull { x ->
            val i = x.optJSONArray("imageinfo")?.optJSONObject(0) ?: return@mapNotNull null; val m = i.optJSONObject("extmetadata") ?: return@mapNotNull null
            fun meta(k: String) = m.optJSONObject(k)?.optString("value") ?: ""
            val lic = texto(meta("LicenseShortName")); val pd = Regex("^(CC0|Public domain|PD)", RegexOption.IGNORE_CASE).containsMatchIn(lic)
            if (i.optString("mime") != "image/jpeg" || !serve(i.optInt("width"), i.optInt("height")) || !(pd || Regex("^CC BY(-SA)?( |$)", RegexOption.IGNORE_CASE).containsMatchIn(lic))) return@mapNotNull null
            val u = i.optString("thumburl").ifEmpty { i.optString("url") }
            item("w" + x.optLong("pageid"), u.replace(Regex("/\\d+px-"), "/330px-"), u, meta("Artist"), if (pd) "domínio público" else lic)
        }
        return JSONObject().put("fotos", JSONArray(l)).put("mais", o.has("continue") && p < 10)
    }

    fun busca(q0: String, pag: Int): JSONObject {
        if (q0.isBlank()) return JSONObject().put("error", "Escreva o que procurar.")
        val q = URLEncoder.encode(q0.trim().take(80), "UTF-8").replace("+", "%20"); val p = pag.coerceIn(1, 10)
        // De vez em quando ela responde "ocupada": espera um pouco e tenta de novo.
        for (n in 0..2) {
            try { return wikimedia(q, p) } catch (e: Exception) { if (n < 2) Thread.sleep(1500L * (n + 1)) }
        }
        return JSONObject().put("error", "A busca de fotos não respondeu agora. Tente de novo em alguns minutos ou envie as suas.")
    }

    /** Guarda na TV a foto escolhida, já no tamanho da tela. */
    fun pega(id: String): JSONObject {
        val f = synchronized(achadas) { achadas[id] } ?: return JSONObject().put("error", "Procure de novo e escolha a foto outra vez.")
        val nome = "gal-${System.currentTimeMillis()}-${(100..999).random()}.jpg"; val tmp = midia.novo(nome)
        return try {
            val c = abre(f.url); c.readTimeout = 25000
            if (c.responseCode !in 200..299) throw Exception("HTTP")
            var t = 0L
            c.inputStream.use { e -> tmp.outputStream().use { s -> val b = ByteArray(65536); while (true) { val n = e.read(b); if (n < 0) break; t += n; if (t > 25_000_000) throw Exception("grande"); s.write(b, 0, n) } } }
            reduz(tmp)
            midia.fecha(tmp, nome) ?: throw Exception("gravação")
            JSONObject().put("url", "/media/$nome").put("cred", f.cred)
        } catch (e: Throwable) { tmp.delete(); JSONObject().put("error", "Não foi possível baixar esta foto. Escolha outra.") }
    }

    private fun reduz(f: File) {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(f.path, o)
        val m = maxOf(o.outWidth, o.outHeight); if (m <= 0) throw Exception("não é foto"); if (m <= 2000 && f.length() < 2_000_000) return
        var s = 1; while (m / (s * 2) >= 1920) s *= 2
        val b = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s }) ?: throw Exception("não é foto")
        val k = 1920f / maxOf(b.width, b.height); val r = if (k < 1f) Bitmap.createScaledBitmap(b, Math.round(b.width * k), Math.round(b.height * k), true) else b
        f.outputStream().use { r.compress(Bitmap.CompressFormat.JPEG, 86, it) }
    }
}

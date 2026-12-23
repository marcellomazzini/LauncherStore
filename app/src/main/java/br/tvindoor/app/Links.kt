package br.tvindoor.app

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

/** Transforma o link de compartilhar do TuneIn e do SoundCloud em algo que a TV consegue tocar. */
object Links {
    private const val UA = "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36 Chrome/110 Safari/537.36"

    private class Pag(val url: URL, val vai: String?, val texto: String)

    private fun abre(u: URL, max: Int = 400_000): Pag {
        val c = u.openConnection() as HttpURLConnection
        c.instanceFollowRedirects = false; c.connectTimeout = 8000; c.readTimeout = 8000
        c.setRequestProperty("User-Agent", UA)
        try {
            if (c.responseCode in 300..399) return Pag(u, c.getHeaderField("Location"), "")
            if (c.responseCode !in 200..299) return Pag(u, null, "")
            val b = ByteArray(max); var n = 0
            c.inputStream.use { e -> while (n < max) { val r = e.read(b, n, max - n); if (r < 0) break; n += r } }
            return Pag(u, null, String(b, 0, n, Charsets.UTF_8))
        } finally { c.disconnect() }
    }

    private fun da(host: String, vararg donos: String) = donos.any { host == it || host.endsWith(".$it") }

    /* ---------- TuneIn ---------- */
    private val estacao = listOf(
        Regex("[?&]stationId=s?(\\d+)", RegexOption.IGNORE_CASE),
        Regex("(?:[-/=]|^)s(\\d{3,})(?=[/?&#]|$)"))
    private val naPagina = listOf(
        Regex("tunein://(?:profile|play)/s(\\d+)"),
        Regex("\"guideId\"\\s*:\\s*\"s(\\d+)\""),
        Regex("tunein\\.com/radio/[^\"'<> ]*-s(\\d+)"))

    private var ultimo = ""; private var ultimoId = ""

    @Synchronized
    private fun id(link: String): String {
        if (link == ultimo) return ultimoId
        var u = URL(link.trim())
        for (i in 0 until 7) {
            if ((u.protocol != "http" && u.protocol != "https") || !da(u.host, "tun.in", "tunein.com")) return ""
            for (r in estacao) r.find(u.toString())?.let { ultimo = link; ultimoId = "s" + it.groupValues[1]; return ultimoId }
            val p = try { abre(u) } catch (e: Exception) {
                // O encurtador pode atender só em um dos dois.
                u = URL(if (u.protocol == "https") "http" else "https", u.host, u.file); abre(u)
            }
            if (p.vai != null) { u = URL(u, p.vai); continue }
            for (r in naPagina) r.find(p.texto)?.let { ultimo = link; ultimoId = "s" + it.groupValues[1]; return ultimoId }
            return ""
        }
        return ""
    }

    /** Endereço do som da rádio, ou vazio. Busca sempre de novo: a rádio pode trocar de endereço. */
    fun radio(link: String): String = try {
        val s = id(link)
        if (s.isEmpty()) "" else {
            val l = JSONObject(abre(URL("https://opml.radiotime.com/Tune.ashx?render=json&formats=mp3,aac,ogg,hls&id=$s")).texto).optJSONArray("body")
            val sons = (0 until (l?.length() ?: 0)).map { l!!.getJSONObject(it) }
                .filter { it.optString("url").startsWith("http") && !it.optString("url").contains("notcompatible") }
            val bom = sons.sortedBy { if (it.optString("media_type") == "hls" || it.optString("url").contains(".m3u8")) 1 else 0 }.firstOrNull()
            if (bom == null) "" else lista(bom.optString("url"))
        }
    } catch (e: Exception) { "" }

    /** Arquivos .pls e .m3u só apontam para o som. */
    private fun lista(u: String): String {
        val c = URL(u).path.lowercase()
        if (!c.endsWith(".pls") && !c.endsWith(".m3u")) return u
        return Regex("https?://[^\\s\"<>]+").find(abre(URL(u), 20_000).texto)?.value ?: u
    }

    /* ---------- SoundCloud ---------- */
    private val faixa = Regex("https?://(?:www\\.|m\\.)?soundcloud\\.com/([\\w-]+/[\\w-]+(?:/[\\w-]+){0,2})")

    fun soundcloud(link: String): String {
        try {
            var u = URL(link.trim())
            for (i in 0 until 6) {
                if (u.protocol != "https" && u.protocol != "http" || !da(u.host, "soundcloud.com", "soundcloud.app.goo.gl")) return ""
                if (u.host != "on.soundcloud.com") faixa.find(u.toString())?.let { return "https://soundcloud.com/" + it.groupValues[1] }
                val p = abre(u)
                if (p.vai == null) return faixa.find(URLDecoder.decode(p.texto.replace("%(?![0-9a-fA-F]{2})".toRegex(), "%25"), "UTF-8"))?.let { "https://soundcloud.com/" + it.groupValues[1] } ?: ""
                u = URL(u, p.vai)
            }
        } catch (e: Exception) { }
        return ""
    }
}

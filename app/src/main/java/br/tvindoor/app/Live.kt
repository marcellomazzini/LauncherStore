package br.tvindoor.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Calendar

/**
 * Live do YouTube: a TV acompanha o canal e avisa a tela quando ele entra ao vivo.
 * Cada verificação gasta 2 unidades da cota do Google (10 mil por dia); durante a live, 1.
 */
class Live(private val ctx: Context, private val cfg: () -> JSONObject, private val chaveDrive: () -> String, private val avisa: (JSONObject) -> Unit) {
    private val chaveFile = File(ctx.filesDir, "yt-chave.txt")
    private val canalFile = File(ctx.filesDir, "yt-canal.json")
    @Volatile private var id = ""
    @Volatile private var minha = false // achada por esta TV, que avisa as outras no começo e no fim
    @Volatile private var titulo = ""
    @Volatile private var vez = 0
    @Volatile private var msg = ""
    @Volatile private var viu = 0L
    @Volatile private var tentou = 0L
    @Volatile private var desde = 0L
    private val acabadas = java.util.Collections.synchronizedSet(LinkedHashSet<String>())

    private class Falha(m: String) : Exception(m)

    fun chavePropria(): String = if (chaveFile.exists()) chaveFile.readText().trim() else ""
    private fun chave() = chavePropria().ifEmpty { chaveDrive() }
    fun salvaChave(k: String) { if (k.isBlank()) chaveFile.delete() else chaveFile.writeText(k.trim()); tentou = 0; msg = "" }

    fun estado(): JSONObject = JSONObject().put("id", id).put("titulo", titulo).put("vez", vez).put("msg", msg)
        .put("quando", viu).put("chave", if (chavePropria().isNotEmpty()) "yt" else if (chaveDrive().isNotEmpty()) "drive" else "")

    private fun live() = cfg().optJSONObject("live") ?: JSONObject()

    /** Aviso de outra TV do mesmo Wi-Fi. Quem já saiu com o Voltar não é puxado de novo. */
    fun deOutra(i: String, forca: Boolean) {
        if (!Regex("[A-Za-z0-9_-]{11}").matches(i)) return
        if (forca) acabadas.remove(i) else if (i == id || i in acabadas) return
        if (i == id) { vez++; return }
        noAr(i, "")
    }
    fun aviso(cmd: String, forca: Boolean): JSONObject = JSONObject().put("cmd", if (cmd == "entrar") "outra" else "sairSe").put("id", id).put("forca", forca)

    private fun todas() = live().optBoolean("todas")

    private fun comecou() { if (minha && todas()) avisa(aviso("entrar", false)) }

    fun tique() {
        val agora = System.currentTimeMillis()
        val l = live()
        if (id.isNotEmpty()) {
            // Sem a chave, quem recebeu o aviso de outra TV sai quando o vídeo acaba ou quando ela avisa.
            if (chave().isNotEmpty()) try { if (videos(listOf(id)).none { it.optString("vivo") == "live" }) acabou(id) } catch (e: Exception) { }
            else if (agora - desde > 12 * 3600_000L) acabou(id)
            return
        }
        if (!l.optBoolean("on") || l.optString("canal").isBlank() || chave().isEmpty() || !naHora(l)) return
        if (agora - tentou < l.optInt("cada", 1).coerceIn(1, 30) * 60_000L - 5000) return
        try { val achou = procura(); msg = ""; if (achou) comecou() } catch (e: Falha) { msg = e.message ?: "" } catch (e: Exception) { msg = "Sem internet ou YouTube fora do ar." }
    }

    private fun naHora(l: JSONObject): Boolean {
        val m = { s: String -> Regex("(\\d{1,2}):(\\d{2})").find(s)?.let { it.groupValues[1].toInt() * 60 + it.groupValues[2].toInt() } }
        val de = m(l.optString("de")) ?: return true
        val ate = m(l.optString("ate")) ?: return true
        val c = Calendar.getInstance()
        val n = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        return if (de <= ate) n in de..ate else n >= de || n <= ate
    }

    private fun pede(caminho: String): JSONObject {
        val c = URL("https://www.googleapis.com/youtube/v3/$caminho&key=" + URLEncoder.encode(chave(), "UTF-8")).openConnection() as HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 15000
        val code = c.responseCode
        if (code !in 200..299) {
            val t = try { c.errorStream?.bufferedReader()?.readText() ?: "" } catch (e: Exception) { "" }
            throw Falha(when {
                t.contains("API key not valid") || t.contains("API_KEY_INVALID") -> "Chave do Google inválida."
                t.contains("accessNotConfigured") || t.contains("has not been used") -> "Ative a YouTube Data API v3 no projeto da sua chave."
                t.contains("API_KEY_SERVICE_BLOCKED") || t.contains("are blocked") -> "Esta chave está restrita. Libere nela a YouTube Data API v3."
                t.contains("quotaExceeded") || code == 429 -> "A cota diária do Google acabou. Aumente o intervalo das verificações."
                code == 404 -> "404"
                else -> "O YouTube respondeu com erro $code."
            })
        }
        return JSONObject(c.inputStream.bufferedReader().use { it.readText() })
    }

    private fun canal(): String {
        val link = live().optString("canal").trim()
        Regex("(?:^|/channel/)(UC[A-Za-z0-9_-]{22})").find(link)?.let { return it.groupValues[1] }
        val salvo = try { JSONObject(canalFile.readText()) } catch (e: Exception) { JSONObject() }
        if (salvo.optString("link") == link && salvo.optString("id").isNotEmpty()) return salvo.getString("id")
        val h = Regex("@([^/?#\\s]+)").find(link)?.groupValues?.get(1) ?: throw Falha("Cole o link do canal com o @. Exemplo: youtube.com/@seucanal")
        val achado = pede("channels?part=id&forHandle=" + URLEncoder.encode("@" + java.net.URLDecoder.decode(h, "UTF-8"), "UTF-8")).optJSONArray("items")
        if (achado == null || achado.length() == 0) throw Falha("Canal não encontrado. Confira o link.")
        val i = achado.getJSONObject(0).getString("id")
        canalFile.writeText(JSONObject().put("link", link).put("id", i).toString())
        return i
    }

    private fun videos(ids: List<String>): List<JSONObject> {
        val a = pede("videos?part=snippet,status&id=" + ids.joinToString(",")).optJSONArray("items") ?: JSONArray()
        return (0 until a.length()).map { i ->
            val v = a.getJSONObject(i)
            JSONObject().put("id", v.getString("id")).put("vivo", v.optJSONObject("snippet")?.optString("liveBroadcastContent") ?: "")
                .put("t", v.optJSONObject("snippet")?.optString("title") ?: "").put("embed", v.optJSONObject("status")?.optBoolean("embeddable", true) ?: true)
        }
    }

    private var rodada = 0

    /** Reveza entre os envios (UU) e as transmissões (UULV) do canal: live agendada há tempos some do começo dos envios. */
    private fun procura(): Boolean = procura(if (rodada++ % 2 == 0) "UU" else "UULV")

    /** true se achou uma live e colocou no ar. */
    @Synchronized
    private fun procura(qual: String): Boolean {
        tentou = System.currentTimeMillis()
        val lista = try { pede("playlistItems?part=contentDetails&maxResults=50&playlistId=" + qual + canal().drop(2)).optJSONArray("items") }
            catch (e: Falha) { if (e.message == "404") null else throw e }
        viu = System.currentTimeMillis()
        if (lista == null || lista.length() == 0) return false
        val ids = (0 until lista.length()).mapNotNull { lista.getJSONObject(it).optJSONObject("contentDetails")?.optString("videoId") }.filter { it.isNotEmpty() }
        val v = videos(ids).firstOrNull { it.optString("vivo") == "live" && it.getString("id") !in acabadas } ?: return false
        if (!v.optBoolean("embed")) throw Falha("O canal está ao vivo, mas não permite exibir fora do YouTube.")
        noAr(v.getString("id"), v.optString("t")); minha = true
        return true
    }

    private fun noAr(i: String, t: String) { titulo = t; minha = false; desde = System.currentTimeMillis(); vez++; id = i }

    /** Botão "Entrar ao vivo agora". Sem link, procura no canal. De outra TV vem o vídeo certo. Devolve o erro. */
    fun entra(link: String): String? {
        if (link.isNotBlank()) {
            val i = Regex("(?:[?&]v=|youtu\\.be/|/live/|/embed/|/shorts/)([A-Za-z0-9_-]{11})").find(link)?.groupValues?.get(1) ?: return "Cole o link de uma live do YouTube."
            acabadas.remove(i); msg = ""
            noAr(i, "")
            return null
        }
        if (id.isNotEmpty()) { vez++; return null }
        if (chave().isEmpty()) return "Cole o link da live ou salve a chave do Google."
        if (live().optString("canal").isBlank()) return "Cole o link do canal ou da live."
        acabadas.clear()
        return try { if (procura("UU") || procura("UULV")) { msg = ""; null } else "O canal não está ao vivo agora." }
            catch (e: Falha) { e.message } catch (e: Exception) { "Sem internet ou YouTube fora do ar." }
    }

    fun acabou(i: String) {
        if (i.isNotEmpty()) acabadas.add(i)
        if (i != id || i.isEmpty()) return
        if (minha && todas()) avisa(aviso("sair", false))
        id = ""; titulo = ""; minha = false
    }
    fun encerra() = acabou(id)
    fun falhou(i: String) { acabou(i); msg = "O YouTube não deixou exibir esta live fora do site dele." }
    fun atual() = id
    fun diz(m: String) { msg = m }
}

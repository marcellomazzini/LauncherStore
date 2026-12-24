package br.tvindoor.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * TV principal: as outras TVs da loja seguem o conteúdo dela sozinhas.
 * Quem puxa é a TV que segue, de 15 em 15 segundos: a que estava desligada se atualiza ao voltar.
 * A chave combinada entre as duas vale mesmo com o painel fechado para o Wi-Fi da loja.
 */
class Segue(ctx: Context, private val midia: Midia, private val tvs: Tvs, private val eu: () -> String,
            private val cfg: () -> JSONObject, private val rev: () -> String, private val grava: (String) -> Unit,
            private val extras: () -> JSONObject, private val aplicaExtras: (JSONObject) -> Unit) {
    private val seguindoFile = File(ctx.filesDir, "segue.json")
    private val seguidoresFile = File(ctx.filesDir, "seguidores.json")
    private class Visto(var quando: Long, var igual: Boolean)
    private val vistos = java.util.concurrent.ConcurrentHashMap<String, Visto>()
    @Volatile private var meuRev = ""      // versão da principal que já está aqui
    @Volatile private var meuLocal = ""    // como ficou a configuração daqui depois de aplicar
    @Volatile private var ultimoOk = 0L
    @Volatile private var falhas = 0
    @Volatile private var msg = ""

    companion object {
        /** O que é de cada TV e não vem da principal. */
        val DELA = listOf("tvNome", "orient", "apps", "inicio", "espera", "ligar", "player", "musica")
        private val ARQ = Regex("[A-Za-z0-9_-]{1,80}\\.[a-z0-9]{1,5}")
    }

    init { tvs.chave = { lider()?.optString("chave") ?: grupo().optString("chave") } }

    private fun le(f: File): JSONObject? = try { JSONObject(f.readText()) } catch (e: Exception) { null }
    private fun poe(f: File, o: JSONObject) { val n = File(f.path + ".novo"); n.writeText(o.toString()); if (!n.renameTo(f)) f.writeText(o.toString()) }

    fun lider(): JSONObject? = le(seguindoFile)?.takeIf { it.optString("ip").isNotEmpty() }
    @Synchronized private fun grupo(): JSONObject = le(seguidoresFile) ?: JSONObject().put("chave", "").put("tvs", JSONObject())

    fun chaveOk(c: String?): Boolean = !c.isNullOrEmpty() && (c == lider()?.optString("chave") || c == grupo().optString("chave"))

    fun estado(): JSONObject {
        val o = JSONObject().put("id", eu())
        lider()?.let { l -> o.put("segue", JSONObject().put("id", l.optString("id")).put("nome", l.optString("nome")).put("ip", l.optString("ip"))
            .put("ha", if (ultimoOk == 0L) -1 else (System.currentTimeMillis() - ultimoOk) / 1000).put("ok", falhas < 3 && ultimoOk > 0 && msg.isEmpty()).put("msg", msg)) }
        val out = JSONArray(); val t = grupo().optJSONObject("tvs") ?: JSONObject()
        for (k in t.keys()) { val x = t.getJSONObject(k); val v = vistos[k]
            out.put(JSONObject().put("id", k).put("nome", x.optString("nome")).put("ip", x.optString("ip")).put("orient", x.optString("orient", "h"))
                .put("on", v != null && System.currentTimeMillis() - v.quando < 60_000).put("igual", v?.igual ?: false)) }
        return o.put("seguidores", out)
    }

    /** Na principal: convida a TV daquele endereço. */
    fun liga(ip: String, nome: String): String? {
        if (lider() != null) return "Esta TV já segue outra. Pare de seguir antes de usar como principal."
        val q = try { tvs.fala(ip, "GET", "/api/quem", null) } catch (e: Exception) { return "Não achei essa TV. Confira se ela está ligada, com o TV Indoor aberto." }
        val id = q.optString("id")
        if (q.optString("app") != "tvindoor" || id.isEmpty()) return "Esse aparelho não tem o TV Indoor aberto."
        if (id == eu()) return "Essa é a própria TV principal."
        val chave: String
        synchronized(this) {
            val g = grupo(); if (g.optString("chave").isEmpty()) g.put("chave", java.util.UUID.randomUUID().toString())
            chave = g.getString("chave")
            g.getJSONObject("tvs").put(id, JSONObject().put("nome", q.optString("nome")).put("ip", ip).put("orient", q.optString("orient", "h")))
            poe(seguidoresFile, g)
        }
        return try {
            tvs.fala(ip, "POST", "/api/seguir", JSONObject().put("acao", "segue").put("id", eu()).put("nome", nome).put("chave", chave)); null
        } catch (e: Exception) {
            synchronized(this) { val g = grupo(); g.getJSONObject("tvs").remove(id); poe(seguidoresFile, g) }
            if ((e.message ?: "").contains("404") || q.optString("v").substringAfter('.').toIntOrNull()?.let { it in 1..11 } == true) "Atualize o TV Indoor nessa TV primeiro."
            else e.message ?: "Essa TV não aceitou."
        }
    }

    /** Na principal: solta uma TV. Se ela estiver desligada, descobre sozinha ao voltar. */
    @Synchronized
    fun desliga(id: String) {
        val g = grupo(); val x = g.getJSONObject("tvs").optJSONObject(id); g.getJSONObject("tvs").remove(id); poe(seguidoresFile, g); vistos.remove(id)
        val ip = x?.optString("ip") ?: return
        Thread { try { tvs.fala(ip, "POST", "/api/seguir", JSONObject().put("acao", "solta").put("de", eu())) } catch (e: Exception) { } }.start()
    }

    /** Aqui: passa a seguir quem convidou. */
    fun segue(ip: String, id: String, nome: String, chave: String): String? {
        if ((grupo().optJSONObject("tvs")?.length() ?: 0) > 0) return "Esta TV já é a principal de outras."
        if (id.isEmpty() || chave.length < 20 || id == eu()) return "Convite inválido."
        poe(seguindoFile, JSONObject().put("id", id).put("ip", ip).put("nome", nome).put("chave", chave))
        meuRev = ""; falhas = 0; ultimoOk = 0; msg = ""
        Thread { tique() }.start()
        return null
    }

    fun solta(de: String = "") { if (de.isEmpty() || de == lider()?.optString("id")) { seguindoFile.delete(); meuRev = ""; msg = "" } }

    /** O que a principal entrega. */
    fun pacote(id: String, revDela: String, nome: String, orient: String, ip: String): JSONObject {
        synchronized(this) {
            val g = grupo(); val x = g.optJSONObject("tvs")?.optJSONObject(id) ?: return JSONObject().put("solto", true)
            if (x.optString("nome") != nome || x.optString("orient") != orient || x.optString("ip") != ip) {
                x.put("nome", nome).put("orient", orient).put("ip", ip); poe(seguidoresFile, g)
            }
        }
        val c = cfg(); DELA.forEach { c.remove(it) }
        val corpo = JSONObject().put("cfg", c).put("extras", extras())
        val r = java.util.zip.CRC32().apply { update(corpo.toString().toByteArray()) }.value.toString(16)
        vistos[id] = Visto(System.currentTimeMillis(), r == revDela)
        return if (r == revDela) JSONObject().put("igual", true) else corpo.put("rev", r).put("nome", cfg().optString("tvNome"))
    }

    private fun abre(ip: String, caminho: String, chave: String): HttpURLConnection =
        (URL("http://$ip:8090$caminho").openConnection() as HttpURLConnection).apply { connectTimeout = 4000; readTimeout = 60000; setRequestProperty("X-Segue", chave) }

    private fun arquivos(v: Any?, out: LinkedHashSet<String>) {
        when (v) {
            is JSONObject -> v.keys().forEach { arquivos(v.opt(it), out) }
            is JSONArray -> for (i in 0 until v.length()) arquivos(v.opt(i), out)
            is String -> if (v.startsWith("/media/")) out.add(v.removePrefix("/media/"))
        }
    }

    @Synchronized
    fun tique() {
        val l = lider() ?: return
        val ip = l.getString("ip"); val chave = l.getString("chave")
        val c = cfg(); val manda = if (rev() == meuLocal) meuRev else ""
        val enc = { s: String -> java.net.URLEncoder.encode(s, "UTF-8") }
        val r = try {
            val k = abre(ip, "/api/seguir/pacote?id=${enc(eu())}&rev=$manda&nome=${enc(c.optString("tvNome"))}&orient=${enc(c.optString("orient", "h"))}", chave)
            if (k.responseCode != 200) throw Exception("HTTP ${k.responseCode}")
            JSONObject(k.inputStream.bufferedReader().use { it.readText() })
        } catch (e: Exception) {
            falhas++
            // O roteador pode ter trocado o endereço da principal: procura pela identificação dela.
            if (falhas % 4 == 3) try {
                val a = tvs.procura()
                (0 until a.length()).map { a.getJSONObject(it) }.find { it.optString("id") == l.optString("id") }?.let { poe(seguindoFile, l.put("ip", it.getString("ip"))) }
            } catch (x: Exception) { }
            return
        }
        falhas = 0
        if (r.optBoolean("solto")) { solta(); return }
        if (r.optBoolean("igual")) { ultimoOk = System.currentTimeMillis(); msg = ""; return }
        val novo = r.getJSONObject("cfg")
        val nomes = LinkedHashSet<String>(); arquivos(novo, nomes)
        for (n in nomes) {
            if (!ARQ.matches(n) || midia.acha(n).exists()) continue
            val tmp = midia.novo(n)
            try {
                val k = abre(ip, "/media/$n", chave)
                if (k.responseCode == 404) { continue }
                if (k.responseCode != 200) throw Exception("HTTP ${k.responseCode}")
                val tam = k.getHeaderField("Content-Length")?.toLongOrNull() ?: -1L
                if (tam > 0 && midia.livrePara(n) < tam + 100_000_000L) { msg = "Falta espaço nesta TV para receber os arquivos."; return }
                k.inputStream.use { e -> tmp.outputStream().use { e.copyTo(it, 65536) } }
                if (tam > 0 && tmp.length() != tam) throw Exception("incompleto")
                midia.fecha(tmp, n)
            } catch (e: Exception) { tmp.delete(); msg = ""; return } // tenta de novo daqui a pouco; o que já veio fica
        }
        val meu = cfg()
        for (k in DELA) if (meu.has(k)) novo.put(k, meu.get(k)) else novo.remove(k)
        grava(novo.toString())
        aplicaExtras(r.getJSONObject("extras"))
        meuRev = r.getString("rev"); meuLocal = rev(); msg = ""; ultimoOk = System.currentTimeMillis()
        if (r.optString("nome") != l.optString("nome")) poe(seguindoFile, l.put("nome", r.optString("nome")))
    }
}

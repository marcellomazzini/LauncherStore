package br.tvindoor.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Agência: gerenciar TVs de vários locais pelo Tailscale (rede privada, endereços 100.64.0.0/10).
 * A lista "Minhas TVs" fica em todas as TVs, que trocam a versão mais nova entre si.
 * Ela só é mostrada a quem chega pelo Tailscale: quem está no Wi-Fi da loja não vê os outros clientes.
 */
class Agencia(ctx: Context, private val tvs: Tvs) {
    private val listaFile = File(ctx.filesDir, "agencia.json")
    private val acessoFile = File(ctx.filesDir, "acesso.txt")
    private val idFile = File(ctx.filesDir, "tv-id.txt")
    @Volatile private var ultima = 0L

    companion object {
        fun ehTs(ip: String?): Boolean {
            val s = (ip ?: "").removePrefix("::ffff:").lowercase()
            if (s.startsWith("fd7a:115c:a1e0:")) return true
            val m = Regex("100\\.(\\d{1,3})\\.\\d{1,3}\\.\\d{1,3}").matchEntire(s) ?: return false
            return m.groupValues[1].toInt() in 64..127
        }

        fun meuTs(): String = try {
            NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp }.flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }.firstOrNull { ehTs(it) } ?: ""
        } catch (e: Exception) { "" }
    }

    @get:Synchronized
    val id: String get() {
        if (!idFile.exists()) idFile.writeText(java.util.UUID.randomUUID().toString().take(13))
        return idFile.readText().trim()
    }

    /** "todos" (Wi-Fi e agência) ou "agencia". */
    fun acesso(): String = if (acessoFile.exists()) "agencia" else "todos"
    fun mudaAcesso(so: Boolean) { if (so) acessoFile.writeText("1") else acessoFile.delete() }

    @Synchronized
    fun lista(): JSONObject = try { JSONObject(listaFile.readText()) } catch (e: Exception) { JSONObject().put("v", 0L).put("tvs", JSONArray()) }

    /** Lista vinda de outra TV: só entra se for mais nova. */
    @Synchronized
    fun recebe(l: JSONObject): Boolean {
        if (l.optJSONArray("tvs") == null || l.optLong("v") <= lista().optLong("v")) return false
        val novo = File(listaFile.path + ".novo")
        novo.writeText(JSONObject().put("v", l.optLong("v")).put("tvs", l.getJSONArray("tvs")).toString())
        return novo.renameTo(listaFile)
    }

    @Synchronized
    private fun troca(f: (ArrayList<JSONObject>) -> Unit) {
        val l = lista()
        val a = l.getJSONArray("tvs")
        val m = ArrayList<JSONObject>()
        for (i in 0 until a.length()) m.add(a.getJSONObject(i))
        f(m)
        recebe(JSONObject().put("v", maxOf(System.currentTimeMillis(), l.optLong("v") + 1)).put("tvs", JSONArray(m)))
        espalha()
    }

    private fun espalha() { val l = lista(); Thread { cada { ip, _ -> tvs.fala(ip, "POST", "/api/agencia", JSONObject().put("acao", "lista").put("lista", l)) } }.start() }

    /** Roda em todas as TVs da lista ao mesmo tempo, menos nesta. */
    private fun cada(so: Set<String>? = null, f: (String, JSONObject) -> Unit) {
        val a = lista().getJSONArray("tvs")
        val eu = meuTs()
        val pool = Executors.newFixedThreadPool(24)
        for (i in 0 until a.length()) {
            val t = a.getJSONObject(i)
            if (t.optString("id") == id || t.optString("ip") == eu || (so != null && t.optString("id") !in so)) continue
            pool.execute { try { f(t.optString("ip"), t) } catch (e: Throwable) { } }
        }
        pool.shutdown(); pool.awaitTermination(20, TimeUnit.SECONDS); pool.shutdownNow()
    }

    fun poe(ip0: String, cliente: String, cidade: String, eu: String): String? {
        val ip = ip0.trim().removePrefix("http://").substringBefore('/').substringBefore(':')
        if (!ehTs(ip)) return "Use o endereço do Tailscale. Ele começa com 100."
        val q = if (ip == meuTs()) JSONObject().put("app", "tvindoor").put("id", id).put("nome", eu)
            else try { tvs.fala(ip, "GET", "/api/quem", null) } catch (e: Exception) { return "Não achei essa TV. Confira se ela e o Tailscale dela estão ligados." }
        if (q.optString("app") != "tvindoor") return "Esse aparelho não tem o TV Indoor aberto."
        if (q.optString("id").isEmpty()) return "Atualize o TV Indoor nessa TV primeiro."
        troca { m ->
            m.removeAll { it.optString("id") == q.getString("id") || it.optString("ip") == ip }
            m.add(JSONObject().put("id", q.getString("id")).put("ip", ip).put("nome", q.optString("nome")).put("cliente", cliente.trim()).put("cidade", cidade.trim()))
        }
        return null
    }

    fun edita(i: String, cliente: String, cidade: String) = troca { m -> m.filter { it.optString("id") == i }.forEach { it.put("cliente", cliente.trim()).put("cidade", cidade.trim()) } }
    fun tira(i: String) = troca { m -> m.removeAll { it.optString("id") == i } }

    /** Quem está ligada agora. */
    fun estado(): JSONArray {
        val out = JSONArray()
        val novos = java.util.Collections.synchronizedMap(HashMap<String, String>())
        cada { ip, t ->
            val q = tvs.fala(ip, "GET", "/api/quem", null)
            if (q.optString("app") == "tvindoor") synchronized(out) { out.put(q); if (q.optString("id") != t.optString("id")) novos[t.optString("ip")] = q.optString("id") }
        }
        // Reinstalar o app muda a identificação da TV, mas o endereço no Tailscale continua o mesmo.
        val eu = meuTs()
        if (eu.isNotEmpty() && lista().getJSONArray("tvs").let { a -> (0 until a.length()).any { a.getJSONObject(it).optString("ip") == eu && a.getJSONObject(it).optString("id") != id } }) novos[eu] = id
        if (novos.isNotEmpty()) troca { m -> m.forEach { x -> novos[x.optString("ip")]?.let { x.put("id", it) } } }
        return out
    }

    fun live(ids: Set<String>, corpo: JSONObject): Int {
        val n = java.util.concurrent.atomic.AtomicInteger()
        cada(ids) { ip, _ -> tvs.fala(ip, "POST", "/api/live", corpo); n.incrementAndGet() }
        return n.get()
    }

    /** Renova, pausa ou libera o plano de várias TVs de uma vez. */
    fun plano(ids: Set<String>, corpo: JSONObject): Int {
        val n = java.util.concurrent.atomic.AtomicInteger()
        cada(ids) { ip, _ -> tvs.fala(ip, "POST", "/api/plano", corpo); n.incrementAndGet() }
        return n.get()
    }

    /** De 10 em 10 minutos troca a lista com uma TV sorteada: quem estava desligada se atualiza. */
    fun tique() {
        if (System.currentTimeMillis() - ultima < 600_000 || meuTs().isEmpty()) return
        ultima = System.currentTimeMillis()
        val l = lista()
        val a = l.getJSONArray("tvs")
        val t = (0 until a.length()).map { a.getJSONObject(it) }.filter { it.optString("id") != id }.shuffled().firstOrNull() ?: return
        val dela = tvs.fala(t.getString("ip"), "GET", "/api/agencia", null)
        val o = JSONObject().put("v", dela.optLong("v")).put("tvs", dela.optJSONArray("tvs") ?: JSONArray())
        if (!recebe(o) && l.optLong("v") > o.optLong("v")) tvs.fala(t.getString("ip"), "POST", "/api/agencia", JSONObject().put("acao", "lista").put("lista", l))
    }
}

/** Painéis abertos agora, para avisar quando duas pessoas mexem na mesma TV. */
class Presenca {
    private class P(val via: String, var visto: Long, var mexeu: Long)
    private val l = HashMap<String, P>()

    @Synchronized
    fun bate(id: String, via: String, mexeu: Boolean): JSONArray {
        val n = System.currentTimeMillis()
        val p = l.getOrPut(id) { P(via, n, 0) }
        p.visto = n
        if (mexeu) p.mexeu = n
        l.entries.removeAll { n - it.value.visto > 16_000 }
        val out = JSONArray()
        for ((k, o) in l) if (k != id) out.put(JSONObject().put("via", o.via).put("mexendo", n - o.mexeu < 30_000))
        return out
    }
}

package br.tvindoor.app

import android.content.Context
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetAddress
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * PIN do painel. O celular que digita o PIN uma vez fica lembrado (cookie com um código sorteado).
 * O PIN não fica legível em lugar nenhum. Quem esquece recebe um novo pelo Telegram; o antigo só deixa de valer quando o novo é usado.
 */
class Acesso(ctx: Context, private val nome: () -> String) {
    private val arq = File(ctx.filesDir, "painel-pin.json")
    private val tgArq = File(ctx.filesDir, "painel-telegram.json")
    private var erros = 0
    private var trava = 0L
    private var castigo = 30_000L
    private var ultimoPedido = 0L

    companion object { const val DIAS = 400L; private val PIN = Regex("\\d{4}") }

    private fun le(f: File) = try { JSONObject(f.readText()) } catch (e: Exception) { JSONObject() }
    private fun poe(f: File, o: JSONObject) { val n = File(f.path + ".novo"); n.writeText(o.toString()); if (!n.renameTo(f)) f.writeText(o.toString()) }
    private fun hash(s: String) = java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).let { d -> val c = CharArray(64); for (i in 0..31) { val v = d[i].toInt() and 255; c[2 * i] = "0123456789abcdef"[v shr 4]; c[2 * i + 1] = "0123456789abcdef"[v and 15] }; String(c) }
    private fun hashPin(sal: String, p: String): String { var h = "$sal:$p"; repeat(2000) { h = hash(h) }; return h }
    private fun sorteia(): String { val b = ByteArray(24); java.security.SecureRandom().nextBytes(b); return b.joinToString("") { "%02x".format(it) } }

    @Synchronized fun tem(): Boolean = le(arq).optString("pin").isNotEmpty()

    /** O pedido traz um código que esta TV entregou? */
    @Synchronized fun ok(s: IHTTPSession): Boolean {
        val c = (s.headers["cookie"] ?: "").split(';').map { it.trim() }.firstOrNull { it.startsWith("tvi=") }?.removePrefix("tvi=")
        return vale(c) || vale(s.headers["x-tela"])
    }
    private fun vale(c: String?): Boolean = !c.isNullOrEmpty() && c.length == 48 && le(arq).optJSONObject("quem")?.has(hash(c)) == true

    /** t: "cel" (celular lembrado) ou "tv" (outra tela cadastrada). */
    @Synchronized fun entrega(t: String): String {
        val o = le(arq); val q = o.optJSONObject("quem") ?: JSONObject(); val c = sorteia()
        q.put(hash(c), JSONObject().put("t", t).put("em", System.currentTimeMillis()))
        while (q.length() > 80) q.remove(q.keys().asSequence().minByOrNull { q.getJSONObject(it).optLong("em") }!!)
        poe(arq, o.put("quem", q)); return c
    }

    /** Confere o PIN. Devolve null se estiver certo. */
    @Synchronized fun confere(pin: String): String? {
        val agora = System.currentTimeMillis()
        if (agora < trava) return "Muitas tentativas. Aguarde ${(trava - agora) / 1000 + 1} segundos."
        val o = le(arq); val sal = o.optString("sal"); val h = hashPin(sal, pin)
        val nova = o.optString("nova").isNotEmpty() && agora < o.optLong("ate") && h == o.optString("nova")
        if (nova || h == o.optString("pin")) {
            erros = 0; castigo = 30_000L
            if (nova) o.put("pin", h)
            if (nova) { o.remove("nova"); o.remove("ate"); poe(arq, o) }
            return null
        }
        if (++erros >= 5) { erros = 0; trava = agora + castigo; castigo = minOf(castigo * 2, 900_000L) }
        return "PIN incorreto"
    }

    /** PIN novo. Trocar o PIN desconecta os celulares lembrados; as telas cadastradas continuam. */
    @Synchronized fun muda(pin: String): String? {
        if (!PIN.matches(pin)) return "O PIN precisa ter 4 números."
        val o = le(arq); val sal = sorteia()
        esquece(o); o.remove("nova"); o.remove("ate")
        poe(arq, o.put("sal", sal).put("pin", hashPin(sal, pin))); return null
    }
    @Synchronized fun tira() { val o = le(arq); o.remove("pin"); o.remove("nova"); poe(arq, o) }
    @Synchronized fun esqueceCelulares() { val o = le(arq); esquece(o); poe(arq, o) }
    private fun esquece(o: JSONObject) { o.optJSONObject("quem")?.let { q -> q.keys().asSequence().toList().forEach { if (q.getJSONObject(it).optString("t") == "cel") q.remove(it) } } }
    @Synchronized fun celulares(): Int = le(arq).optJSONObject("quem")?.let { q -> q.keys().asSequence().count { q.getJSONObject(it).optString("t") == "cel" } } ?: 0

    /* ---------- Telegram ---------- */
    fun tg(): JSONObject = le(tgArq)
    fun temTg(): Boolean = tg().let { it.optString("token").isNotEmpty() && it.optString("chat").isNotEmpty() }
    fun salvaTg(b: JSONObject) { val o = tg(); for (k in listOf("token", "chat")) b.optString(k).trim().let { if (it.isNotEmpty()) o.put(k, it) }; poe(tgArq, o) }
    fun tiraTg() { tgArq.delete() }

    fun manda(texto: String): String? {
        if (!temTg()) return "Preencha o token do bot e o seu Chat ID."
        return try {
            val j = tg()
            val c = java.net.URL("https://api.telegram.org/bot" + j.getString("token") + "/sendMessage").openConnection() as java.net.HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 8000; c.requestMethod = "POST"; c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.outputStream.use { it.write(JSONObject().put("chat_id", j.getString("chat")).put("text", texto).toString().toByteArray(Charsets.UTF_8)) }
            if (c.responseCode in 200..299) null else "O Telegram recusou. Confira o token, o Chat ID e se você mandou uma mensagem para o seu bot."
        } catch (e: Exception) { "A TV está sem internet ou não alcançou o Telegram." }
    }

    /** Esqueci o PIN. Com Telegram, o novo vai para lá. Sem Telegram, só aparece na própria TV, para quem está com o controle remoto. */
    fun lembra(naTv: Boolean): JSONObject {
        val agora = System.currentTimeMillis()
        if (!tem()) return JSONObject().put("error", "Esta tela não tem PIN.")
        if (!temTg() && !naTv) return JSONObject().put("error", "O Telegram não está configurado. Na TV, abra a engrenagem e escolha Esqueci o PIN.")
        synchronized(this) {
            if (agora - ultimoPedido < 60_000) return JSONObject().put("error", "Aguarde 1 minuto para pedir de novo.")
            ultimoPedido = agora
        }
        val pin = "%04d".format(java.security.SecureRandom().nextInt(10000))
        if (temTg()) manda("Lembrete da senha do TV Indoor" + nome().let { if (it.isEmpty()) "" else " ($it)" } + ": $pin")?.let { ultimoPedido = 0; return JSONObject().put("error", it) }
        synchronized(this) {
            val o = le(arq); poe(arq, o.put("nova", hashPin(o.optString("sal"), pin)).put("ate", agora + 86_400_000L))
            erros = 0; trava = 0
        }
        return JSONObject().put("ok", true).apply { if (!temTg()) put("pin", pin) else put("telegram", true) }
    }
}

/**
 * Telas: as TVs cadastradas neste Wi-Fi, com nome e situação.
 * A lista fica em todas elas, que trocam a versão mais nova entre si. "chave" é o código que cada TV aceita das outras.
 */
class Telas(ctx: Context, private val tvs: Tvs, private val acesso: Acesso, private val eu: () -> String, private val nome: () -> String, private val orient: () -> String) {
    private val arq = File(ctx.filesDir, "telas.json")
    private class Situacao(val em: Long, val q: JSONObject?)
    private val sit = java.util.concurrent.ConcurrentHashMap<String, Situacao>()
    private val vistoEm = java.util.concurrent.ConcurrentHashMap<String, Long>()
    @Volatile private var olhando = false
    @Volatile private var ultima = 0L
    @Volatile private var ultimaBusca = 0L
    private val passes = HashMap<String, Long>()

    init { tvs.chaveTela = { ip -> itens().firstOrNull { it.optString("ip") == ip }?.optString("chave") ?: "" } }

    @Synchronized private fun lista(): JSONObject = try { JSONObject(arq.readText()) } catch (e: Exception) { JSONObject().put("v", 0L).put("l", JSONArray()) }
    private fun itens(): List<JSONObject> = lista().getJSONArray("l").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
    private fun outras() = itens().filter { it.optString("id") != eu() }
    @Synchronized private fun grava(v: Long, l: List<JSONObject>) {
        val n = File(arq.path + ".novo"); n.writeText(JSONObject().put("v", v).put("l", JSONArray(l)).toString()); if (!n.renameTo(arq)) arq.writeText(n.readText())
    }
    @Synchronized private fun troca(f: (ArrayList<JSONObject>) -> Unit) {
        val o = lista(); val m = ArrayList(itens()); f(m)
        grava(maxOf(System.currentTimeMillis(), o.optLong("v") + 1), m)
    }
    private fun ficha(c: String) = JSONObject().put("id", eu()).put("nome", nome()).put("ip", tvs.meuIp()).put("orient", orient()).put("chave", c)

    /** Só para outra tela cadastrada: vai com os códigos. */
    fun bruta(): JSONObject = lista()

    /** Lista de outra tela: entra se for mais nova. Fora dela, esta tela foi removida. */
    @Synchronized fun recebe(o: JSONObject): Boolean {
        val l = o.optJSONArray("l") ?: return false
        if (o.optLong("v") <= lista().optLong("v")) return false
        val m = (0 until l.length()).map { l.getJSONObject(it) }
        grava(o.optLong("v"), if (m.any { it.optString("id") == eu() }) m else emptyList()); return true
    }
    private fun espalha(tambem: List<JSONObject> = emptyList()) {
        val o = lista(); val alvos = (outras() + tambem).distinctBy { it.optString("id") }
        Thread { cada(alvos) { tvs.falaTela(it.optString("ip"), "POST", "/api/telas", JSONObject().put("acao", "lista").put("lista", o), it.optString("chave")) } }.start()
    }
    private fun cada(l: List<JSONObject>, f: (JSONObject) -> Unit) {
        if (l.isEmpty()) return
        val p = Executors.newFixedThreadPool(minOf(16, l.size))
        for (x in l) p.execute { try { f(x) } catch (e: Throwable) { } }
        p.shutdown(); p.awaitTermination(15, TimeUnit.SECONDS); p.shutdownNow()
    }

    private fun limpa(s: String) = s.trim().removePrefix("http://").removePrefix("https://").substringBefore('/').substringBefore('?').substringBefore(':')
    private fun recusa(ip: String): String? = when {
        !Regex("\\d{1,3}(\\.\\d{1,3}){3}").matches(ip) -> "Este QR Code não é de uma TV com o TV Indoor."
        Agencia.ehTs(ip) -> "TVs de outros locais ficam em Ajustes, Acesso Remoto."
        !(try { InetAddress.getByName(ip).isSiteLocalAddress } catch (e: Exception) { false }) -> "Este endereço não é do Wi-Fi da loja."
        else -> null
    }

    /** Quem é a TV deste endereço, antes de cadastrar. */
    fun olha(end: String): JSONObject {
        val ip = limpa(end); recusa(ip)?.let { return JSONObject().put("error", it) }
        val q = if (ip == tvs.meuIp()) JSONObject().put("app", "tvindoor").put("id", eu()).put("nome", nome()).put("pin", acesso.tem()).put("v", "")
            else try { tvs.fala(ip, "GET", "/api/quem", null) } catch (e: Exception) { return JSONObject().put("error", "Não achei essa TV. Confira se ela está ligada, com o TV Indoor aberto, no mesmo Wi-Fi.") }
        if (q.optString("app") != "tvindoor") return JSONObject().put("error", "Esse aparelho não tem o TV Indoor aberto.")
        if (!q.has("pin")) return JSONObject().put("error", "Atualize o TV Indoor nessa TV primeiro.")
        return JSONObject().put("ip", ip).put("id", q.optString("id")).put("nome", q.optString("nome")).put("pin", q.optBoolean("pin")).put("esta", q.optString("id") == eu())
            .put("ja", itens().any { it.optString("id") == q.optString("id") })
    }

    fun poe(b: JSONObject, mudaNome: (String) -> Unit): String? {
        val o = olha(b.optString("ip")); if (o.has("error")) return o.getString("error")
        val ip = o.getString("ip"); val n = b.optString("nome").trim().take(40); val pin = b.optString("pin")
        if (n.isEmpty()) return "Escreva o nome da tela."
        if (!Regex("\\d{4}").matches(pin)) return "O PIN precisa ter 4 números."
        if (o.getBoolean("esta")) { (if (acesso.tem()) acesso.confere(pin) else acesso.muda(pin))?.let { return it }; mudaNome(n); entraEu(); espalha(); return null }
        val r = try { tvs.fala(ip, "POST", "/api/pin", JSONObject().put("acao", if (o.getBoolean("pin")) "entra" else "cadastra").put("pin", pin).put("nome", n).put("tela", true)) }
            catch (e: Exception) { return e.message ?: "Essa TV não aceitou." }
        val c = r.optString("chave"); if (c.isEmpty()) return "Essa TV não aceitou."
        val dela = try { tvs.falaTela(ip, "GET", "/api/telas?bruta=1", null, c) } catch (e: Exception) { JSONObject() }
        if (acesso.temTg()) try { tvs.falaTela(ip, "POST", "/api/pin", JSONObject().put("acao", "telegram").put("seFaltar", true).put("tg", acesso.tg()), c) } catch (e: Exception) { }
        entraEu()
        troca { m ->
            // As duas já podiam ter telas cadastradas: fica a soma.
            dela.optJSONArray("l")?.let { a -> for (i in 0 until a.length()) { val x = a.getJSONObject(i); if (m.none { it.optString("id") == x.optString("id") }) m.add(x) } }
            m.removeAll { it.optString("id") == o.getString("id") }
            m.add(JSONObject().put("id", o.getString("id")).put("nome", n).put("ip", ip).put("orient", "h").put("chave", c))
        }
        ultima = 0; espalha(); return null
    }

    /** Garante esta tela na própria lista. */
    fun entraEu() { if (itens().none { it.optString("id") == eu() }) { val c = acesso.entrega("tv"); troca { it.add(0, ficha(c)) } } }

    fun edita(id: String, n0: String, mudaNome: (String) -> Unit): String? {
        val n = n0.trim().take(40); if (n.isEmpty()) return "Escreva o nome da tela."
        val x = itens().firstOrNull { it.optString("id") == id }
        if (id == eu()) mudaNome(n)
        else try { tvs.fala((x ?: return "Tela não encontrada.").optString("ip"), "POST", "/api/telas", JSONObject().put("acao", "nome").put("nome", n)) } catch (e: Exception) { return "A tela precisa estar online para mudar o nome." }
        troca { m -> m.filter { it.optString("id") == id }.forEach { it.put("nome", n) } }; sit[id]?.q?.put("nome", n); ultima = 0; espalha(); return null
    }
    fun tira(id: String) { val x = itens().filter { it.optString("id") == id }; troca { m -> m.removeAll { it.optString("id") == id } }; sit.remove(id); espalha(x) }

    /** Entrada sem digitar o PIN de novo: um passe que vale uma vez, por 1 minuto. */
    @Synchronized fun passe(): String { val c = java.util.UUID.randomUUID().toString(); passes.entries.removeAll { it.value < System.currentTimeMillis() }; passes[c] = System.currentTimeMillis() + 60_000; return c }
    @Synchronized fun usaPasse(c: String): Boolean = (passes.remove(c) ?: 0L) > System.currentTimeMillis()
    fun abre(id: String): JSONObject {
        val x = itens().firstOrNull { it.optString("id") == id } ?: return JSONObject().put("error", "Tela não encontrada.")
        return try { JSONObject().put("url", "http://${x.optString("ip")}:8090/?passe=" + tvs.fala(x.optString("ip"), "POST", "/api/telas", JSONObject().put("acao", "passe")).getString("passe")) }
        catch (e: Exception) { JSONObject().put("url", "http://${x.optString("ip")}:8090/") }
    }

    fun estado(minha: JSONObject): JSONObject {
        if (System.currentTimeMillis() - ultima > 8000) confere()
        val a = JSONArray(); var on = 0
        val l = itens().let { x -> if (x.any { it.optString("id") == eu() }) x else listOf(ficha("")) + x }
        for (x in l) {
            val id = x.optString("id"); val s = sit[id]; val esta = id == eu(); val q = if (esta) minha else s?.q
            if (q != null) on++
            a.put(JSONObject().put("id", id).put("ip", x.optString("ip")).put("nome", q?.optString("nome")?.ifEmpty { null } ?: x.optString("nome")).put("esta", esta)
                .put("on", if (esta) true else if (s == null) JSONObject.NULL else q != null).put("orient", q?.optString("orient") ?: x.optString("orient", "h")).put("faz", q?.optString("faz") ?: "")
                .put("segue", if (q == null || q.isNull("segue")) JSONObject.NULL else q.optString("segue")).put("vivo", q?.optBoolean("vivo") ?: false).put("v", q?.optString("v") ?: "").put("visto", vistoEm[id]?.let { (System.currentTimeMillis() - it) / 1000 } ?: -1))
        }
        val sei = l.all { it.optString("id") == eu() || sit.containsKey(it.optString("id")) }
        return JSONObject().put("telas", a).put("total", l.size).put("online", on).put("offline", if (sei) l.size - on else JSONObject.NULL)
    }

    private fun confere() {
        synchronized(this) { if (olhando) return; olhando = true }
        Thread {
            try {
                val fora = java.util.Collections.synchronizedList(ArrayList<String>())
                cada(outras()) { x ->
                    val id = x.optString("id")
                    val q = try { tvs.fala(x.optString("ip"), "GET", "/api/quem", null).takeIf { it.optString("id") == id } } catch (e: Exception) { null }
                    if (q == null) fora.add(id) else vistoEm[id] = System.currentTimeMillis()
                    sit[id] = Situacao(System.currentTimeMillis(), q)
                }
                // O roteador pode ter trocado o endereço: procura pela identificação.
                if (fora.isNotEmpty() && System.currentTimeMillis() - ultimaBusca > 120_000) {
                    ultimaBusca = System.currentTimeMillis(); val a = tvs.procura(); val novos = HashMap<String, String>()
                    for (i in 0 until a.length()) a.getJSONObject(i).let { q -> if (q.optString("id") in fora) { novos[q.optString("id")] = q.getString("ip"); vistoEm[q.optString("id")] = System.currentTimeMillis(); sit[q.optString("id")] = Situacao(System.currentTimeMillis(), q) } }
                    if (novos.isNotEmpty()) { troca { m -> m.forEach { x -> novos[x.optString("id")]?.let { x.put("ip", it) } } }; espalha() }
                }
            } catch (e: Throwable) { } finally { ultima = System.currentTimeMillis(); olhando = false }
        }.start()
    }

    /** De minuto em minuto troca a lista com uma tela sorteada: a que estava desligada se atualiza. */
    fun tique() {
        val eu0 = itens().firstOrNull { it.optString("id") == eu() } ?: return
        val ip = tvs.meuIp()
        if (ip.isNotEmpty() && (eu0.optString("ip") != ip || eu0.optString("nome") != nome())) { troca { m -> m.filter { it.optString("id") == eu() }.forEach { it.put("ip", ip).put("nome", nome()).put("orient", orient()) } }; espalha(); return }
        val x = outras().shuffled().firstOrNull() ?: return
        val dela = tvs.fala(x.optString("ip"), "GET", "/api/telas?bruta=1", null)
        if (!recebe(dela) && lista().optLong("v") > dela.optLong("v")) tvs.fala(x.optString("ip"), "POST", "/api/telas", JSONObject().put("acao", "lista").put("lista", lista()))
    }
}

package br.tvindoor.app

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Acha outras TVs com o app no mesmo Wi-Fi e copia a montagem para elas. */
class Tvs(private val midia: Midia, private val cfg: () -> JSONObject, private val chaves: (String) -> List<Pair<String, String>>) {
    private val porta = 8090
    @Volatile private var copia = JSONObject().put("fase", "parado")
    @Volatile private var copiando = false
    /** Chave combinada com a TV principal ou com as que seguem esta: abre a porta mesmo com o painel fechado para o Wi-Fi. */
    @Volatile var chave: () -> String = { "" }
    /** Código que a tela cadastrada naquele endereço aceita: entra mesmo com PIN. */
    @Volatile var chaveTela: (String) -> String = { "" }
    fun meuIp(): String = meus().firstOrNull()?.hostAddress ?: ""

    private fun meus(): List<Inet4Address> = try {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().filter { it.isSiteLocalAddress }
    } catch (e: Exception) { emptyList() }

    fun procura(): JSONArray {
        val eu = meus().mapNotNull { it.hostAddress }
        val alvos = eu.map { it.substringBeforeLast('.') }.distinct().take(2)
            .flatMap { p -> (1..254).map { "$p.$it" } }.filter { it !in eu }
        val pool = Executors.newFixedThreadPool(64)
        val achadas = java.util.Collections.synchronizedList(ArrayList<JSONObject>())
        for (ip in alvos) pool.execute {
            try {
                Socket().use { it.connect(InetSocketAddress(ip, porta), 500) }
                val j = pede(ip, "GET", "/api/quem", null)
                if (j.optString("app") == "tvindoor") achadas.add(j.put("ip", ip))
            } catch (e: Exception) { }
        }
        pool.shutdown()
        pool.awaitTermination(12, TimeUnit.SECONDS)
        pool.shutdownNow()
        val out = JSONArray()
        synchronized(achadas) { achadas.sortedBy { it.optString("ip").substringAfterLast('.').toIntOrNull() ?: 0 }.forEach { out.put(it) } }
        return out
    }

    private class Recusa(m: String) : Exception(m)

    private fun conecta(ip: String, metodo: String, path: String, codigo: String? = null): HttpURLConnection {
        val c = URL("http://$ip:$porta$path").openConnection() as HttpURLConnection
        c.connectTimeout = 4000; c.readTimeout = 60000; c.requestMethod = metodo
        (codigo ?: chaveTela(ip)).let { if (it.isNotEmpty()) c.setRequestProperty("X-Tela", it) }
        if (path == "/api/live" || path == "/api/seguir") chave().let { if (it.isNotEmpty()) c.setRequestProperty("X-Segue", it) }
        return c
    }

    private fun resposta(c: HttpURLConnection): JSONObject {
        val code = c.responseCode
        val t = try { (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: "" } catch (e: Exception) { "" }
        if (code !in 200..299) {
            val e = try { JSONObject(t).optString("error") } catch (x: Exception) { "" }
            throw Recusa(when (e) { "" -> "A TV respondeu com erro $code."; "pin" -> "Essa TV tem PIN. Cadastre ela no menu Telas primeiro."; else -> e })
        }
        return JSONObject(t.ifEmpty { "{}" })
    }

    private fun pede(ip: String, metodo: String, path: String, corpo: JSONObject?, codigo: String? = null): JSONObject {
        val c = conecta(ip, metodo, path, codigo)
        if (corpo != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.outputStream.use { it.write(corpo.toString().toByteArray(Charsets.UTF_8)) }
        }
        return resposta(c)
    }

    fun estado(): JSONObject = copia
    fun falaTela(ip: String, metodo: String, path: String, corpo: JSONObject?, codigo: String): JSONObject = pede(ip, metodo, path, corpo, codigo)
    fun fala(ip: String, metodo: String, path: String, corpo: JSONObject?): JSONObject = pede(ip, metodo, path, corpo)

    /** Manda o mesmo comando para todas as TVs do Wi-Fi. Devolve quantas aceitaram. */
    fun avisa(path: String, corpo: JSONObject): Int {
        val l = procura()
        return (0 until l.length()).count { try { pede(l.getJSONObject(it).getString("ip"), "POST", path, corpo); true } catch (e: Exception) { false } }
    }

    /** alvos: [{ip, nome}]  partes: {galeria, itens, qrs, noticias, nuvem, auto} */
    fun copia(alvos: JSONArray, partes: JSONObject): String? {
        for (i in 0 until alvos.length()) {
            val ip = alvos.getJSONObject(i).optString("ip")
            if (!Regex("\\d{1,3}(\\.\\d{1,3}){3}").matches(ip) || !(InetAddress.getByName(ip).isSiteLocalAddress || Agencia.ehTs(ip))) return "Endereço inválido."
        }
        synchronized(this) { if (copiando) return "Já existe uma cópia em andamento."; copiando = true }
        Thread {
            val res = JSONArray()
            try {
                for (i in 0 until alvos.length()) {
                    val a = alvos.getJSONObject(i)
                    val nome = a.optString("nome").ifEmpty { a.optString("ip") }
                    val base = { f: Int, t: Int -> JSONObject().put("fase", "copiando").put("tv", nome).put("feitos", f).put("total", t).put("resultado", JSONArray(res.toString())) }
                    copia = base(0, 0)
                    val erro = try { uma(a.getString("ip"), partes) { f, t -> copia = base(f, t) }; "" }
                        catch (e: Recusa) { e.message ?: "Erro" } catch (e: Exception) { "A conexão com esta TV caiu." }
                    res.put(JSONObject().put("ip", a.getString("ip")).put("nome", nome).put("erro", erro))
                }
            } finally {
                copia = JSONObject().put("fase", "pronto").put("resultado", res)
                copiando = false
            }
        }.start()
        return null
    }

    private fun arquivos(v: Any?, out: LinkedHashSet<String>) {
        when (v) {
            is JSONObject -> v.keys().forEach { arquivos(v.opt(it), out) }
            is JSONArray -> for (i in 0 until v.length()) arquivos(v.opt(i), out)
            is String -> if (v.startsWith("/media/")) out.add(v.removePrefix("/media/"))
        }
    }

    private fun uma(ip: String, partes: JSONObject, passo: (Int, Int) -> Unit) {
        val meu = JSONObject(cfg().toString())
        val dela = pede(ip, "GET", "/api/config", null)
        val leva = JSONObject()
        val campos = ArrayList<String>()
        if (partes.optBoolean("galeria")) campos += listOf("galeria", "prog", "trans", "tema", "div")
        if (partes.optBoolean("itens")) campos += listOf("itens", "cores", "logo", "logoO", "logoM", "nome", "cidade", "insta", "posModo", "dolar")
        if (partes.optBoolean("ag")) campos += "ag"
        if (partes.optBoolean("qrs")) campos += "qrs"
        if (partes.optBoolean("noticias")) campos += "noticias"
        if (partes.optBoolean("nuvem")) campos += "nuvem"
        if (partes.optBoolean("auto")) campos += listOf("live", "posts")
        for (k in campos) if (meu.has(k)) leva.put(k, meu.get(k))
        // Sem levar os QR codes ou as notícias, as ligações com eles não existem do outro lado.
        val dq = leva.optJSONObject("div")?.optJSONObject("q")
        val pr = leva.optJSONArray("prog")
        for (g in (0 until (pr?.length() ?: 0)).map { pr!!.optJSONObject(it)?.optJSONArray("itens") } + listOf(leva.optJSONArray("galeria"), dq?.optJSONObject("lado")?.optJSONArray("itens"), dq?.optJSONObject("rod")?.optJSONArray("itens")))
            if (g != null) for (i in 0 until g.length()) g.optJSONObject(i)?.let { x ->
                if (!partes.optBoolean("qrs")) x.put("qr", 0)
                if (!partes.optBoolean("noticias") && x.has("fonteN")) x.put("fonteN", 0)
            }
        if (!partes.optBoolean("qrs")) for (k in listOf("lado", "rod")) dq?.optJSONObject(k)?.put("qr", 0)
        val nomes = LinkedHashSet<String>()
        arquivos(leva, nomes)
        var texto = leva.toString()
        var i = 0
        passo(0, nomes.size)
        for (n in nomes) {
            val f = midia.acha(n)
            if (f.exists()) {
                val tem = pede(ip, "GET", "/api/tem?nome=${f.name}&tam=${f.length()}", null).optBoolean("tem")
                if (!tem) {
                    val c = conecta(ip, "POST", "/api/upload?slot=" + f.name.substringBefore('-') + "&ext=" + f.extension + "&nome=" + f.name)
                    c.doOutput = true
                    c.setRequestProperty("Content-Type", "application/octet-stream")
                    c.setFixedLengthStreamingMode(f.length())
                    c.outputStream.use { o -> f.inputStream().use { it.copyTo(o, 65536) } }
                    val url = resposta(c).optString("url")
                    if (url.isEmpty()) throw Recusa("Não foi possível enviar um arquivo.")
                    if (url != "/media/$n") texto = texto.replace(JSONObject.quote("/media/$n"), JSONObject.quote(url))
                }
            }
            passo(++i, nomes.size)
        }
        val pronto = JSONObject(texto)
        for (k in pronto.keys()) dela.put(k, pronto.get(k))
        pede(ip, "POST", "/api/config", dela)
        for (p in listOf("nuvem", "auto")) if (partes.optBoolean(p))
            for ((path, k) in chaves(p)) if (k.isNotEmpty()) pede(ip, "POST", path, JSONObject().put("chave", k))
    }
}

package br.tvindoor.app

import android.content.Context
import android.text.Html
import android.util.Xml
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Clima (MET Norway, CC BY 4.0; cidade pelo OpenStreetMap/Nominatim) e notícias por RSS.
 * Tudo fica guardado na TV e só é pedido de novo depois do prazo, como os serviços exigem.
 */
class Online(private val ctx: Context) {
    private val climaFile = File(ctx.filesDir, "clima.json")
    private val geoFile = File(ctx.filesDir, "geo.json")
    private val ua = "TVIndoor/1.0 (+https://github.com/marcellomazzini/LauncherStore)"
    private var climaRetry = 0L
    private val rssEspera = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val rssVez = java.util.concurrent.ConcurrentHashMap<String, Any>()
    private fun rssArq(key: String) = File(ctx.filesDir, "rss-" + Integer.toHexString(key.hashCode()) + ".json")

    private class Resp(val code: Int, val body: ByteArray, val expires: Long)

    /** Alguns sites redirecionam com acento sem codificar, o que quebra o pedido seguinte. */
    private fun limpo(l: String) = buildString {
        val b = l.toByteArray(if (l.all { it.code < 256 }) Charsets.ISO_8859_1 else Charsets.UTF_8)
        for (x in b) { val v = x.toInt() and 255; if (v in 33..126) append(v.toChar()) else append("%%%02X".format(v)) }
    }
    private fun get(url: String, max: Int = 4_000_000): Resp {
        var u = URL(url)
        for (i in 0..5) {
            if (u.protocol != "http" && u.protocol != "https") throw Exception("endereço inválido")
            val c = u.openConnection() as HttpURLConnection
            c.connectTimeout = 10000; c.readTimeout = 15000; c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", ua)
            // Alguns sites recusam quem não diz o que aceita receber.
            c.setRequestProperty("Accept", "application/rss+xml, application/xml, text/xml, application/json, */*;q=0.8"); c.setRequestProperty("Accept-Language", "pt-BR,pt;q=0.9")
            try {
                val code = c.responseCode
                if (code in 300..399 && code != 304) {
                    u = URL(u, limpo(c.getHeaderField("Location") ?: throw Exception("redirecionamento")))
                    continue
                }
                if (code !in 200..299) throw Exception("HTTP $code")
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16384)
                c.inputStream.use { s ->
                    while (true) {
                        val n = s.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > max) throw Exception("resposta grande demais")
                    }
                }
                return Resp(code, out.toByteArray(), c.expiration)
            } finally { c.disconnect() }
        }
        throw Exception("muitos redirecionamentos")
    }

    fun duraYt(id: String): Double {
        if (!Regex("[A-Za-z0-9_-]{11}").matches(id)) return 0.0
        return Regex("\"lengthSeconds\":\"(\\d{1,6})\"").find(String(get("https://www.youtube.com/watch?v=$id").body))?.groupValues?.get(1)?.toDouble() ?: 0.0
    }

    private fun read(f: File): JSONObject = try { JSONObject(f.readText()) } catch (e: Throwable) { JSONObject() }

    // ---------------------------------------------------------------- clima
    @Synchronized
    fun clima(cidade: String): JSONObject {
        val city = cidade.trim()
        if (city.isEmpty()) return JSONObject()
        val now = System.currentTimeMillis()
        var cache = read(climaFile)
        val same = cache.optString("cidade") == city
        if ((!same || !cache.has("dias") || now > cache.optLong("ate")) && now > climaRetry || (!same && climaRetry - now > 60_000)) {
            try {
                var geo = read(geoFile)
                if (geo.optString("cidade") != city) {
                    val r = JSONArray(String(get("https://nominatim.openstreetmap.org/search?format=json&limit=1&accept-language=pt-BR&q=" +
                        URLEncoder.encode(city, "UTF-8")).body, Charsets.UTF_8))
                    if (r.length() == 0) { climaRetry = now + 60_000; return JSONObject().put("erro", "Cidade não encontrada") }
                    val o = r.getJSONObject(0)
                    geo = JSONObject().put("cidade", city).put("lat", o.getString("lat")).put("lon", o.getString("lon"))
                    geoFile.writeText(geo.toString())
                }
                val f = { k: String -> String.format(Locale.US, "%.3f", geo.getString(k).toDouble()) }
                val resp = get("https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=${f("lat")}&lon=${f("lon")}")
                val ts = JSONObject(String(resp.body, Charsets.UTF_8)).getJSONObject("properties").getJSONArray("timeseries")
                val horas = JSONArray()
                for (i in 0 until minOf(ts.length(), 60)) {
                    val t = ts.getJSONObject(i); val d = t.getJSONObject("data")
                    val s = (d.optJSONObject("next_1_hours") ?: d.optJSONObject("next_6_hours"))
                        ?.optJSONObject("summary")?.optString("symbol_code") ?: ""
                    horas.put(JSONObject().put("t", iso(t.getString("time")))
                        .put("g", d.getJSONObject("instant").getJSONObject("details").getDouble("air_temperature")).put("s", s))
                }
                // No mínimo 3 horas de cache, mais alguns minutos para espalhar os pedidos.
                val ate = maxOf(resp.expires, now + 3 * 3600_000L) + (Math.random() * 600_000).toLong()
                cache = JSONObject().put("cidade", city).put("ate", ate).put("horas", horas).put("dias", dias(ts))
                climaFile.writeText(cache.toString())
            } catch (e: Throwable) { climaRetry = now + 5 * 60_000 }
        }
        if (cache.optString("cidade") != city) return JSONObject().put("erro", "Sem internet")
        val hs = cache.optJSONArray("horas") ?: return JSONObject()
        var best: JSONObject? = null
        for (i in 0 until hs.length()) {
            val h = hs.getJSONObject(i)
            if (best == null || Math.abs(h.getLong("t") - now) < Math.abs(best.getLong("t") - now)) best = h
        }
        if (best == null || Math.abs(best.getLong("t") - now) > 4 * 3600_000L) return JSONObject().put("erro", "Sem internet")
        return JSONObject().put("cidade", city.substringBefore(",").trim()).put("graus", Math.round(best.getDouble("g"))).put("codigo", best.optString("s")).put("dias", proximos(cache.optJSONArray("dias"), now))
    }

    private fun dia(t: Long) = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date(t))

    /** Mínima, máxima e o tempo do meio do dia, para cada data da previsão. */
    private fun dias(ts: JSONArray): JSONArray {
        val m = LinkedHashMap<String, JSONObject>()
        val cal = java.util.Calendar.getInstance()
        for (i in 0 until ts.length()) {
            val x = ts.getJSONObject(i); val d = x.getJSONObject("data"); val t = iso(x.getString("time"))
            val g = d.getJSONObject("instant").getJSONObject("details").getDouble("air_temperature")
            val o = m.getOrPut(dia(t)) { JSONObject().put("d", dia(t)).put("min", g).put("max", g).put("n", 0).put("s", "").put("dif", 99) }
            o.put("min", minOf(o.getDouble("min"), g)).put("max", maxOf(o.getDouble("max"), g)).put("n", o.getInt("n") + 1)
            val s = (d.optJSONObject("next_6_hours") ?: d.optJSONObject("next_1_hours"))?.optJSONObject("summary")?.optString("symbol_code") ?: ""
            cal.timeInMillis = t
            val dif = Math.abs(cal.get(java.util.Calendar.HOUR_OF_DAY) - 11)
            if (s.isNotEmpty() && dif < o.getInt("dif")) o.put("dif", dif).put("s", s)
        }
        return JSONArray(m.values.filter { it.getInt("n") >= 4 })
    }

    private fun proximos(l: JSONArray?, now: Long): JSONArray {
        val r = JSONArray(); val hoje = dia(now)
        for (i in 0 until (l?.length() ?: 0)) {
            val x = l!!.getJSONObject(i)
            if (x.getString("d") > hoje && r.length() < 3) r.put(JSONObject().put("d", x.getString("d"))
                .put("min", Math.round(x.getDouble("min"))).put("max", Math.round(x.getDouble("max"))).put("s", x.getString("s").replace("_night", "_day")))
        }
        return r
    }

    private fun iso(s: String): Long {
        val f = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        f.timeZone = TimeZone.getTimeZone("UTC")
        return f.parse(s)?.time ?: 0L
    }

    // ---------------------------------------------------------------- dólar
    private val dolarFile = File(ctx.filesDir, "dolar.json")
    private var dolarRetry = 0L

    /** Comercial e turismo pela AwesomeAPI; se ela falhar, o comercial vem do último boletim do Banco Central. */
    @Synchronized
    fun dolar(): JSONObject {
        val now = System.currentTimeMillis()
        val cache = read(dolarFile)
        if (cache.has("com") && now < cache.optLong("ate")) return cache
        if (now >= dolarRetry) {
            val o = JSONObject()
            try {
                val j = JSONObject(String(get("https://economia.awesomeapi.com.br/json/last/USD-BRL,USD-BRLT").body, Charsets.UTF_8))
                for ((k, n) in listOf("com" to "USDBRL", "tur" to "USDBRLT")) j.optJSONObject(n)?.let { x ->
                    o.put(k, JSONObject().put("v", x.getString("bid").toDouble()).put("p", x.optString("pctChange").toDoubleOrNull() ?: 0.0)
                        .put("t", x.getString("timestamp").toLong() * 1000).put("fonte", "AwesomeAPI"))
                }
            } catch (e: Throwable) { }
            if (!o.has("com")) try {
                val dia = SimpleDateFormat("MM-dd-yyyy", Locale.US)
                val a = JSONObject(String(get("https://olinda.bcb.gov.br/olinda/servico/PTAX/versao/v1/odata/CotacaoDolarPeriodo(dataInicial=@dataInicial,dataFinalCotacao=@dataFinalCotacao)?@dataInicial='" +
                    dia.format(now - 7 * 86400_000L) + "'&@dataFinalCotacao='" + dia.format(now) + "'&\$format=json").body, Charsets.UTF_8)).getJSONArray("value")
                val u = (0 until a.length()).map { a.getJSONObject(it) }.sortedBy { it.getString("dataHoraCotacao") }.last()
                val h = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                h.timeZone = TimeZone.getTimeZone("America/Sao_Paulo")
                o.put("com", JSONObject().put("v", u.getDouble("cotacaoVenda")).put("t", h.parse(u.getString("dataHoraCotacao").take(19))?.time ?: now).put("fonte", "Banco Central"))
            } catch (e: Throwable) { }
            if (o.has("com")) {
                // Sem o turismo de agora, o de poucas horas atrás ainda serve.
                if (!o.has("tur")) cache.optJSONObject("tur")?.let { if (now - it.optLong("t") < 6 * 3600_000L) o.put("tur", it) }
                o.put("ate", now + 10 * 60_000L); dolarFile.writeText(o.toString()); return o
            }
            dolarRetry = now + 2 * 60_000
        }
        // Cotação velha confunde mais do que ajuda.
        return if (cache.has("com") && now - cache.optLong("ate") < 6 * 3600_000L) cache else JSONObject().put("erro", "Cotação indisponível agora")
    }

    // ------------------------------------------------------------- notícias
    /** titulo: cada assunto em palavras; quando vem, só ficam as notícias com algum assunto inteiro no título. */
    fun rss(urls: List<String>, titulo: List<List<String>> = emptyList()): JSONObject {
        if (urls.isEmpty()) return JSONObject().put("itens", JSONArray())
        val key = urls.joinToString("|") + if (titulo.isEmpty()) "" else "|t:" + titulo.joinToString(";") { it.joinToString(" ") }
        // Cada fonte espera só por ela mesma: uma lenta não segura as outras.
        val nova = Any()
        return synchronized(rssVez.putIfAbsent(key, nova) ?: nova) { rssDe(urls, key, titulo) }
    }
    private fun noTitulo(l: JSONArray, titulo: List<List<String>>): JSONArray {
        if (titulo.isEmpty()) return l
        val o = JSONArray()
        // O Google mistura páginas do próprio site ("Anuncie", "Gente de Mauá") com as notícias: saem as de menos de 5 palavras e as de cadastro.
        val pagina = Regex("^ (anuncie|cadastre|guia comercial|voz do bairro|bairros de) | mini cv ")
        for (i in 0 until l.length()) { val s = simples(l.getJSONObject(i).optString("t")); if (s.split(' ').size < 5 || pagina.containsMatchIn(" $s ")) continue; val t = " " + simples(l.getJSONObject(i).optString("t")) + " "; if (titulo.any { a -> a.all { t.contains(" $it ") || t.contains(" ${it}s ") } }) o.put(l.getJSONObject(i)) }
        return o
    }

    private val testes = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Long>>()
    private val dia = Regex("<(?:pubDate|published|updated|dc:date)[^>]*>(?:<!\\[CDATA\\[)?\\s*(?:[^<\\d]*(\\d{1,2}) ([A-Za-z]{3})[a-z]* (\\d{4})|(\\d{4})-(\\d{2})-(\\d{2}))", RegexOption.IGNORE_CASE)
    private val meses = listOf("jan", "feb|fev", "mar", "apr|abr", "may|mai", "jun", "jul", "aug|ago", "sep|set", "oct|out", "nov", "dec|dez")
    /** Alguns jornais fecham e deixam a lista antiga no ar. Vale se houver notícia dos últimos 7 dias, ou se a fonte não traz data. */
    private fun recente(b: ByteArray): Boolean {
        val s = String(b, Charsets.ISO_8859_1); val i = Regex("<(?:item|entry)[\\s>]").find(s)?.range?.first ?: return true
        val c = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")); var tem = false; val corte = System.currentTimeMillis() - 8 * 86_400_000L
        for (m in dia.findAll(s, i)) {
            val g = m.groupValues
            val mes = if (g[4].isEmpty()) meses.indexOfFirst { g[2].lowercase() in it.split('|') } else g[5].toInt() - 1
            if (mes !in 0..11) continue
            tem = true; c.clear(); c.set((g[3] + g[4]).toInt(), mes, (g[1] + g[6]).toInt()); if (c.timeInMillis > corte) return true
        }
        return !tem
    }
    /** A fonte abre e traz notícias? Vale por 6 horas; se falhou, tenta de novo depois de 5 minutos. */
    /** Devolve "" se a fonte abre direto, "google" se só pelo Google Notícias, ou o motivo da falha. */
    fun testa(urls: List<String>): String {
        val key = urls.joinToString("|"); val now = System.currentTimeMillis()
        testes[key]?.let { if (now < it.second) return it.first }
        var r = "Nenhuma notícia nesse link"; var ok = false
        for (u in urls) try {
            val b = get(u).body
            if (parse(b, u).length() == 0) r = "O site mandou uma lista vazia ou em outro formato." else if (!recente(b)) r = "O site não atualiza essa lista há mais de 7 dias."
            else { r = if (u.startsWith("https://news.google.com/")) "google" else ""; ok = true; break }
        } catch (e: Throwable) { r = motivo(e, u) }
        testes[key] = r to now + if (ok) 6 * 3600_000L else 5 * 60_000L
        return r
    }
    /** Diz por que a fonte não abriu, em vez de um erro só para tudo. */
    private fun motivo(e: Throwable, u: String): String {
        val g = u.startsWith("https://news.google.com/"); val cod = Regex("^HTTP (\\d+)").find(e.message ?: "")?.groupValues?.get(1)
        return when {
            cod != null && g && cod in listOf("403", "429", "503") -> "O Google recusou a busca desta TV (código $cod). Ele limita acessos automáticos. Espere um pouco e tente de novo."
            cod != null -> (if (g) "O Google" else "O site") + " respondeu com erro (código $cod)."
            e is java.net.UnknownHostException -> "A TV está sem internet ou não achou o endereço."
            e is javax.net.ssl.SSLException -> "A conexão segura falhou. Confira a data e a hora da TV."
            e is java.net.SocketTimeoutException -> (if (g) "O Google" else "O site") + " demorou demais para responder."
            e is OutOfMemoryError -> "Faltou memória na TV para ler as notícias."
            e is org.xmlpull.v1.XmlPullParserException -> (if (g) "O Google" else "O site") + " não mandou uma lista de notícias, e sim outra página."
            else -> "Não foi possível ler a fonte (" + e.javaClass.simpleName + (e.message?.let { ": " + it.take(80) } ?: "") + ")."
        }
    }
    fun denovo() { rssEspera.clear() }
    private fun rssDe(urls: List<String>, key: String, titulo: List<List<String>>): JSONObject {
        val now = System.currentTimeMillis()
        val cache = read(rssArq(key))
        val same = cache.optString("fonte") == key
        if (same && now < cache.optLong("ate")) return cache
        if (same && now < (rssEspera[key] ?: 0L)) return cache
        var err = "Não foi possível ler o RSS"
        for (u in urls) {
            try {
                val itens = noTitulo(parse(get(u).body, u), titulo)
                fotos(itens)
                if (itens.length() == 0) { err = "Nenhuma notícia nesse link"; continue }
                for (i in 10 until itens.length()) itens.getJSONObject(i).let { if (it.optString("img").isEmpty() && it.optString("l").isNotEmpty() && !it.optString("l").startsWith("https://news.google.com/")) it.put("pend", true) }
                val o = JSONObject().put("fonte", key).put("ate", now + 15 * 60_000).put("itens", itens)
                rssArq(key).writeText(o.toString())
                if (itens.length() > 10) Thread { maisFotos(key, JSONObject(o.toString())) }.apply { isDaemon = true; start() }
                return o
            } catch (e: Throwable) { err = motivo(e, u) }
        }
        rssEspera[key] = now + 2 * 60_000
        return if (same) cache else JSONObject().put("itens", JSONArray()).put("erro", err)
    }

    /** Fotos da 11ª notícia em diante: de 10 em 10, sem segurar a lista. A TV recebe na próxima leitura. */
    private fun maisFotos(key: String, o: JSONObject) {
        try {
            val itens = o.getJSONArray("itens"); var de = 10
            while (de < itens.length()) {
                fotos(itens, de); de += 10
                synchronized(rssVez[key] ?: return) { if (read(rssArq(key)).optLong("ate") != o.getLong("ate")) return; rssArq(key).writeText(o.toString()) }
                Thread.sleep(1500)
            }
        } catch (e: Throwable) { }
    }

    private val ogImg = listOf(
        Regex("<meta[^>]+(?:property|name)=[\"'](?:og:image|twitter:image)[\"'][^>]+content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE),
        Regex("<meta[^>]+content=[\"']([^\"']+)[\"'][^>]+(?:property|name)=[\"'](?:og:image|twitter:image)[\"']", RegexOption.IGNORE_CASE))

    /** Capas já encontradas, para não abrir a mesma matéria de novo a cada 15 minutos. */
    private val capas = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, String>?) = size > 1500
    }

    /** Imagem de compartilhar da matéria. Lê só o começo da página, onde ela fica. */
    private fun capa(link: String): String {
        synchronized(capas) { capas[link]?.let { return it } }
        var u = URL(link)
        for (i in 0..5) {
            if (u.protocol != "http" && u.protocol != "https") return ""
            val c = u.openConnection() as HttpURLConnection
            c.connectTimeout = 7000; c.readTimeout = 7000; c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", ua)
            try {
                val code = c.responseCode
                if (code in 300..399) { u = URL(u, c.getHeaderField("Location") ?: return ""); continue }
                if (code !in 200..299) return ""
                val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(16384)
                c.inputStream.use { s ->
                    while (out.size() < 600_000) {
                        val n = s.read(buf); if (n < 0) break
                        out.write(buf, 0, n)
                        if (String(buf, 0, n, Charsets.ISO_8859_1).contains("</head", true)) break
                    }
                }
                val h = out.toString("UTF-8")
                val r = ogImg.firstNotNullOfOrNull { it.find(h) }?.groupValues?.get(1)?.replace("&amp;", "&") ?: return ""
                return URL(u, r).toString().also { synchronized(capas) { capas[link] = it } }
            } finally { c.disconnect() }
        }
        return ""
    }

    /** Foto pequena demais para uma TV, pelo tamanho escrito no endereço. */
    private fun pequena(u: String) = listOf(Regex("[?&](?:fit|resize|w|width|h|height|altura|largura)=(\\d+)", RegexOption.IGNORE_CASE), Regex("-(\\d{2,3})x\\d{2,3}\\.(?:jpe?g|png|webp)", RegexOption.IGNORE_CASE))
        .any { r -> (r.find(u)?.groupValues?.get(1)?.toIntOrNull() ?: 9999) < 700 }

    /** Nem todo RSS traz a foto da matéria em tamanho bom: nesses casos, usa a capa da própria página. */
    /** O Diário do Grande ABC manda a miniatura no RSS; a mesma foto, em tamanho bom, fica em outro endereço. */
    private val dgabc = Regex("^https?://(?:www\\.)?dgabc\\.com\\.br/Imagens/.*?/(\\d{10,}\\.(?:jpe?g|png|webp))(?:\\?.*)?$", RegexOption.IGNORE_CASE)
    private fun maior(u: String) = dgabc.find(u)?.let { "https://www.dgabc.com.br/img/" + it.groupValues[1] } ?: u

    private fun fotos(itens: JSONArray, de: Int = 0) {
        for (i in de until minOf(de + 10, itens.length())) itens.getJSONObject(i).let { it.put("img", maior(it.optString("img"))) }
        val l = (de until minOf(de + 10, itens.length())).map { itens.getJSONObject(it) }
            .filter { it.optString("l").isNotEmpty() && !it.optString("l").startsWith("https://news.google.com/") && (it.optString("img").isEmpty() || it.optBoolean("fraca") || pequena(it.optString("img"))) }
        val achou = java.util.concurrent.ConcurrentHashMap<JSONObject, String>()
        val t = l.map { x -> val link = x.getString("l"); Thread {
            try { capa(link).let { if (it.isNotEmpty()) achou[x] = it } } catch (e: Throwable) { }
        }.apply { isDaemon = true; start() } }
        val fim = System.currentTimeMillis() + 9000
        for (x in t) x.join(maxOf(1, fim - System.currentTimeMillis()))
        for (x in l) achou[x]?.let { x.put("img", it) }
        for (i in de until minOf(de + 10, itens.length())) itens.getJSONObject(i).let { it.remove("fraca"); it.remove("pend") }
    }

    @Suppress("DEPRECATION")
    private fun texto(s: String): String = Html.fromHtml(s).toString().replace(Regex("\\s+"), " ").trim()

    /** A primeira imagem que parece foto: pula logotipos em SVG e os pontos invisíveis de contagem de acesso. */
    private fun fotoDo(html: String): String = imgTag.findAll(html).filter { m ->
        val u = m.groupValues[1].lowercase()
        !Regex("(width|height)\\s*[=:]\\s*[\"']?1(px)?[\"';\\s/>]", RegexOption.IGNORE_CASE).containsMatchIn(m.value) &&
            !Regex("\\.svg|\\.gif|logo|pixel|track|count|/ebc\\.png|1x1|^data:").containsMatchIn(u)
    }.firstOrNull()?.groupValues?.get(1) ?: ""

    private val imgTag = Regex("<img[^>]+src=[\"']([^\"']+)[\"'][^>]*>?", RegexOption.IGNORE_CASE)

    private fun parse(body: ByteArray, base: String): JSONArray {
        val out = JSONArray()
        val p = Xml.newPullParser()
        try { p.setFeature(Xml.FEATURE_RELAXED, true) } catch (e: Throwable) { }
        try { p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false) } catch (e: Throwable) { }
        p.setInput(ByteArrayInputStream(body), null)
        var dentro = false; var titulo = ""; var img = ""; var html = ""; var tag = ""; var lk = ""; var fraca = false; var de = ""; var data = ""
        try {
            while (out.length() < 100) {
                when (p.next()) {
                    XmlPullParser.END_DOCUMENT -> return out
                    XmlPullParser.START_TAG -> {
                        val n = p.name.lowercase()
                        if (n == "item" || n == "entry") { dentro = true; titulo = ""; img = ""; html = ""; lk = ""; fraca = false; de = ""; data = "" }
                        else if (dentro) {
                            tag = n
                            val u = p.getAttributeValue(null, "url") ?: p.getAttributeValue(null, "href") ?: ""
                            if (n == "link" && lk.isEmpty() && (p.getAttributeValue(null, "rel") ?: "alternate") == "alternate") lk = p.getAttributeValue(null, "href") ?: ""
                            val tipo = (p.getAttributeValue(null, "type") ?: "") + (p.getAttributeValue(null, "medium") ?: "")
                            val ehImg = tipo.contains("image") || Regex("\\.(jpe?g|png|webp)(\\?.*)?$", RegexOption.IGNORE_CASE).containsMatchIn(u)
                            if (u.isNotEmpty() && (n == "media:content" || n == "enclosure" || n == "content" || n == "link") && ehImg) img = u
                            else if (n == "media:thumbnail" || n == "thumbnail") { if (img.isEmpty()) img = u }
                        }
                    }
                    XmlPullParser.TEXT -> if (dentro) {
                        val x = p.text ?: ""
                        when (tag) {
                            "title" -> titulo += x
                            "source" -> de += x
                            "pubdate" -> data += x
                            "link" -> if (x.isNotBlank()) lk = x.trim()
                            "imagem-destaque", "image", "imagem", "url" -> if (x.trim().startsWith("http")) img = x.trim()
                            // O corpo da matéria (content:encoded) fica de fora: traz miniaturas de outras notícias.
                            "description", "summary", "content" -> html += x
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val n = p.name.lowercase()
                        if (n == "item" || n == "entry") {
                            dentro = false
                            if (img.isEmpty()) { fraca = true; img = fotoDo(html).ifEmpty { fotoDo(html.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")) } }
                            // Google Notícias: o título termina com o nome do site, que vai para a linha da fonte.
                            de = if (lk.startsWith("https://news.google.com/")) texto(de) else ""
                            val t = texto(titulo).let { if (de.isNotEmpty()) (if (it == "- $de") "" else it.removeSuffix(" - $de")) else it }
                            if (img.isNotEmpty()) img = try { URL(URL(base), img.replace("&amp;", "&")).toString() } catch (e: Throwable) { "" }
                            lk = try { URL(URL(base), lk.replace("&amp;", "&")).toString().takeIf { lk.isNotEmpty() } ?: "" } catch (e: Throwable) { "" }
                            // O Google às vezes manda notícia de anos atrás no meio das da semana.
                            val velha = de.isNotEmpty() && try { System.currentTimeMillis() - (SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).parse(data.trim())?.time ?: Long.MAX_VALUE) > 8 * 86_400_000L } catch (e: Throwable) { false }
                            // Reserva pelo Google: páginas do próprio site ("Fale conosco") têm título de uma a três palavras.
                            if (base.contains("when%3A2d") && t.split(' ').size < 4) { tag = ""; continue }
                            // O Terra mistura anúncios de lojas ("Black Friday") com as notícias.
                            val anuncio = lk.startsWith("https://www.terra.com.br/especiais/")
                            if (t.isNotEmpty() && !velha && !anuncio) out.put(JSONObject().put("t", t).put("img", img).put("l", lk).put("fraca", fraca).apply { if (de.isNotEmpty()) put("s", de) })
                        }
                        tag = ""
                    }
                }
            }
        } catch (e: Throwable) { if (out.length() == 0) throw e }
        return out
    }

    companion object {
        fun semAcento(s: String): String = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
        /** Sem acento, em minúsculas e só com letras e números. */
        fun simples(s: String): String = semAcento(s).lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()
    }
}

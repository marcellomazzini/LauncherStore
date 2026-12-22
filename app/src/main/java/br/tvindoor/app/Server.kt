package br.tvindoor.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.webkit.MimeTypeMap
import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Method
import fi.iki.elonen.NanoHTTPD.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream

class Server(private val ctx: Context) : NanoHTTPD(8090) {
    private val media = File(ctx.filesDir, "media").also { it.mkdirs() }
    private val cfgFile = File(ctx.filesDir, "config.json")
    private val pinFile = File(ctx.filesDir, "pin.txt")
    private val tgFile = File(ctx.filesDir, "tg.json")
    private val online = Online(ctx)
    private val nuvem = Nuvem(ctx, media) { cfg() }
    private val tvs = Tvs(media, { cfg() }, { nuvem.chave() })
    @Volatile private var musica = "{}"
    private var lastForgot = 0L

    init {
        inst = this
        java.util.concurrent.Executors.newSingleThreadScheduledExecutor()
            .scheduleWithFixedDelay({ try { nuvem.tique() } catch (e: Throwable) { } }, 20, 60, java.util.concurrent.TimeUnit.SECONDS)
    }

    companion object { @Volatile var inst: Server? = null }

    fun config(): JSONObject = cfg()
    fun musicaEstado(s: String) { musica = s }

    @Volatile private var seen = 0
    private val tokens = HashSet<String>()
    private var fails = 0
    private var lockUntil = 0L

    private fun hash(p: String): String = java.security.MessageDigest.getInstance("SHA-256")
        .digest(("ws:$p").toByteArray()).joinToString("") { "%02x".format(it) }

    private fun pinSet() = pinFile.exists() && pinFile.readText().isNotBlank()

    // A própria TV (127.0.0.1) não precisa de PIN aqui; o PIN dela é pedido na tela.
    private fun authed(s: IHTTPSession): Boolean {
        if (!pinSet()) return true
        val ip = s.remoteIpAddress ?: ""
        if (ip == "127.0.0.1" || ip == "::1" || ip == "0:0:0:0:0:0:0:1") return true
        val t = s.headers["x-token"] ?: s.parms["token"].takeIf { s.uri == "/api/copia" } ?: return false
        return synchronized(tokens) { tokens.contains(t) }
    }

    private fun denied(): Response = newFixedLengthResponse(
        Response.Status.UNAUTHORIZED, "application/json; charset=utf-8", "{\"error\":\"pin\"}")
        .apply { closeConnection(true) } // o corpo do pedido não foi lido: não reaproveita a conexão

    private fun body(s: IHTTPSession): JSONObject {
        val f = HashMap<String, String>()
        s.parseBody(f)
        return JSONObject(f["postData"] ?: "{}")
    }

    private fun login(s: IHTTPSession): Response {
        val now = System.currentTimeMillis()
        if (now < lockUntil) return newFixedLengthResponse(
            Response.Status.FORBIDDEN, "application/json; charset=utf-8", "{\"error\":\"lock\"}")
        val pin = body(s).optString("pin")
        if (!pinSet() || hash(pin) == pinFile.readText().trim()) {
            fails = 0
            val t = java.util.UUID.randomUUID().toString()
            synchronized(tokens) { tokens.add(t) }
            return json(JSONObject().put("token", t).toString())
        }
        fails++
        if (fails >= 5) { fails = 0; lockUntil = now + 30_000 }
        return denied()
    }

    private fun tgJson(): JSONObject = try { JSONObject(tgFile.readText()) } catch (e: Exception) { JSONObject() }
    private fun tgCfg(): Boolean { val j = tgJson(); return j.optString("token").isNotEmpty() && j.optString("chat").isNotEmpty() }
    private fun tgSet() = tgCfg()

    private fun saveTg(s: IHTTPSession): Response {
        val b = body(s)
        val cur = tgJson()
        for (k in listOf("token", "chat")) {
            val v = b.optString(k).trim()
            if (b.has(k) && v.isNotEmpty()) cur.put(k, v)
        }
        tgFile.writeText(cur.toString())
        return json("{\"ok\":true}")
    }

    private fun sendTg(text: String): String? {
        if (!tgCfg()) return "Telegram não configurado."
        return try {
            val j = tgJson()
            val u = java.net.URL("https://api.telegram.org/bot" + j.getString("token") + "/sendMessage")
            val c = u.openConnection() as java.net.HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 8000; c.requestMethod = "POST"; c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.outputStream.use { it.write(JSONObject().put("chat_id", j.getString("chat")).put("text", text).toString().toByteArray(Charsets.UTF_8)) }
            if (c.responseCode in 200..299) null else "O Telegram recusou (confira token e chat ID)."
        } catch (e: Exception) { "Sem internet ou Telegram inacessível." }
    }

    private fun tgResult(err: String?): Response =
        if (err == null) json("{\"ok\":true}")
        else newFixedLengthResponse(Response.Status.BAD_REQUEST, "application/json; charset=utf-8",
            JSONObject().put("error", err).toString())

    // Esqueci o PIN: gera um PIN novo e manda só pelo Telegram (o antigo nunca fica legível).
    private fun forgot(): Response {
        val now = System.currentTimeMillis()
        if (!pinSet() || !tgSet()) return tgResult("Telegram não configurado.")
        if (now - lastForgot < 60_000) return tgResult("Aguarde 1 minuto para pedir de novo.")
        lastForgot = now
        val pin = "%04d".format(java.security.SecureRandom().nextInt(10000))
        val err = sendTg("Lembrete da senha da TV Indoor é: " + pin)
        if (err == null) { pinFile.writeText(hash(pin)); synchronized(tokens) { tokens.clear() } }
        return tgResult(err)
    }

    private fun setPin(s: IHTTPSession): Response {
        val pin = body(s).optString("pin")
        if (pin.isEmpty()) { pinFile.delete(); synchronized(tokens) { tokens.clear() } }
        else if (Regex("\\d{4}").matches(pin)) pinFile.writeText(hash(pin))
        else return newFixedLengthResponse(Response.Status.BAD_REQUEST, "application/json", "{\"error\":\"4 numeros\"}")
        return json("{\"ok\":true}")
    }

    private fun page(name: String): Response = newFixedLengthResponse(
        Response.Status.OK, "text/html; charset=utf-8",
        ctx.assets.open(name).bufferedReader().readText()
    ).apply { addHeader("Cache-Control", "no-store") }

    private fun script(name: String): Response = newFixedLengthResponse(
        Response.Status.OK, "application/javascript; charset=utf-8",
        ctx.assets.open(name).bufferedReader().readText()
    ).apply { addHeader("Cache-Control", "no-cache") }

    private fun appVersion(): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "1.0"
    } catch (e: Exception) { "1.0" }

    private fun libAsset(name: String): Response {
        if (name.contains("..") || name.contains("\\") || name.isEmpty()) return notFound()
        return try {
            val mime = when (name.substringAfterLast('.', "").lowercase()) {
                "svg" -> "image/svg+xml"
                "png" -> "image/png"
                "webp" -> "image/webp"
                "json" -> "application/json; charset=utf-8"
                else -> "application/octet-stream"
            }
            newChunkedResponse(Response.Status.OK, mime, ctx.assets.open("lib/$name"))
                .apply { addHeader("Cache-Control", "max-age=3600") }
        } catch (e: Exception) { notFound() }
    }

    private fun json(s: String): Response = newFixedLengthResponse(
        Response.Status.OK, "application/json; charset=utf-8", s
    ).apply { addHeader("Cache-Control", "no-store") }

    private fun notFound(): Response =
        newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "404")

    override fun serve(session: IHTTPSession): Response {
        val uri = session.uri
        return try {
            when {
                uri == "/tv" -> page("tv.html")
                uri == "/" || uri == "/panel" -> {
                    val ip = session.remoteIpAddress ?: ""
                    if (ip != "127.0.0.1" && ip != "::1" && ip != "0:0:0:0:0:0:0:1") seen++
                    page("panel.html")
                }
                uri == "/api/status" ->
                    json(JSONObject().put("pinSet", pinSet()).put("tgSet", tgSet()).put("tgCfg", tgCfg()).put("seen", seen)
                    .put("px", ctx.resources.displayMetrics.let { maxOf(it.widthPixels, it.heightPixels) }).put("auth", authed(session)).toString())
                uri == "/api/login" && session.method == Method.POST -> login(session)
                uri == "/api/forgot" && session.method == Method.POST -> forgot()
                uri == "/api/tg" && session.method == Method.POST ->
                    if (authed(session)) saveTg(session) else denied()
                uri == "/api/tgtest" && session.method == Method.POST ->
                    if (authed(session)) tgResult(sendTg("Teste da TV Indoor: o Telegram está funcionando.")) else denied()
                uri == "/api/pin" && session.method == Method.POST ->
                    if (authed(session)) setPin(session) else denied()
                uri == "/api/config" && session.method == Method.GET ->
                    if (authed(session)) json(if (cfgFile.exists()) cfgFile.readText() else "{}") else denied()
                uri == "/api/config" && session.method == Method.POST ->
                    if (authed(session)) saveConfig(session) else denied()
                uri == "/api/upload" && session.method == Method.POST ->
                    if (authed(session)) upload(session) else denied()
                uri == "/qrcode.js" -> script("qrcode.js")
                uri == "/comum.js" -> script("comum.js")
                uri.startsWith("/lib/") -> libAsset(uri.removePrefix("/lib/"))
                uri.startsWith("/fonts/") -> asset("fonts/" + uri.removePrefix("/fonts/"), "font/woff2")
                uri == "/api/clima" -> json(online.clima(cfg().optString("cidade")).toString())
                uri == "/api/noticias" -> json(online.rss(rssUrls()).toString())
                uri == "/api/espaco" -> if (authed(session)) json(JSONObject()
                    .put("livre", ctx.filesDir.usableSpace).put("total", ctx.filesDir.totalSpace).toString()) else denied()
                uri == "/api/quem" -> json(JSONObject().put("app", "tvindoor").put("nome", cfg().optString("tvNome"))
                    .put("orient", cfg().optString("orient", "h")).put("pin", pinSet()).put("v", appVersion()).toString())
                uri in PROTEGIDAS && !authed(session) -> denied()
                uri == "/api/tem" -> json(JSONObject().put("tem", (session.parms["nome"] ?: "").let {
                    NOME.matches(it) && File(media, it).length() == session.parms["tam"]?.toLongOrNull() && File(media, it).exists() }).toString())
                uri == "/api/nuvem" && session.method == Method.GET -> json(nuvem.estado().toString())
                uri == "/api/nuvem" -> { session.parseBody(HashMap()); nuvem.agora(); OK() }
                uri == "/api/nuvem/chave" && session.method == Method.POST -> { nuvem.salvaChave(body(session).optString("chave")); OK() }
                uri == "/api/tvs" -> json(tvs.procura().toString())
                uri == "/api/copiar" && session.method == Method.GET -> json(tvs.estado().toString())
                uri == "/api/copiar" -> { val b = body(session); tgResult(tvs.copia(b.getJSONArray("tvs"), b.getJSONObject("partes"))) }
                uri == "/api/atualiza" && session.method == Method.GET ->
                    json((if (session.parms["so"] == "1") Atualiza.estado(ctx) else Atualiza.verifica(ctx, session.parms["forca"] == "1")).toString())
                uri == "/api/atualiza" -> { session.parseBody(HashMap()); Atualiza.instala(ctx); OK() }
                uri == "/api/copia" && session.method == Method.GET -> baixaCopia()
                uri == "/api/copia" -> restaura(session)
                uri == "/api/musica" && session.method == Method.GET -> json(musica)
                uri == "/api/musica" -> {
                    val c = body(session).optString("cmd")
                    if (c in listOf("play", "pause", "proxima", "anterior", "abrir")) MainActivity.inst?.js("if(window.musicaCmd)musicaCmd('$c')")
                    OK()
                }
                uri == "/api/som" -> json(Status.json(ctx))
                uri == "/api/quiosque" && session.method == Method.GET -> json(JSONObject().put("dono", Quiosque.dono(ctx)).toString())
                uri == "/api/quiosque" -> { session.parseBody(HashMap()); MainActivity.inst?.let { a -> a.runOnUiThread { Quiosque.remove(a) } }; OK() }
                uri == "/api/version" -> json(JSONObject().put("v", appVersion()).toString())
                uri == "/api/default" && session.method == Method.POST && !authed(session) -> denied()
                uri == "/api/default" && session.method == Method.POST -> {
                    session.parseBody(HashMap())
                    when (session.parms["do"]) {
                        "set" -> Actions.setDefault(ctx)
                        "factory" -> Actions.factory(ctx)
                        "bluetooth" -> Actions.bluetooth(MainActivity.inst ?: ctx)
                    }
                    json("{\"ok\":true}")
                }
                uri == "/api/apps" -> if (authed(session)) json(apps().toString()) else denied()
                uri == "/api/appicon" -> appIcon(session.parms["pkg"] ?: "")
                uri.startsWith("/media/") -> file(uri.removePrefix("/media/"), session.headers["range"])
                else -> notFound()
            }
        } catch (e: Exception) {
            newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", e.toString())
        }
    }

    private fun saveConfig(s: IHTTPSession): Response {
        val f = HashMap<String, String>()
        s.parseBody(f)
        grava(f["postData"] ?: "{}")
        return OK()
    }

    private fun grava(text: String) {
        JSONObject(text) // valida
        val novo = File(ctx.filesDir, "config.novo")
        novo.writeText(text)
        if (!novo.renameTo(cfgFile)) cfgFile.writeText(text) // troca de uma vez: queda de luz não estraga o arquivo
        // limpa arquivos que não são mais usados (ignora os enviados há menos de 10 min)
        media.listFiles()?.forEach {
            if (!it.name.startsWith("nuvem-") && !text.contains(it.name) && System.currentTimeMillis() - it.lastModified() > 3_600_000) it.delete()
        }
        MainActivity.inst?.quiosque()
    }

    private fun OK() = json("{\"ok\":true}")

    private val NOME = Regex("[a-z0-9]{1,12}-\\d{10,16}-\\d{3}\\.[a-z0-9]{1,5}")
    private val PROTEGIDAS = setOf("/api/tem", "/api/nuvem", "/api/nuvem/chave", "/api/tvs", "/api/copiar", "/api/atualiza",
        "/api/copia", "/api/musica", "/api/som", "/api/quiosque")

    private fun baixaCopia(): Response {
        val texto = if (cfgFile.exists()) cfgFile.readText() else "{}"
        val e = java.io.PipedInputStream(262144)
        val o = java.io.PipedOutputStream(e)
        Thread { try { Copia.grava(texto, media, o) } catch (x: Exception) { try { o.close() } catch (y: Exception) { } } }.start()
        val dia = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        return newChunkedResponse(Response.Status.OK, "application/zip", e)
            .apply { addHeader("Content-Disposition", "attachment; filename=\"tv-indoor-$dia.zip\"") }
    }

    private fun restaura(s: IHTTPSession): Response {
        val len = s.headers["content-length"]?.toLongOrNull() ?: 0L
        fun erro(m: String) = newFixedLengthResponse(Response.Status.BAD_REQUEST, "application/json; charset=utf-8",
            JSONObject().put("error", m).toString()).apply { closeConnection(true) }
        if (len <= 0) return erro("Arquivo vazio.")
        if (len > ctx.filesDir.usableSpace - 200_000_000L) return erro("A TV está sem espaço para esta cópia.")
        return try { grava(Copia.le(s.inputStream, len, media)); OK() }
        catch (e: Exception) { erro("Este arquivo não é uma cópia do TV Indoor.") }
    }

    /** Recebe o arquivo puro no corpo do pedido e grava direto, sem cópia nem uso de memória. */
    private fun upload(s: IHTTPSession): Response {
        val len = s.headers["content-length"]?.toLongOrNull() ?: 0L
        fun erro(m: String) = newFixedLengthResponse(Response.Status.BAD_REQUEST, "application/json; charset=utf-8",
            JSONObject().put("error", m).toString()).apply { closeConnection(true) }
        if (len <= 0) return erro("Arquivo vazio.")
        if (len > ctx.filesDir.usableSpace - 200_000_000L) return erro("A TV está sem espaço para este arquivo.")
        val q = s.parms
        val slot = (q["slot"] ?: "file").lowercase().replace(Regex("[^a-z0-9]"), "").take(12).ifEmpty { "file" }
        val ext = (q["ext"] ?: "").lowercase().replace(Regex("[^a-z0-9]"), "").take(5).ifEmpty { "bin" }
        // Cópia entre TVs mantém o nome, para não enviar o mesmo arquivo duas vezes.
        val pedido = q["nome"] ?: ""
        val name = if (NOME.matches(pedido) && !File(media, pedido).exists()) pedido
            else "$slot-${System.currentTimeMillis()}-${(100..999).random()}.$ext"
        val tmp = File(media, "$name.part")
        try {
            java.io.BufferedOutputStream(java.io.FileOutputStream(tmp), 262144).use { out ->
                val buf = ByteArray(65536)
                var left = len
                while (left > 0) {
                    val n = s.inputStream.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (n < 0) throw Exception("envio interrompido")
                    out.write(buf, 0, n)
                    left -= n
                }
            }
            if (!tmp.renameTo(File(media, name))) throw Exception("gravação")
        } catch (e: Exception) { tmp.delete(); return erro("O envio foi interrompido.") }
        return json(JSONObject().put("url", "/media/$name").toString())
    }

    private fun cfg(): JSONObject = try { JSONObject(cfgFile.readText()) } catch (e: Exception) { JSONObject() }

    private fun rssUrls(): List<String> {
        val n = cfg().optJSONObject("noticias") ?: return emptyList()
        if (n.optString("modo", "rss") == "manual") return emptyList()
        val eb = "https://agenciabrasil.ebc.com.br"
        return when (val r = n.optString("rss")) {
            "outro" -> n.optString("rssLink").trim().let { if (it.isEmpty()) emptyList() else listOf(if (it.startsWith("http")) it else "https://$it") }
            "" -> emptyList()
            "economia", "esportes" -> listOf("$eb/rss/$r/feed.xml", "$eb/feed/$r/feed.xml")
            else -> listOf("$eb/rss/ultimasnoticias/feed.xml", "$eb/feed/ultimasnoticias/feed.xml")
        }
    }

    private fun asset(path: String, mime: String): Response {
        if (path.contains("..") || path.contains("\\")) return notFound()
        return try {
            newChunkedResponse(Response.Status.OK, mime, ctx.assets.open(path)).apply { addHeader("Cache-Control", "max-age=86400") }
        } catch (e: Exception) { notFound() }
    }

    private fun apps(): JSONArray {
        val pm = ctx.packageManager
        val seen = HashSet<String>()
        val out = JSONArray()
        for (cat in listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)) {
            val i = Intent(Intent.ACTION_MAIN).addCategory(cat)
            for (r in pm.queryIntentActivities(i, 0)) {
                val p = r.activityInfo.packageName
                if (p != ctx.packageName && seen.add(p)) {
                    out.put(JSONObject().put("pkg", p).put("name", r.loadLabel(pm).toString()))
                }
            }
        }
        return out
    }

    private fun appIcon(pkg: String): Response {
        val d = ctx.packageManager.getApplicationIcon(pkg)
        val size = 256
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, size, size)
        d.draw(Canvas(bmp))
        val o = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, o)
        val bytes = o.toByteArray()
        return newFixedLengthResponse(Response.Status.OK, "image/png", bytes.inputStream(), bytes.size.toLong())
            .apply { addHeader("Cache-Control", "max-age=3600") }
    }

    private fun file(n: String, range: String?): Response {
        val f = File(media, File(n).name)
        if (!f.exists()) return notFound()
        // Vídeo do iPhone (.mov) costuma ser H.264: com o tipo mp4 o player da TV aceita.
        val mime = if (f.extension.lowercase() in listOf("mov", "m4v")) "video/mp4"
            else MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "application/octet-stream"
        val len = f.length()
        if (range != null && range.startsWith("bytes=")) {
            val p = range.removePrefix("bytes=").split("-")
            val start = p[0].toLongOrNull() ?: 0L
            val end = (p.getOrNull(1)?.toLongOrNull() ?: (len - 1)).coerceAtMost(len - 1)
            if (start > end) return newFixedLengthResponse(
                Response.Status.RANGE_NOT_SATISFIABLE, "text/plain", ""
            ).apply { addHeader("Content-Range", "bytes */$len") }
            val fis = java.io.BufferedInputStream(FileInputStream(f), 262144)
            fis.skip(start)
            return newFixedLengthResponse(Response.Status.PARTIAL_CONTENT, mime, fis, end - start + 1)
                .apply {
                    addHeader("Content-Range", "bytes $start-$end/$len")
                    addHeader("Accept-Ranges", "bytes")
                }
        }
        return newFixedLengthResponse(Response.Status.OK, mime, java.io.BufferedInputStream(FileInputStream(f), 262144), len)
            .apply { addHeader("Accept-Ranges", "bytes") }
    }
}

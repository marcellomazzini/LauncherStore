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
    val midia = Midia(ctx)
    private val cfgFile = File(ctx.filesDir, "config.json")
    private val online = Online(ctx)
    private val nuvem = Nuvem(ctx, midia) { cfg() }
    private val live = Live(ctx)
    private val posts = Posts(ctx, midia) { cfg() }
    private val tvs: Tvs = Tvs(midia, { cfg() }) { parte ->
        if (parte == "nuvem") listOf("/api/nuvem/chave" to nuvem.chave())
        else listOf("/api/posts/chave" to posts.chave())
    }
    private val agencia = Agencia(ctx, tvs)
    private val presenca = Presenca()
    private val fotos = Fotos(midia)
    private val acesso = Acesso(ctx) { cfg().optString("tvNome") }
    private val telas = Telas(ctx, tvs, acesso, { agencia.id }, { cfg().optString("tvNome") }, { cfg().optString("orient", "h") })
    private val plano = Plano(ctx)
    private val segue: Segue = Segue(ctx, midia, tvs, { agencia.id }, { cfg() }, { rev() }, { t -> synchronized(this) { grava(t) } },
        { JSONObject().put("plano", plano.bruto()).put("acesso", agencia.acesso()).put("google", nuvem.chave()).put("insta", posts.chave()) },
        { x ->
            x.optJSONObject("plano")?.let { if (plano.recebe(it)) avisaPlano() }
            if (x.optString("acesso") != agencia.acesso()) agencia.mudaAcesso(x.optString("acesso") == "agencia")
            if (x.optString("google") != nuvem.chave()) nuvem.salvaChave(x.optString("google"))
            if (x.optString("insta") != posts.chave()) posts.salvaChave(x.optString("insta"))
        })
    @Volatile private var musica = "{}"

    init {
        inst = this
        File(ctx.filesDir, "pin.txt").delete(); File(ctx.filesDir, "tg.json").delete() // versões antigas tinham PIN
        Thread { Thread.sleep(20_000); midia.arruma() }.start()
        java.util.concurrent.Executors.newSingleThreadScheduledExecutor().scheduleWithFixedDelay({
            try { synchronized(this) { val t = cfgFile.readText(); if (JSONObject(t).has("galeria")) faxina(t) } } catch (e: Throwable) { }
        }, 5, 60, java.util.concurrent.TimeUnit.MINUTES)
        java.util.concurrent.Executors.newSingleThreadScheduledExecutor()
            .scheduleWithFixedDelay({ try { nuvem.tique() } catch (e: Throwable) { } }, 20, 60, java.util.concurrent.TimeUnit.SECONDS)
        java.util.concurrent.Executors.newSingleThreadScheduledExecutor()
            .scheduleWithFixedDelay({ try { posts.tique(); live.tique() } catch (e: Throwable) { }; try { agencia.tique() } catch (e: Throwable) { }; try { telas.tique() } catch (e: Throwable) { } }, 15, 60, java.util.concurrent.TimeUnit.SECONDS)
        java.util.concurrent.Executors.newSingleThreadScheduledExecutor()
            .scheduleWithFixedDelay({ try { segue.tique() } catch (e: Throwable) { } }, 8, 15, java.util.concurrent.TimeUnit.SECONDS)
    }

    companion object { @Volatile var inst: Server? = null }

    @Volatile private var musicaVista = 0L
    fun musicaEstado(s: String) { musica = s; musicaVista = android.os.SystemClock.elapsedRealtime() }
    /** A página da TV dá notícia a cada 2 segundos. Sem notícia, ela não está aberta. */
    private fun telaViva() = musicaVista > 0 && android.os.SystemClock.elapsedRealtime() - musicaVista < 20000

    @Volatile private var seen = 0
    /** O que a TV mostra neste momento, para a prévia do painel. */
    @Volatile private var agora = JSONObject()
    @Volatile private var agoraN = System.currentTimeMillis()
    private fun daTv(s: IHTTPSession) = (s.remoteIpAddress ?: "").removePrefix("::ffff:") in setOf("127.0.0.1", "::1", "0:0:0:0:0:0:0:1")
    private fun via(s: IHTTPSession) = if (Agencia.ehTs(s.remoteIpAddress)) "agencia" else "wifi"
    private fun barrado(s: IHTTPSession) = agencia.acesso() == "agencia" && !daTv(s) && via(s) != "agencia" && s.uri != "/api/quem" && !s.uri.startsWith("/fonts/") && !segue.chaveOk(s.headers["x-segue"])

    /** Com PIN, só entra quem já digitou, as telas cadastradas, a agência (Tailscale) e a própria TV. */
    private fun liberado(s: IHTTPSession) = !acesso.tem() || daTv(s) || via(s) == "agencia" || acesso.ok(s) || segue.chaveOk(s.headers["x-segue"])
    private val ABERTO = setOf("/", "/panel", "/qrcode.js", "/comum.js", "/api/quem", "/api/pin")
    private fun semPin(s: IHTTPSession) = !liberado(s) && s.uri !in ABERTO && !s.uri.startsWith("/fonts/")
    private fun pedePin() = newFixedLengthResponse(Response.Status.UNAUTHORIZED, "application/json; charset=utf-8", "{\"error\":\"pin\"}").apply { closeConnection(true) }
    private fun lembra(r: Response, fica: Boolean) = r.apply { addHeader("Set-Cookie", "tvi=" + acesso.entrega("cel") + "; Path=/; HttpOnly; SameSite=Lax" + if (fica) "; Max-Age=" + Acesso.DIAS * 86400 else "") }
    private fun mudaNome(n: String) = synchronized(this) { if (cfg().optString("tvNome") != n) grava(cfg().put("tvNome", n).toString()) }
    private fun soEsta() = JSONObject().put("nome", cfg().optString("tvNome")).put("orient", cfg().optString("orient", "h")).put("faz", faz()).put("vivo", live.atual().isNotEmpty()).put("v", appVersion())
    private fun faz() = if (!telaViva() && agora.length() == 0) "" else if (agora.optString("app").isNotEmpty() || agora.optBoolean("fora")) "app" else agora.optString("tela")

    private fun pin(s: IHTTPSession): Response {
        if (s.method == Method.GET) { val ok = liberado(s)
            return json(JSONObject().put("pin", acesso.tem()).put("ok", ok).put("tg", acesso.temTg()).put("nome", cfg().optString("tvNome")).apply { if (ok) put("cel", acesso.celulares()) }.toString()) }
        val b = body(s)
        when (b.optString("acao")) {
            "entra" -> { if (acesso.tem()) acesso.confere(b.optString("pin"))?.let { return resultado(it) }
                if (b.optBoolean("tela")) { b.optString("nome").trim().let { if (it.isNotEmpty()) mudaNome(it.take(40)) }; return json(JSONObject().put("ok", true).put("chave", acesso.entrega("tv")).toString()) }
                return lembra(OK(), b.optBoolean("lembra", true)) }
            "esqueci" -> return acesso.lembra(daTv(s)).let { if (it.has("error")) resultado(it.getString("error")) else json(it.toString()) }
        }
        if (!liberado(s)) return pedePin()
        when (b.optString("acao")) {
            // Primeiro cadastro: só enquanto a tela não tem PIN.
            "cadastra" -> { if (acesso.tem()) return resultado("Esta tela já tem PIN.")
                val n = b.optString("nome").trim().take(40); if (n.isEmpty()) return resultado("Escreva o nome da tela.")
                acesso.muda(b.optString("pin"))?.let { return resultado(it) }; mudaNome(n)
                if (b.optBoolean("tela")) return json(JSONObject().put("ok", true).put("chave", acesso.entrega("tv")).toString())
                telas.entraEu(); return lembra(OK(), true) }
            "muda" -> { acesso.muda(b.optString("pin"))?.let { return resultado(it) }; return lembra(OK(), true) }
            "tira" -> { acesso.tira(); return OK() }
            "celulares" -> { acesso.esqueceCelulares(); return lembra(OK(), true) }
            "telegram" -> { if (b.optBoolean("seFaltar") && acesso.temTg()) return OK(); acesso.salvaTg(b.optJSONObject("tg") ?: b)
                return if (b.has("seFaltar")) OK() else resultado(acesso.manda("Teste do TV Indoor: o lembrete do PIN está funcionando.")) }
            "semTelegram" -> { acesso.tiraTg(); return OK() }
        }
        return notFound()
    }

    private fun telas(s: IHTTPSession): Response {
        if (s.method == Method.GET) {
            if (s.parms["bruta"] == "1") return if (acesso.ok(s) && !s.headers["x-tela"].isNullOrEmpty()) json(telas.bruta().toString()) else pedePin()
            s.parms["olha"]?.let { e -> return telas.olha(e).let { if (it.has("error")) resultado(it.getString("error")) else json(it.toString()) } }
            return json(telas.estado(soEsta()).toString())
        }
        val b = body(s); val deTela = !s.headers["x-tela"].isNullOrEmpty() && acesso.ok(s)
        return when (b.optString("acao")) {
            "poe" -> resultado(telas.poe(b) { mudaNome(it) })
            "edita" -> resultado(telas.edita(b.optString("id"), b.optString("nome")) { mudaNome(it) })
            "tira" -> { telas.tira(b.optString("id")); OK() }
            "abre" -> json(telas.abre(b.optString("id")).toString())
            "lista" -> if (deTela) { telas.recebe(b.getJSONObject("lista")); OK() } else pedePin()
            "nome" -> if (deTela) { mudaNome(b.optString("nome").trim().take(40)); OK() } else pedePin()
            "passe" -> if (deTela) json(JSONObject().put("passe", telas.passe()).toString()) else pedePin()
            else -> notFound()
        }
    }

    /** Segundos de cada vídeo, para o tempo total na tela inicial. O do YouTube vem da página dele; 0 = não deu para saber. */
    private val dura = java.util.concurrent.ConcurrentHashMap<String, Double>()
    private fun duracoes(l: JSONArray): JSONObject {
        val o = JSONObject()
        for (i in 0 until minOf(l.length(), 300)) {
            val u = l.optString(i)
            val d = dura[u] ?: (if (u.startsWith("yt:")) try { online.duraYt(u.substring(3)) } catch (e: Throwable) { 0.0 } else Exame.dura(midia.acha(u.substringAfterLast('/')))).also { if (it > 0) dura[u] = it }
            o.put(u, d)
        }
        return o
    }

    private fun aviso(s: IHTTPSession): Response = if (s.uri == "/" || s.uri == "/panel")
        newFixedLengthResponse(Response.Status.FORBIDDEN, "text/html; charset=utf-8", "<!doctype html><html lang=pt-BR><meta name=viewport content='width=device-width'><title>TV Indoor</title><body style='font:18px/1.5 system-ui,sans-serif;margin:0;padding:64px 24px;background:#111113;color:#fff;text-align:center'><h1 style='font-size:26px'>Esta TV é gerenciada pela agência</h1><p>Para mudar o que aparece aqui, fale com a sua agência.</p>")
        else newFixedLengthResponse(Response.Status.FORBIDDEN, "application/json; charset=utf-8", "{\"error\":\"Esta TV só aceita mudanças da agência.\"}").apply { closeConnection(true) }

    private fun rev(): String = if (cfgFile.exists()) java.util.zip.CRC32().apply { update(cfgFile.readBytes()) }.value.toString(16) else "0"

    private fun daAgencia(s: IHTTPSession): Response {
        val ag = via(s) == "agencia"
        if (s.method == Method.GET) {
            if (s.parms["estado"] == "1") return if (ag) json(agencia.estado().toString()) else denied()
            val o = JSONObject().put("id", agencia.id).put("ip", Agencia.meuTs()).put("via", via(s)).put("acesso", agencia.acesso())
            if (ag) { val l = agencia.lista(); o.put("v", l.optLong("v")).put("tvs", l.getJSONArray("tvs")) }
            return json(o.toString())
        }
        val b = body(s)
        // A saída de emergência fica no controle remoto da própria TV.
        if (daTv(s) && b.optString("acao") == "liberar") { agencia.mudaAcesso(false); return OK() }
        if (!ag) return resultado("Abra o painel pelo endereço do Tailscale.")
        when (b.optString("acao")) {
            "lista" -> agencia.recebe(b.getJSONObject("lista"))
            "poe" -> return resultado(agencia.poe(b.optString("ip"), b.optString("cliente"), b.optString("cidade"), cfg().optString("tvNome")))
            "edita" -> agencia.edita(b.optString("id"), b.optString("cliente"), b.optString("cidade"))
            "tira" -> agencia.tira(b.optString("id"))
            "acesso" -> agencia.mudaAcesso(b.optBoolean("so"))
            "plano" -> {
                val ids = HashSet<String>()
                b.getJSONArray("ids").let { a -> for (i in 0 until a.length()) ids.add(a.getString(i)) }
                val aqui = agencia.id in ids
                if (aqui) { plano.muda(b.getJSONObject("plano"))?.let { return resultado(it) }; avisaPlano() }
                return json(JSONObject().put("ok", true).put("n", agencia.plano(ids, b.getJSONObject("plano")) + (if (aqui) 1 else 0)).put("de", ids.size).toString())
            }
            "live" -> {
                val ids = HashSet<String>()
                b.getJSONArray("ids").let { a -> for (i in 0 until a.length()) ids.add(a.getString(i)) }
                val entra = b.optString("cmd") == "entrar"
                val aqui = agencia.id in ids
                val link = b.optString("link")
                if (entra && Live.video(link) == null) return resultado("Cole o link de uma live do YouTube.")
                if (aqui) { if (entra) live.entra(link) else live.encerra(); if (entra || AppTela.live) AppTela.fecha("painel"); avisaTela() }
                val n = agencia.live(ids, JSONObject().put("cmd", if (entra) "entrar" else "sair").put("link", if (entra) link else "")) + (if (aqui) 1 else 0)
                return json(JSONObject().put("ok", true).put("n", n).put("de", ids.size).toString())
            }
            else -> return notFound()
        }
        return OK()
    }

    private fun denied(): Response = newFixedLengthResponse(Response.Status.FORBIDDEN, "application/json; charset=utf-8", "{\"error\":\"Abra pelo Tailscale.\"}").apply { closeConnection(true) }

    private fun mesmaOrigem(s: IHTTPSession): Boolean {
        val o = s.headers["origin"] ?: return true
        return o.substringAfter("://") == s.headers["host"]
    }

    private fun body(s: IHTTPSession): JSONObject {
        val f = HashMap<String, String>()
        s.parseBody(f)
        return JSONObject(f["postData"] ?: "{}")
    }

    private fun resultado(err: String?): Response =
        if (err == null) json("{\"ok\":true}")
        else newFixedLengthResponse(Response.Status.BAD_REQUEST, "application/json; charset=utf-8",
            JSONObject().put("error", err).toString())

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
        newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "404").apply { closeConnection(true) }

    override fun serve(session: IHTTPSession): Response {
        val uri = session.uri
        return try {
            when {
                // Um site aberto no celular não pode mandar comandos para a TV: só a própria página do painel.
                session.method == Method.POST && !mesmaOrigem(session) ->
                    newFixedLengthResponse(Response.Status.FORBIDDEN, "text/plain", "403").apply { closeConnection(true) }
                barrado(session) -> aviso(session)
                semPin(session) -> pedePin()
                uri == "/api/pin" -> pin(session)
                uri == "/api/telas" -> telas(session)
                uri == "/leitor.js" -> script("leitor.js")
                (uri == "/" || uri == "/panel") && !session.parms["passe"].isNullOrEmpty() ->
                    newFixedLengthResponse(Response.Status.REDIRECT_SEE_OTHER, "text/plain", "").apply { addHeader("Location", "/"); addHeader("Cache-Control", "no-store") }
                        .let { if (telas.usaPasse(session.parms["passe"] ?: "")) lembra(it, true) else it }
                uri == "/tv" -> page("tv.html")
                uri == "/vivo" -> page("vivo.html")
                uri == "/" || uri == "/panel" -> {
                    val ip = session.remoteIpAddress ?: ""
                    if (ip != "127.0.0.1" && ip != "::1" && ip != "0:0:0:0:0:0:0:1") seen++
                    page("panel.html")
                }
                uri == "/api/agora" && session.method == Method.POST -> { agora = body(session); agoraN++; OK() }
                uri == "/api/agora" -> json(JSONObject(agora.toString()).put("seq", agoraN).put("ms", System.currentTimeMillis() - agora.optLong("ini", System.currentTimeMillis())).toString())
                uri == "/api/status" ->
                    json(JSONObject().put("seen", seen).put("fire", Musica.fire).put("sdk", android.os.Build.VERSION.SDK_INT).put("cobre", Musica.podeCobrir(ctx)).put("ap", Aparelho.json(ctx)).put("quedas", Quedas.lista(ctx))
                    .put("px", ctx.resources.displayMetrics.let { maxOf(it.widthPixels, it.heightPixels) }).toString())
                uri == "/api/config" && session.method == Method.GET ->
                    synchronized(this) { json(if (cfgFile.exists()) cfgFile.readText() else "{}").apply { addHeader("X-Rev", rev()) } }
                uri == "/api/config" && session.method == Method.POST ->
                    saveConfig(session)
                uri == "/api/duracao" && session.method == Method.POST -> json(duracoes(body(session).optJSONArray("l") ?: JSONArray()).toString())
                uri == "/api/exame" -> {
                    val f = midia.acha((session.parms["f"] ?: "").substringAfterLast('/'))
                    if (f.exists()) json(Exame.de(f, midia, session.parms["capa"] == "1").toString()) else notFound()
                }
                uri == "/api/upload" && session.method == Method.POST ->
                    upload(session)
                uri == "/qrcode.js" -> script("qrcode.js")
                uri == "/comum.js" -> script("comum.js")
                uri.startsWith("/lib/") -> libAsset(uri.removePrefix("/lib/"))
                uri.startsWith("/fonts/") -> asset("fonts/" + uri.removePrefix("/fonts/"), "font/woff2")
                uri == "/api/clima" -> json(online.clima(cfg().optString("cidade")).toString())
                uri == "/api/radio" -> {
                    val som = Links.radio(session.parms["l"] ?: "")
                    if (som.isEmpty()) notFound()
                    else newFixedLengthResponse(Response.Status.TEMPORARY_REDIRECT, "text/plain", "").apply { addHeader("Location", som); addHeader("Cache-Control", "no-store") }
                }
                uri == "/api/fotos" && session.method == Method.GET -> fotos.busca(session.parms["q"] ?: "", session.parms["p"]?.toIntOrNull() ?: 1).let { if (it.has("error")) resultado(it.getString("error")) else json(it.toString()) }
                uri == "/api/fotos/pega" && session.method == Method.POST -> fotos.pega(body(session).optString("id")).let { if (it.has("error")) resultado(it.getString("error")) else json(it.toString()) }
                uri == "/api/noticias/teste" -> json(testaFontes().toString())
                uri == "/api/noticias" -> { if (session.parms["denovo"] == "1") online.denovo(); json(noticias().toString()) }
                uri == "/api/espaco" -> json(JSONObject().put("livre", midia.livre()).put("total", midia.total()).toString())
                uri == "/api/guardar" && session.method == Method.GET -> json(midia.estado().toString())
                uri == "/api/guardar" -> resultado(midia.escolhe(body(session).optString("local")))
                uri == "/api/quem" -> json(JSONObject().put("app", "tvindoor").put("nome", cfg().optString("tvNome"))
                    .put("orient", cfg().optString("orient", "h")).put("v", appVersion()).put("id", agencia.id).put("vivo", live.atual().isNotEmpty())
                    .put("pin", acesso.tem()).put("faz", faz()).put("trava", agencia.acesso() == "agencia").put("segue", segue.lider()?.optString("nome", "") ?: JSONObject.NULL)
                    .apply { if (via(session) == "agencia") put("plano", plano.estado()) }.toString())
                uri == "/api/agencia" -> daAgencia(session)
                uri == "/api/plano" && session.method == Method.GET -> json(plano.estado().toString())
                uri == "/api/plano" -> { val b = body(session); if (via(session) != "agencia") resultado("Só a agência muda o plano.") else resultado(plano.muda(b)).also { avisaPlano() } }
                uri == "/api/seguir/pacote" -> if (!segue.chaveOk(session.headers["x-segue"])) notFound()
                    else json(segue.pacote(session.parms["id"] ?: "", session.parms["rev"] ?: "", session.parms["nome"] ?: "", session.parms["orient"] ?: "h", (session.remoteIpAddress ?: "").removePrefix("::ffff:")).toString())
                uri == "/api/seguir" && session.method == Method.GET -> json(segue.estado().toString())
                uri == "/api/seguir" -> {
                    val b = body(session)
                    when (b.optString("acao")) {
                        "liga" -> resultado(segue.liga(b.optString("ip"), cfg().optString("tvNome")))
                        "desliga" -> { segue.desliga(b.optString("id")); OK() }
                        "segue" -> resultado(segue.segue((session.remoteIpAddress ?: "").removePrefix("::ffff:"), b.optString("id"), b.optString("nome"), b.optString("chave")))
                        "solta" -> { segue.solta(b.optString("de")); OK() }
                        else -> notFound()
                    }
                }
                uri == "/api/presenca" && session.method == Method.POST -> {
                    val b = body(session)
                    val o = presenca.bate(b.optString("id").take(40), via(session), b.optBoolean("mexeu"))
                    json(JSONObject().put("outros", o).put("rev", rev()).put("via", via(session)).toString())
                }
                uri == "/api/tem" -> json(JSONObject().put("tem", (session.parms["nome"] ?: "").let {
                    NOME.matches(it) && midia.acha(it).let { f -> f.exists() && f.length() == session.parms["tam"]?.toLongOrNull() } }).toString())
                uri == "/api/nuvem" && session.method == Method.GET -> json(nuvem.estado().toString())
                uri == "/api/nuvem" -> { session.parseBody(HashMap()); nuvem.agora(); OK() }
                uri == "/api/nuvem/chave" && session.method == Method.POST -> { nuvem.salvaChave(body(session).optString("chave")); OK() }
                uri == "/api/dolar" -> json(online.dolar().toString())
                uri == "/api/posts" && session.method == Method.GET -> json(posts.estado().toString())
                uri == "/api/posts" -> { session.parseBody(HashMap()); posts.agora(); OK() }
                uri == "/api/posts/chave" && session.method == Method.POST -> { posts.salvaChave(body(session).optString("chave")); OK() }
                uri == "/api/posts/feed" -> json(posts.pagina(session.parms["depois"] ?: "").toString())
                uri == "/api/posts/capa" -> posts.capa(session.parms["id"] ?: "")?.let {
                    newFixedLengthResponse(Response.Status.OK, "image/jpeg", it.inputStream(), it.size.toLong()).apply { addHeader("Cache-Control", "max-age=3600") } } ?: notFound()
                uri == "/api/posts/pega" && session.method == Method.POST -> posts.pega(body(session).optString("ref").trim()).let { if (it.has("error")) resultado(it.getString("error")) else json(it.toString()) }
                uri == "/api/noticias/conta" && session.method == Method.GET -> json(contaNot)
                uri == "/api/noticias/conta" && daTv(session) -> { contaNot = body(session).toString(); OK() }
                uri == "/api/live" && session.method == Method.GET -> json(live.estado().toString())
                uri == "/api/live" -> aoVivo(body(session))
                uri == "/api/app" && session.method == Method.GET -> json(AppTela.estado(ctx).toString())
                uri == "/api/app" -> { val cmd = body(session).optString("cmd")
                    if (cmd == "fecha") AppTela.fecha("fechar") else if (cmd == "abre") MainActivity.inst?.js("if(window.appVai)appVai()"); OK() }
                uri == "/api/tvs" -> json(tvs.procura().toString())
                uri == "/api/copiar" && session.method == Method.GET -> json(tvs.estado().toString())
                uri == "/api/copiar" -> { val b = body(session); resultado(tvs.copia(b.getJSONArray("tvs"), b.getJSONObject("partes"))) }
                uri == "/api/atualiza" && session.method == Method.GET ->
                    json((if (session.parms["so"] == "1") Atualiza.estado(ctx) else Atualiza.verifica(ctx, session.parms["forca"] == "1", session.parms["entrou"] == "1")).toString())
                uri == "/api/atualiza" -> { session.parseBody(HashMap()); Atualiza.instala(ctx); OK() }
                uri == "/api/copia" && session.method == Method.GET -> baixaCopia()
                uri == "/api/copia" -> restaura(session)
                uri == "/api/musica" && session.method == Method.GET -> json(JSONObject(Musica.estado(ctx, musica)).put("tela", telaViva()).toString())
                uri == "/api/musica" -> {
                    val c = body(session).optString("cmd")
                    val abre = Regex("(tocar|abrir):\\d{1,16}").matches(c)
                    // A TV (botão de música do controle) iniciou ou pausou a Rádio Corporativa: fica gravado.
                    if (c == "iniciar" || c == "pausar") { synchronized(this) { val o = cfg(); val m = o.optJSONObject("musica"); if (m != null) { m.put("ativa", c == "iniciar"); grava(o.toString()) } }; return OK() }
                    if (!abre && c !in listOf("play", "pause", "proxima", "anterior", "inicia", "atualiza", "calar")) return notFound()
                    val manda = { MainActivity.inst?.js("if(window.musicaCmd)musicaCmd('$c')"); Unit }
                    val m = MainActivity.inst
                    if (m == null && (c == "atualiza" || c == "calar")) return OK()
                    if (m == null || (abre && !m.naFrente)) {
                        // Do Android 10 em diante, um app fora da tela só abre outro com a permissão de cobrir a tela.
                        if (android.os.Build.VERSION.SDK_INT >= 29 && !Musica.podeCobrir(ctx))
                            return json(JSONObject().put("erro", "O TV Indoor não está aberto na tela da TV. Abra o TV Indoor na TV e toque de novo.").toString())
                        Ligou.traz(ctx)
                        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ manda() }, if (m == null) 7000L else 2000L)
                    } else manda()
                    OK()
                }
                uri == "/api/musica/link" && session.method == Method.POST -> json(body(session).optString("link").let { JSONObject().put("link", if (it.contains("soundcloud")) Links.soundcloud(it) else Musica.linkInteiro(it)).toString() })
                uri == "/api/som" -> json(Status.json(ctx))
                uri == "/api/version" -> json(JSONObject().put("v", appVersion()).toString())
                uri == "/api/default" && session.method == Method.POST -> {
                    session.parseBody(HashMap())
                    when (session.parms["do"]) {
                        "set" -> Actions.setDefault(ctx)
                        "factory" -> Actions.factory(ctx)
                        "bluetooth" -> Actions.bluetooth(MainActivity.inst ?: ctx)
                        "cobrir" -> Musica.permite(MainActivity.inst ?: ctx)
                    }
                    json("{\"ok\":true}")
                }
                uri == "/api/apps" -> json(apps().toString())
                uri == "/api/appicon" -> appIcon(session.parms["pkg"] ?: "")
                uri.startsWith("/media/") -> file(uri.removePrefix("/media/"), session.headers["range"])
                else -> notFound()
            }
        } catch (e: Throwable) {
            newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", e.toString())
        }
    }

    private fun saveConfig(s: IHTTPSession): Response {
        val f = HashMap<String, String>()
        s.parseBody(f)
        synchronized(this) {
            // O painel manda a versão em que se baseou. Se outra pessoa salvou no meio, ele pergunta antes de passar por cima.
            val r = s.headers["x-rev"]
            if (r != null && r != rev()) return newFixedLengthResponse(Response.Status.CONFLICT, "application/json; charset=utf-8", "{\"error\":\"rev\"}")
            grava(f["postData"] ?: "{}")
            return json(JSONObject().put("ok", true).put("rev", rev()).toString())
        }
    }

    private fun grava(text: String) {
        JSONObject(text) // valida
        val antes = try { cfgFile.readText() } catch (e: Exception) { "" }
        val novo = File(ctx.filesDir, "config.novo")
        novo.writeText(text)
        if (!novo.renameTo(cfgFile)) cfgFile.writeText(text) // troca de uma vez: queda de luz não estraga o arquivo
        // O que saiu da configuração foi excluído no painel: apaga já. O que nunca entrou pode ser um envio em andamento: espera 1 hora.
        midia.exclui(Regex("[a-z0-9]{1,12}-\\d{10,16}-\\d{3}\\.[a-z0-9]{1,5}").findAll(antes).map { it.value }.filter { !text.contains(it) }.toSet())
        faxina(text)
        AppTela.confere(text)
    }

    private fun faxina(text: String) {
        midia.limpa({ !it.startsWith("nuvem-") && !it.startsWith("insta-") && !text.contains(it) }, 3_600_000)
    }

    /** Quantas notícias de cada fonte já passaram: a página da TV conta, o painel lê. */
    @Volatile private var contaNot = "{}"

    private fun OK() = json("{\"ok\":true}")

    private val NOME = Regex("[a-z0-9]{1,12}-\\d{10,16}-\\d{3}\\.[a-z0-9]{1,5}")

    /** cmd: entrar, sair (com "todas" repassa às TVs do mesmo Wi-Fi), acabou, erro. */
    private fun aoVivo(b: JSONObject): Response {
        val cmd = b.optString("cmd")
        val era = live.ultima; val todas = b.optBoolean("todas") || (cmd == "sair" && live.foiTodas)
        when (cmd) {
            "entrar" -> { live.entra(b.optString("link"))?.let { return resultado(it) }; live.foiTodas = todas }
            "fase" -> { live.muda(b.optString("id"), b.optString("fase"), b.optString("modo")); return OK() }
            "modo" -> { live.outroModo(); if (AppTela.live) AppTela.fecha("painel"); avisaTela(); return OK() }
            "sairSe" -> live.acabou(b.optString("id"))
            "sair" -> live.encerra()
            "acabou" -> live.acabou(b.optString("id"))
            "erro" -> live.falhou(b.optString("id"), b.optInt("cod", 150))
            else -> return notFound()
        }
        if (cmd == "entrar" || (AppTela.live && live.atual().isEmpty())) AppTela.fecha("painel") // com outro app na frente, a tela da TV não atende
        if (cmd == "entrar" || cmd == "sair" || cmd == "sairSe") avisaTela()
        if (todas && (cmd == "entrar" || cmd == "sair")) {
            live.diz("Avisando as outras TVs...")
            Thread {
                val n = tvs.avisa("/api/live", if (cmd == "entrar") JSONObject().put("cmd", cmd).put("link", b.optString("link")) else JSONObject().put("cmd", "sairSe").put("id", era))
                live.diz(if (n == 0) "Nenhuma outra TV foi encontrada neste Wi-Fi." else if (n == 1) "Mais 1 TV avisada." else "Mais $n TVs avisadas.")
            }.start()
        }
        return OK()
    }

    /** A TV olha a live a cada 4 segundos; assim ela olha na hora. */
    fun pausado() = plano.estado().optString("estado") == "pausado"
    private fun avisaPlano() { if (pausado()) AppTela.fecha("painel"); MainActivity.inst?.js("if(window.planoVe)planoVe()") }
    private fun avisaTela() { MainActivity.inst?.js("if(window.olhaVivo)olhaVivo()") }

    private fun baixaCopia(): Response {
        val texto = if (cfgFile.exists()) cfgFile.readText() else "{}"
        val e = java.io.PipedInputStream(262144)
        val o = java.io.PipedOutputStream(e)
        Thread { try { Copia.grava(texto, midia, o) } catch (x: Exception) { try { o.close() } catch (y: Exception) { } } }.start()
        val dia = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        return newChunkedResponse(Response.Status.OK, "application/zip", e)
            .apply { addHeader("Content-Disposition", "attachment; filename=\"tv-indoor-$dia.zip\"") }
    }

    private fun restaura(s: IHTTPSession): Response {
        val len = s.headers["content-length"]?.toLongOrNull() ?: 0L
        fun erro(m: String) = newFixedLengthResponse(Response.Status.BAD_REQUEST, "application/json; charset=utf-8",
            JSONObject().put("error", m).toString()).apply { closeConnection(true) }
        if (len <= 0) return erro("Arquivo vazio.")
        if (len > midia.livre() - Midia.FOLGA) return erro("Não há espaço para esta cópia no local escolhido.")
        return try { grava(Copia.le(s.inputStream, len, midia)); OK() }
        catch (e: Exception) { erro("Este arquivo não é uma cópia do TV Indoor.") }
    }

    /** Recebe o arquivo puro no corpo do pedido e grava direto, sem cópia nem uso de memória. */
    private fun upload(s: IHTTPSession): Response {
        val len = s.headers["content-length"]?.toLongOrNull() ?: 0L
        fun erro(m: String) = newFixedLengthResponse(Response.Status.BAD_REQUEST, "application/json; charset=utf-8",
            JSONObject().put("error", m).toString()).apply { closeConnection(true) }
        if (len <= 0) return erro("Arquivo vazio.")
        val q = s.parms
        val slot = (q["slot"] ?: "file").lowercase().replace(Regex("[^a-z0-9]"), "").take(12).ifEmpty { "file" }
        val ext = (q["ext"] ?: "").lowercase().replace(Regex("[^a-z0-9]"), "").take(5).ifEmpty { "bin" }
        // Cópia entre TVs mantém o nome, para não enviar o mesmo arquivo duas vezes.
        val pedido = q["nome"] ?: ""
        val name = if (NOME.matches(pedido) && !midia.acha(pedido).exists()) pedido
            else "$slot-${System.currentTimeMillis()}-${(100..999).random()}.$ext"
        val tmp = midia.novo(name)
        if (len > tmp.parentFile!!.usableSpace - Midia.FOLGA) return erro("Não há espaço para este arquivo no local escolhido.")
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
            midia.fecha(tmp, name) ?: throw Exception("gravação")
        } catch (e: Exception) { tmp.delete(); return erro("O envio foi interrompido.") }
        val o = JSONObject().put("url", "/media/$name")
        // Vídeo novo: a própria TV diz se toca, e faz a capa quando o celular não conseguiu.
        if (slot == "video" && q["nome"].isNullOrEmpty()) { val e = Exame.de(midia.acha(name), midia, q["capa"] == "1"); e.keys().forEach { o.put(it, e.get(it)) } }
        return json(o.toString())
    }

    private fun cfg(): JSONObject = try { JSONObject(cfgFile.readText()) } catch (e: Exception) { JSONObject() }

    /** Todas as fontes cadastradas. Cada notícia leva em "o" o número da fonte; a TV alterna entre elas. */
    private fun noticias(): JSONObject {
        val n = cfg().optJSONObject("noticias") ?: JSONObject()
        val fontes = n.optJSONArray("fontes") ?: JSONArray().put(JSONObject().put("id", 1).put("r", n.optString("rss")).put("link", n.optString("rssLink"))) // até a 1.6 era uma só
        val itens = JSONArray(); val estado = JSONArray()
        val todas = (0 until fontes.length()).map { fontes.getJSONObject(it) }.filter { it.optString("r") != "manual" }.take(10)
        val lidas = java.util.concurrent.ConcurrentHashMap<Int, JSONObject>()
        todas.mapIndexed { i, f -> Thread {
            try { rssUrls(f.optString("r"), if (f.optString("r") == "busca") assunto(f) else f.optString("link")).let { if (it.isNotEmpty()) lidas[i] = online.rss(it, assuntosTit(f)) } } catch (e: Throwable) { }
        }.apply { start() } }.forEach { it.join() }
        for ((i, f) in todas.withIndex()) {
            val r = lidas[i] ?: continue; val l = r.optJSONArray("itens") ?: JSONArray()
            for (k in 0 until minOf(100, l.length())) itens.put(JSONObject(l.getJSONObject(k).toString()).put("o", f.opt("id")))
            val b = f.optString("r") == "busca"; val nada = "Nenhuma notícia nesse link"
            var erro = if (l.length() == 0) r.optString("erro", nada) else ""
            if (b && erro == nada) erro = "Nenhuma notícia nos últimos 7 dias. " + (if (soTitulo(f)) "Confira os acentos ou desligue “Só com o assunto no título”." else "Tente outros assuntos.")
            estado.put(JSONObject().put("id", f.opt("id")).put("n", l.length()).put("erro", erro).apply { if (b) put("ver", assunto(f).substringBefore('\n').replace("/rss/search", "/search")) })
        }
        return JSONObject().put("itens", itens).put("fontes", estado)
    }

    /** Quais fontes prontas abrem nesta TV: o painel só oferece as que respondem com notícias. */
    private fun testaFontes(): JSONObject {
        val ok = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
        val porque = java.util.concurrent.ConcurrentHashMap<String, String>()
        // De quatro em quatro: todas de uma vez pesa em TVs simples.
        val fila = java.util.concurrent.ConcurrentLinkedQueue(listOf("g1", "uol", "folha", "estadao", "oglobo", "r7", "ig", "veja", "terra", "forbes", "infomoney", "metropoles", "leodias", "canaltech", "dgabc"))
        (1..4).map { Thread { while (true) { val f = fila.poll() ?: break; val r = try { online.testa(rssUrls(f, "")) } catch (e: Throwable) { "Não foi possível testar." }; ok[f] = r.isEmpty() || r == "google"; if (r.isNotEmpty()) porque.put(f, r) } }.apply { start() } }.forEach { it.join() }
        return JSONObject(ok as Map<*, *>).put("porque", JSONObject(porque as Map<*, *>))
    }
    private fun lista(f: JSONObject, k: String) = f.optString(k).split(',', ';', '\n').map { java.text.Normalizer.normalize(it, java.text.Normalizer.Form.NFC).replace(Regex("[\"“”()]"), " ").replace(Regex("\\s+"), " ").trim().trimStart('-') }.filter { it.isNotEmpty() }.take(15)
    private val miudas = setOf("a", "o", "e", "as", "os", "de", "da", "do", "das", "dos", "em", "na", "no", "nas", "nos", "um", "uma", "para", "com", "por")
    private fun soTitulo(f: JSONObject) = f.optBoolean("tit", true)
    /** Os assuntos em palavras, para conferir no título. */
    private fun assuntosTit(f: JSONObject): List<List<String>> = if (f.optString("r") != "busca" || !soTitulo(f)) emptyList() else
        lista(f, "q").map { a -> Online.simples(a).split(' ').filter { it.isNotEmpty() }.let { p -> p.filter { it !in miudas }.ifEmpty { p } } }.filter { it.isNotEmpty() }
    /** No título, o Google só acha com o acento certo. Estas são as que mais se escreve sem. */
    private val acentos = mapOf("maua" to "mauá", "sao" to "são", "andre" to "andré", "ribeirao" to "ribeirão", "guaruja" to "guarujá", "cubatao" to "cubatão", "peruibe" to "peruíbe", "itanhaem" to "itanhaém", "jundiai" to "jundiaí", "suzano" to "suzano",
        "taubate" to "taubaté", "maceio" to "maceió", "belem" to "belém", "brasilia" to "brasília", "goiania" to "goiânia", "florianopolis" to "florianópolis", "saude" to "saúde", "politica" to "política", "policia" to "polícia", "musica" to "música", "transito" to "trânsito", "educacao" to "educação")
    /**
     * Busca do Google Notícias dos últimos 7 dias, sem as palavras barradas e, se pedido, só nos jornais escolhidos.
     * Primeiro com o assunto no título, com acento. Se não vier nada, a busca comum sem acento (que já funcionou quando a outra falhou), e a TV confere o título.
     */
    private fun assunto(f: JSONObject): String {
        val sim = lista(f, "q"); if (sim.isEmpty()) return ""
        val nao = lista(f, "nao").joinToString("") { if (it.contains(' ')) " -\"$it\"" else " -$it" }
        val sites = lista(f, "sites").map { it.lowercase().replace(Regex("^(https?://)?(www\\.)?"), "").substringBefore('?').substringBefore('#').trim().trimEnd('/') }.filter { it.contains('.') && !it.contains(' ') }.distinct()
        // Sem jornais escolhidos, saem os sites de vagas e anúncios, que enchem a busca por cidade.
        val onde = if (sites.isEmpty()) listOf("indeed.com", "glassdoor.com.br", "curriculum.com.br", "olx.com.br", "facebook.com", "instagram.com").joinToString("") { " -site:$it" }
            else if (sites.size == 1) " site:${sites[0]}" else sites.joinToString(" OR ", " (", ")") { "site:$it" }
        fun ou(l: List<String>) = if (l.size == 1) l[0] else l.joinToString(" OR ", "(", ")") { if (it.contains(' ')) "($it)" else it }
        val fim = "$onde$nao when:7d"; val comum = ou(sim) + fim
        val titulo = if (!soTitulo(f)) null else ou(sim.map { a -> a.split(' ').filter { it.lowercase() !in miudas }.ifEmpty { a.split(' ') }.joinToString(" ") { p -> "intitle:" + (acentos[p.lowercase()] ?: p) } }) + fim
        return listOfNotNull(titulo, Online.semAcento(comum), comum).distinct().joinToString("\n") { "https://news.google.com/rss/search?q=" + java.net.URLEncoder.encode(it, "UTF-8") + "&hl=pt-BR&gl=BR&ceid=BR:pt-419" }
    }
    private fun rssUrls(r: String, link: String): List<String> {
        val eb = "https://agenciabrasil.ebc.com.br"
        // Reserva para os jornais que recusam a TV: as notícias deles pelo Google Notícias, sem foto.
        fun pelo(site: String) = "https://news.google.com/rss/search?q=" + java.net.URLEncoder.encode("site:$site when:2d", "UTF-8") + "&hl=pt-BR&gl=BR&ceid=BR:pt-419"
        return when (r) {
            "outro" -> link.trim().let { if (it.isEmpty()) emptyList() else listOf(if (it.startsWith("http")) it else "https://$it") }
            "busca" -> link.split('\n').filter { it.isNotEmpty() }
            "" -> emptyList()
            "metropoles" -> listOf("https://www.metropoles.com/feed")
            "dgabc" -> listOf("https://www.dgabc.com.br/rss")
            "g1" -> listOf("https://g1.globo.com/rss/g1/", "https://pox.globo.com/rss/g1/")
            "uol" -> listOf("https://www.uol.com.br/vueland/api/?loadComponent=XmlFeedRss", "https://rss.uol.com.br/feed/noticias.xml", pelo("noticias.uol.com.br"))
            "folha" -> listOf("https://feeds.folha.uol.com.br/emcimadahora/rss091.xml")
            "estadao" -> listOf("https://www.estadao.com.br/arc/outboundfeeds/feeds/rss/sections/geral/?body=%7B%22layout%22:%22google-news%22%7D", "https://www.estadao.com.br/arc/outboundfeeds/feeds/rss/sections/geral/", pelo("estadao.com.br"))
            "oglobo" -> listOf("https://oglobo.globo.com/rss/oglobo")
            "terra" -> listOf("https://www.terra.com.br/rss/Controller?channelid=20e07ef2795b2310VgnVCM3000009af154d0RCRD&ctName=atomo-noticia")
            "r7" -> listOf("https://noticias.r7.com/feed.xml", pelo("noticias.r7.com"))
            "ig" -> listOf("https://ultimosegundo.ig.com.br/rss.xml")
            "veja" -> listOf("https://veja.abril.com.br/feed")
            // Saiu da lista na 1.19; fica para configurações antigas, até o painel gravar de novo.
            "ge" -> listOf("https://pox.globo.com/rss/ge/", "https://ge.globo.com/rss/ge/")
            "canaltech" -> listOf("https://feeds2.feedburner.com/canaltechbr", "https://feeds.feedburner.com/canaltechbr")
            "infomoney" -> listOf("https://www.infomoney.com.br/feed/")
            "forbes" -> listOf("https://forbes.com.br/feed/", "https://forbes.com.br/feed")
            "leodias" -> listOf("https://portalleodias.com/feed")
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
        val f = midia.acha(n)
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

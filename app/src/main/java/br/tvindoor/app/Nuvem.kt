package br.tvindoor.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Pasta pública do Google Drive ("qualquer pessoa com o link").
 * A lista só troca depois que os arquivos novos terminam de baixar, então a TV nunca fica sem propaganda.
 */
class Nuvem(private val ctx: Context, private val midia: Midia, private val cfg: () -> JSONObject) {
    private val listaFile = File(ctx.filesDir, "nuvem.json")
    private val chaveFile = File(ctx.filesDir, "nuvem-chave.txt")
    @Volatile private var fase = "parado"
    @Volatile private var msg = ""
    @Volatile private var feitos = 0
    @Volatile private var total = 0
    @Volatile private var tentou = 0L
    @Volatile private var rodando = false

    private class Falha(m: String) : Exception(m)

    fun temChave() = chaveFile.exists() && chaveFile.readText().isNotBlank()
    /** 401: o Google recebeu algo que não é uma chave de API comum. Diz o que foi colado, sem mostrar a chave. */
    private fun tipoErrado(k: String) = when {
        k.startsWith("GOCSPX-") -> "Foi colada a chave secreta de um cliente OAuth, e não uma chave de API."
        k.endsWith(".apps.googleusercontent.com") -> "Foi colado o ID de um cliente OAuth, e não uma chave de API."
        k.startsWith("AQ.") -> "Esta chave é do tipo novo do Google (AQ.), feito para o Gemini, e o Drive não aceitou."
        k.startsWith("AIza") -> "O Google recusou esta chave no Drive (erro 401)."
        else -> "O que foi colado não parece uma chave de API do Google."
    } + " Em Contas e chaves (API), veja Como criar a chave. A certa começa com AIza."

    fun chave(): String = if (chaveFile.exists()) chaveFile.readText().trim() else ""
    fun salvaChave(k: String) { if (k.isBlank()) chaveFile.delete() else chaveFile.writeText(k.trim()); tentou = 0 }

    private fun salvo(): JSONObject = try { JSONObject(listaFile.readText()) } catch (e: Exception) { JSONObject() }

    fun estado(): JSONObject {
        val s = salvo()
        val link = cfg().optJSONObject("nuvem")?.optString("link") ?: ""
        val vale = s.optString("pasta") == pasta(link)
        return JSONObject().put("fase", fase).put("msg", msg).put("feitos", feitos).put("total", total)
            .put("chave", temChave()).put("quando", if (vale) s.optLong("quando") else 0L)
            .put("pulados", if (vale) s.optInt("pulados") else 0)
            .put("itens", if (vale) s.optJSONArray("itens") ?: JSONArray() else JSONArray())
    }

    private fun pasta(link: String): String =
        Regex("(?:/folders/|[?&]id=)([A-Za-z0-9_-]{10,})").find(link)?.groupValues?.get(1)
            ?: if (Regex("[A-Za-z0-9_-]{20,}").matches(link.trim())) link.trim() else ""

    /** Chamado a cada minuto: só sincroniza quando chegou a hora. */
    fun tique() {
        val n = cfg().optJSONObject("nuvem") ?: return
        if (!n.optBoolean("on") || n.optString("link").isBlank() || !temChave()) return
        val cada = n.optInt("cada", 10).coerceIn(5, 1440) * 60_000L
        if (System.currentTimeMillis() - tentou >= cada) agora()
    }

    fun agora() {
        synchronized(this) { if (rodando) return; rodando = true }
        tentou = System.currentTimeMillis()
        Thread {
            try { sincroniza(); fase = "ok"; msg = "" }
            catch (e: Falha) { fase = "erro"; msg = e.message ?: "Erro" }
            catch (e: Throwable) { fase = "erro"; msg = "Sem internet ou Google Drive fora do ar. A TV continua com o que já baixou." }
            finally { rodando = false }
        }.start()
    }

    private fun abre(url: String, id: String, resKey: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 60000
        if (resKey.isNotEmpty()) c.setRequestProperty("X-Goog-Drive-Resource-Keys", "$id/$resKey")
        val code = c.responseCode
        if (code !in 200..299) {
            val corpo = try { c.errorStream?.bufferedReader()?.readText() ?: "" } catch (e: Exception) { "" }
            c.disconnect()
            throw Falha(when {
                code == 401 -> tipoErrado(chave())
                corpo.contains("API key not valid") || corpo.contains("API_KEY_INVALID") -> "Chave da API do Google inválida."
                corpo.contains("accessNotConfigured") || corpo.contains("has not been used") -> "Ative a Google Drive API no projeto da sua chave."
                corpo.contains("ateLimitExceeded") || code == 429 -> "O Google pediu para esperar. A TV tenta de novo sozinha."
                code == 404 -> "Pasta não encontrada. Confira o link e se está compartilhada com qualquer pessoa."
                code == 403 -> "O Google recusou o acesso. Confira o compartilhamento da pasta e a chave."
                else -> "O Google Drive respondeu com erro $code."
            })
        }
        return c
    }

    private fun sincroniza() {
        val n = cfg().optJSONObject("nuvem") ?: throw Falha("Pasta não configurada.")
        val link = n.optString("link")
        val id = pasta(link)
        if (id.isEmpty()) throw Falha("Cole o link de uma pasta do Google Drive.")
        if (!temChave()) throw Falha("Falta a chave da API do Google.")
        val key = URLEncoder.encode(chave(), "UTF-8")
        val rk = Regex("resourcekey=([A-Za-z0-9_-]+)").find(link)?.groupValues?.get(1) ?: ""
        fase = "lendo"; msg = ""; feitos = 0; total = 0

        val arquivos = ArrayList<JSONObject>()
        var pagina = ""
        do {
            val q = URLEncoder.encode("'$id' in parents and trashed = false", "UTF-8")
            val campos = URLEncoder.encode("nextPageToken,files(id,name,mimeType,size,md5Checksum,modifiedTime,resourceKey,videoMediaMetadata(width,height))", "UTF-8")
            val c = abre("https://www.googleapis.com/drive/v3/files?q=$q&fields=$campos&orderBy=name_natural&pageSize=1000" +
                "&supportsAllDrives=true&includeItemsFromAllDrives=true&key=$key" +
                (if (pagina.isEmpty()) "" else "&pageToken=" + URLEncoder.encode(pagina, "UTF-8")), id, rk)
            val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            val a = j.optJSONArray("files") ?: JSONArray()
            for (i in 0 until a.length()) arquivos.add(a.getJSONObject(i))
            pagina = j.optString("nextPageToken")
        } while (pagina.isNotEmpty() && arquivos.size < 5000)

        val bons = arquivos.filter { it.optString("mimeType").let { m -> m.startsWith("image/") && !m.contains("svg") || m.startsWith("video/") } }
        // Pasta vazia ou sem permissão devolvem a mesma lista vazia: não apaga o que já está na TV sem querer.
        if (arquivos.isEmpty() && (salvo().optJSONArray("itens")?.length() ?: 0) > 0 && salvo().optString("pasta") == id)
            throw Falha("A pasta apareceu vazia. A TV continua com o que já baixou. Confira o compartilhamento.")
        if (arquivos.isEmpty()) {
            // Consulta a própria pasta: se ela responde, o compartilhamento está certo e faltam os arquivos. Senão, abre() avisa que não encontrou.
            val nome = JSONObject(abre("https://www.googleapis.com/drive/v3/files/$id?fields=name&supportsAllDrives=true&key=$key", id, rk).inputStream.bufferedReader().use { it.readText() }).optString("name")
            throw Falha("O compartilhamento está certo, mas a pasta “$nome” está vazia. Envie fotos ou vídeos para dentro dela. Se já enviou, confira se o link é desta pasta.")
        }
        if (bons.isEmpty()) throw Falha(if (arquivos.any { it.optString("mimeType") == "application/vnd.google-apps.folder" })
            "A pasta só tem subpastas, e a TV não entra nelas. Deixe as fotos e os vídeos soltos na pasta do link." else "A pasta não tem fotos nem vídeos.")
        total = bons.size
        fase = "baixando"
        var pulados = arquivos.size - bons.size
        val itens = JSONArray()
        for (f in bons) {
            val fid = f.getString("id")
            val video = f.optString("mimeType").startsWith("video/")
            val nome = f.optString("name")
            val marca = f.optString("md5Checksum", f.optString("modifiedTime")).replace(Regex("[^A-Za-z0-9]"), "").takeLast(12)
            val ext = if (video) nome.substringAfterLast('.', "mp4").lowercase().replace(Regex("[^a-z0-9]"), "").take(5).ifEmpty { "mp4" } else "jpg"
            var destino = midia.acha("nuvem-$fid-$marca.$ext")
            val tmp = midia.novo(destino.name)
            try {
                if (!destino.exists()) {
                    if (f.optLong("size") > midia.livrePara(destino.name) - Midia.FOLGA) throw Falha("sem espaço")
                    val c = abre("https://www.googleapis.com/drive/v3/files/$fid?alt=media&supportsAllDrives=true&key=$key", fid, f.optString("resourceKey"))
                    c.inputStream.use { e -> FileOutputStream(tmp).use { s -> e.copyTo(s, 65536) } }
                    if (!video) reduz(tmp)
                    destino = midia.fecha(tmp, destino.name) ?: throw Falha("gravação")
                }
                val o = JSONObject().put("id", "n$fid").put("t", if (video) "video" else "foto")
                    .put("nome", nome.substringBeforeLast('.')).put("url", "/media/" + destino.name)
                if (video) f.optJSONObject("videoMediaMetadata")?.let { o.put("w", it.optInt("width")).put("h", it.optInt("height")) }
                else {
                    val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(destino.path, b)
                    o.put("w", b.outWidth).put("h", b.outHeight)
                }
                itens.put(o)
            } catch (e: Throwable) {
                tmp.delete()
                // Queda de internet no meio: mantém a lista antiga inteira e tenta na próxima.
                if (e is java.io.IOException) throw e
                pulados++
            }
            feitos++
        }
        // Se a pasta ou a chave mudou durante o download, descarta.
        if (pasta(cfg().optJSONObject("nuvem")?.optString("link") ?: "") != id) return
        val novo = File(ctx.filesDir, "nuvem.novo")
        novo.writeText(JSONObject().put("pasta", id).put("quando", System.currentTimeMillis()).put("pulados", pulados).put("itens", itens).toString())
        novo.renameTo(listaFile)
        limpa()
    }

    /** Apaga o que saiu da pasta. Espera um pouco porque a TV pode estar mostrando o arquivo. */
    private fun limpa() {
        val usados = salvo().toString()
        midia.limpa({ it.startsWith("nuvem-") && !usados.contains(it) }, 600_000)
    }

    /** Foto de celular vem enorme (e às vezes HEIC): grava em JPG, em pé, no tamanho da tela. */
    private fun reduz(f: File) {
        val px = ctx.resources.displayMetrics.let { maxOf(it.widthPixels, it.heightPixels) }
        val max = if (px > 2560) 3840 else 2560
        val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, b)
        if (b.outWidth <= 0) throw Falha("imagem não reconhecida")
        val giro = try {
            when (ExifInterface(f.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) { 3 -> 180f; 6 -> 90f; 8 -> 270f; else -> 0f }
        } catch (e: Exception) { 0f }
        val maior = maxOf(b.outWidth, b.outHeight)
        if (maior <= max && giro == 0f && b.outMimeType in listOf("image/jpeg", "image/png", "image/webp")) return
        var s = 1
        while (maior / (s * 2) >= max) s *= 2
        val src = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s }) ?: throw Falha("imagem não reconhecida")
        val k = minOf(1f, max.toFloat() / maxOf(src.width, src.height))
        val m = Matrix().apply { postScale(k, k); postRotate(if (b.outMimeType == "image/heif" || b.outMimeType == "image/heic") 0f else giro) }
        val out = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        FileOutputStream(f).use { out.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        if (out !== src) out.recycle()
        src.recycle()
    }
}

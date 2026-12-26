package br.tvindoor.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Procura versão nova nas Releases do GitHub, baixa e entrega ao instalador do Android. */
object Atualiza {
    const val REPO = "marcellomazzini/LauncherStore"
    private const val APK = "tv-indoor.apk"
    @Volatile var fase = "parado"
    @Volatile var msg = ""
    @Volatile private var pct = 0
    @Volatile private var nova = ""
    @Volatile private var notas = ""
    @Volatile private var url = ""
    @Volatile private var quando = 0L
    @Volatile private var rodando = false

    fun versao(ctx: Context): String = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "1.0" } catch (e: Exception) { "1.0" }

    private fun nums(s: String): Pair<Int, Int> {
        val m = Regex("(\\d+)\\.(\\d+)").find(s) ?: return Pair(0, 0)
        return Pair(m.groupValues[1].toInt(), m.groupValues[2].toInt())
    }

    private fun maior(a: String, b: String): Boolean { val x = nums(a); val y = nums(b); return x.first > y.first || (x.first == y.first && x.second > y.second) }

    private fun con(u: String): HttpURLConnection {
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 30000
        c.setRequestProperty("User-Agent", "TVIndoor")
        return c
    }

    @Synchronized
    fun verifica(ctx: Context, forca: Boolean, entrou: Boolean = false): JSONObject {
        val agora = System.currentTimeMillis()
        if (!rodando && agora - quando > (if (forca) 20_000L else if (entrou) 600_000L else 12 * 3600_000L)) {
            quando = agora
            try {
                val c = con("https://api.github.com/repos/$REPO/releases/tags/Atualizado")
                if (c.responseCode !in 200..299) throw Exception()
                val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                nova = Regex("\\d+\\.\\d+").find(j.optString("name"))?.value ?: ""
                notas = j.optString("body").take(600)
                url = ""
                val a = j.optJSONArray("assets")
                if (a != null) for (i in 0 until a.length()) if (a.getJSONObject(i).optString("name") == APK) url = a.getJSONObject(i).optString("browser_download_url")
                if (fase == "erro") { fase = "parado"; msg = "" }
            } catch (e: Exception) {
                // Sem internet: tenta de novo em 30 minutos.
                quando = agora - 12 * 3600_000L + 1800_000L
                if (forca) { fase = "erro"; msg = "Não foi possível consultar o GitHub agora." }
            }
        }
        return estado(ctx)
    }

    fun estado(ctx: Context): JSONObject {
        val v = versao(ctx)
        return JSONObject().put("atual", v).put("nova", if (nova.isNotEmpty() && url.isNotEmpty() && maior(nova, v)) nova else "")
            .put("notas", notas).put("fase", fase).put("msg", msg).put("pct", pct)
    }

    fun instala(ctx: Context) {
        synchronized(this) { if (rodando) return; rodando = true }
        fase = "baixando"; msg = ""; pct = 0
        Thread {
            try { baixa(ctx) }
            catch (e: Exception) { fase = "erro"; msg = "O download falhou. Confira a internet e tente de novo." }
            finally { rodando = false }
        }.start()
    }

    private fun baixa(ctx: Context) {
        verifica(ctx, true)
        if (estado(ctx).optString("nova").isEmpty()) { fase = "parado"; msg = "Você já tem a versão mais nova."; return }
        fase = "baixando"
        val f = File(ctx.cacheDir, APK)
        val c = con(url)
        if (c.responseCode !in 200..299) throw Exception()
        val tam = c.contentLength.toLong()
        c.inputStream.use { e -> f.outputStream().use { s ->
            val b = ByteArray(65536); var t = 0L
            while (true) { val n = e.read(b); if (n < 0) break; s.write(b, 0, n); t += n; if (tam > 0) pct = (t * 100 / tam).toInt() }
        } }
        val pm = ctx.packageManager
        val pk = pm.getPackageArchiveInfo(f.path, flags())
        if (pk == null || pk.packageName != ctx.packageName) { f.delete(); throw Exception() }
        if (assinaturas(pk).isEmpty() || assinaturas(pk) != assinaturas(pm.getPackageInfo(ctx.packageName, flags()))) {
            val salvo = paraDownloads(ctx, f)
            fase = "assinatura"
            msg = if (salvo) "O arquivo tv-indoor-$nova.apk está na pasta Downloads da TV." else "Baixe o APK novo pela página do projeto."
            f.delete()
            return
        }
        if (Build.VERSION.SDK_INT >= 26 && !pm.canRequestPackageInstalls()) {
            fase = "erro"; msg = if (Musica.fire) "Na Fire TV, abra Configurações, Minha Fire TV, Opções do desenvolvedor, Instalar apps desconhecidos e ligue o TV Indoor. Depois, toque em Atualizar de novo." else "Na TV, permita que o TV Indoor instale apps e toque em Atualizar de novo."
            abre(ctx, Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName)))
            return
        }
        fase = "instalando"; msg = "Se a TV pedir, confirme com o controle remoto."
        val pi = pm.packageInstaller
        val p = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        p.setAppPackageName(ctx.packageName)
        if (Build.VERSION.SDK_INT >= 31) p.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = pi.createSession(p)
        pi.openSession(id).use { s ->
            s.openWrite("apk", 0, f.length()).use { o -> f.inputStream().use { it.copyTo(o) }; s.fsync(o) }
            val i = Intent(ctx, InstalaReceiver::class.java)
            val fl = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            s.commit(PendingIntent.getBroadcast(ctx, id, i, fl).intentSender)
        }
    }

    @Suppress("DEPRECATION")
    private fun flags() = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES

    @Suppress("DEPRECATION")
    private fun assinaturas(p: PackageInfo): Set<String> {
        val l = if (Build.VERSION.SDK_INT >= 28) p.signingInfo?.apkContentsSigners else p.signatures
        return l?.map { it.toCharsString() }?.toSet() ?: emptySet()
    }

    private fun paraDownloads(ctx: Context, f: File): Boolean {
        if (Build.VERSION.SDK_INT < 29) return false
        return try {
            val v = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, "tv-indoor-$nova.apk")
                put(MediaStore.Downloads.MIME_TYPE, "application/vnd.android.package-archive")
            }
            val u = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: return false
            ctx.contentResolver.openOutputStream(u)?.use { o -> f.inputStream().use { it.copyTo(o) } } ?: return false
            true
        } catch (e: Exception) { false }
    }

    fun abre(ctx: Context, i: Intent) {
        try {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            (MainActivity.inst ?: ctx).startActivity(i)
        } catch (e: Exception) { }
    }
}

class InstalaReceiver : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(ctx: Context, i: Intent) {
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val c = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (c != null) Atualiza.abre(ctx, c)
            }
            PackageInstaller.STATUS_SUCCESS -> { Atualiza.fase = "parado"; Atualiza.msg = "" }
            PackageInstaller.STATUS_FAILURE_ABORTED -> { Atualiza.fase = "erro"; Atualiza.msg = "A instalação foi cancelada na TV." }
            PackageInstaller.STATUS_FAILURE_STORAGE -> { Atualiza.fase = "erro"; Atualiza.msg = "A TV está sem espaço para atualizar." }
            else -> { Atualiza.fase = "erro"; Atualiza.msg = "A TV recusou a instalação." }
        }
    }
}

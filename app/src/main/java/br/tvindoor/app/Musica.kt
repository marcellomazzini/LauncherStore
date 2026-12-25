package br.tvindoor.app

import android.app.Activity
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import android.view.PixelCopy
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import org.json.JSONObject

/**
 * O Spotify toca no app dele, em segundo plano. O player nunca pode aparecer na TV:
 * 1. manda "play" sem abrir nada (continua o que tocou por último);
 * 2. só abre o app para trocar de playlist, e sempre com a tela coberta por uma imagem da própria propaganda.
 * Sem a permissão de cobrir a tela, não abre.
 */
object Musica {
    private val SPOTIFY = listOf("com.spotify.tv.android", "com.spotify.music")
    fun eh(p: String) = p in SPOTIFY
    private val h = Handler(Looper.getMainLooper())
    @Volatile private var aviso = ""
    private var capa: View? = null
    private var vez = 0

    private fun am(c: Context) = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private fun prefs(c: Context) = c.getSharedPreferences("musica", Context.MODE_PRIVATE)

    fun ativa(c: Context): Boolean = try { am(c).isMusicActive } catch (e: Exception) { false }
    fun podeCobrir(c: Context): Boolean = try { Settings.canDrawOverlays(c) } catch (e: Exception) { false }

    fun estado(c: Context, tv: String): String = JSONObject(tv).put("cobre", podeCobrir(c)).put("fire", fire).put("aviso", aviso)
        .put("ja", org.json.JSONArray(listOf("spotify").filter { jaTocou(c, it) }))
        .put("tem", org.json.JSONArray(listOf("spotify").filter { pacote(c, it) != null })).toString()

    /** Já tocou uma vez nesta TV: a conta está pronta e dá para trocar de playlist sem mostrar o app. */
    private fun jaTocou(c: Context, fonte: String) = prefs(c).getBoolean("ja_$fonte", false) ||
        (prefs(c).getString("link", "") ?: "").contains(if (fonte == "spotify") "spotify" else "youtube")

    /** A Fire TV não tem a tela dessa permissão: só dá para liberar por ADB, a partir de um computador. */
    val fire: Boolean get() = "Amazon".equals(Build.MANUFACTURER, true)

    fun permite(c: Context) {
        if (fire) { Actions.toast(c, "A Fire TV não tem essa tela. Siga os passos no painel do celular."); return }
        try {
            c.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + c.packageName)).apply { if (c !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
        } catch (e: Exception) { Actions.toast(c, "Esta TV não tem essa opção. Veja no painel como permitir pelo computador.") }
    }

    private fun pacote(c: Context, fonte: String): String? = (if (fonte == "spotify") SPOTIFY else emptyList()).firstOrNull {
        try { c.packageManager.getPackageInfo(it, 0); true } catch (e: Exception) { false }
    }

    private fun endereco(fonte: String, link: String): String? = if (fonte == "spotify")
        Regex("(playlist|album|artist)[/:]([A-Za-z0-9]+)").find(link)?.let { "spotify:" + it.groupValues[1] + ":" + it.groupValues[2] + ":play" }
        else null

    /** O celular às vezes copia um link curto (spotify.link). Descobre o link da playlist por trás dele. */
    fun linkInteiro(curto: String): String {
        val alvo = Regex("https://open\\.spotify\\.com/(?:intl-[a-z-]+/)?(playlist|album|artist)/([A-Za-z0-9]+)")
        var u = curto.trim()
        try {
            for (i in 0 until 6) {
                alvo.find(u)?.let { return "https://open.spotify.com/" + it.groupValues[1] + "/" + it.groupValues[2] }
                val x = java.net.URL(u)
                if (x.protocol != "https" || !(x.host == "spotify.link" || x.host == "spotify.app.link" || x.host.endsWith(".spotify.com"))) return ""
                val c = x.openConnection() as java.net.HttpURLConnection
                c.instanceFollowRedirects = false; c.connectTimeout = 8000; c.readTimeout = 8000
                val l = if (c.responseCode in 300..399) c.getHeaderField("Location") else null
                if (l == null) {
                    val b = ByteArray(262144); var n = 0
                    c.inputStream.use { e -> while (n < b.size) { val r = e.read(b, n, b.size - n); if (r < 0) break; n += r } }
                    return alvo.find(java.net.URLDecoder.decode(String(b, 0, n, Charsets.UTF_8).replace("%(?![0-9a-fA-F]{2})".toRegex(), "%25"), "UTF-8"))
                        ?.let { "https://open.spotify.com/" + it.groupValues[1] + "/" + it.groupValues[2] } ?: ""
                }
                u = java.net.URL(x, java.net.URLDecoder.decode(l, "UTF-8").let { d -> alvo.find(d)?.value ?: l }).toString()
            }
        } catch (e: Exception) { }
        return ""
    }

    @Suppress("UNUSED_PARAMETER") private fun nome(fonte: String) = "Spotify"

    /** Começo da propaganda: tenta tocar sem abrir nada. */
    fun abre(a: Activity, fonte: String, link: String) {
        val n = ++vez
        aviso = ""
        val p = pacote(a, fonte)
        if (p == null) { aviso = "Instale o ${nome(fonte)} nesta TV."; return }
        val mesma = prefs(a).getString("link", "") == link
        if (!mesma && podeCobrir(a) && endereco(fonte, link) != null) { troca(a, fonte, link); return }
        tecla(a, "play")
        h.postDelayed({ if (n == vez && !ativa(a)) botaoDireto(a, p) }, 3000)
        h.postDelayed({
            if (n == vez && !ativa(a)) {
                if (podeCobrir(a) && endereco(fonte, link) != null) troca(a, fonte, link)
                else aviso = "O ${nome(fonte)} não começou. No painel, use Tocar na TV ou Abrir na TV para dar play uma vez."
            }
        }, 7000)
    }

    /** "Play" direto para o app, quando o Android não sabe a quem entregar a tecla. */
    private fun botaoDireto(c: Context, p: String, tecla: Int = KeyEvent.KEYCODE_MEDIA_PLAY) {
        try {
            for (r in c.packageManager.queryBroadcastReceivers(Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(p), 0)) {
                for (acao in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                    c.sendBroadcast(Intent(Intent.ACTION_MEDIA_BUTTON)
                        .setComponent(ComponentName(r.activityInfo.packageName, r.activityInfo.name))
                        .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                        .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(acao, tecla)))
                }
                break
            }
        } catch (e: Exception) { }
    }

    private fun via(p: String, u: String) = Intent(Intent.ACTION_VIEW, Uri.parse(u)).setPackage(p).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)

    /** Segundo formato de link: algumas versões do Spotify de TV só entendem este. */
    private fun reserva(fonte: String, link: String): String? = if (fonte != "spotify") null
        else Regex("(playlist|album|artist)[/:]([A-Za-z0-9]+)").find(link)?.let { "https://open.spotify.com/" + it.groupValues[1] + "/" + it.groupValues[2] }

    /** Primeira vez: abre o app à vista, para entrar na conta, escolher o perfil e dar play. Não precisa de permissão. */
    fun mostraApp(a: Activity, fonte: String, link: String) {
        val n = ++vez
        descobre()
        val p = pacote(a, fonte)
        val u = endereco(fonte, link)
        if (p == null) { aviso = "Instale o ${nome(fonte)} nesta TV."; return }
        if (u == null) { aviso = "O link não é de uma playlist."; return }
        if (ativa(a)) tecla(a, "pause")
        aviso = "Olhe para a TV: se a playlist não tocar sozinha, dê play com o controle."
        try { a.startActivity(via(p, u)) }
        catch (e: Exception) {
            val i = a.packageManager.getLeanbackLaunchIntentForPackage(p) ?: a.packageManager.getLaunchIntentForPackage(p)
            try { a.startActivity(i!!); aviso = "O ${nome(fonte)} abriu sem a playlist. Escolha a playlist na TV e dê play." }
            catch (x: Exception) { aviso = "O ${nome(fonte)} desta TV não abriu."; return }
        }
        fun olha(meios: Int) {
            h.postDelayed({
                if (n != vez) return@postDelayed
                if (meios >= 6 && ativa(a)) {
                    prefs(a).edit().putString("link", link).putBoolean("ja_$fonte", true).apply()
                    aviso = "Tocando. Se a TV não voltar sozinha, aperte " + (if (fire) "Voltar." else "Home.")
                    h.postDelayed({ if (n == vez) volta(a) }, 3000)
                    h.postDelayed({ if (n == vez) aviso = "" }, 20000)
                } else if (meios < 360) olha(meios + 1)
            }, 500)
        }
        olha(0)
    }

    /** Uma live vai entrar: desiste de abrir ou trocar a playlist. Se a troca já estava no meio, volta e tira a capa. */
    fun larga(a: Activity) { vez++; if (capa != null) { volta(a); mostra(a, 0) } }

    /** Troca de playlist com a tela coberta. */
    fun troca(a: Activity, fonte: String, link: String) {
        val n = ++vez
        aviso = ""
        val p = pacote(a, fonte)
        val u = endereco(fonte, link)
        if (p == null) { aviso = "Instale o ${nome(fonte)} nesta TV."; return }
        if (u == null) { aviso = "O link não é de uma playlist."; return }
        if (!podeCobrir(a)) { aviso = "Permita cobrir a tela para trocar de playlist."; if (!ativa(a)) tecla(a, "play"); return }
        cobre(a) { coberta ->
            if (!coberta || n != vez) { descobre(); return@cobre }
            try {
                // Cala a anterior, senão ela seria confundida com a nova já tocando.
                if (ativa(a)) tecla(a, "pause")
                a.startActivity(via(p, u))
                espera(a, n, 0, fonte, link)
            } catch (e: Exception) { aviso = "O ${nome(fonte)} desta TV não abriu a playlist."; descobre() }
        }
    }

    /** Volta assim que a música começa, ou em 30 segundos: TV simples demora para abrir o Spotify. */
    private fun espera(a: Activity, n: Int, meios: Int, fonte: String, link: String) {
        h.postDelayed({
            if (n != vez) return@postDelayed
            val toca = meios >= 6 && ativa(a)
            if (!toca && meios in setOf(14, 34, 46)) tecla(a, "play")
            if (!toca && meios == 22) reserva(fonte, link)?.let { u -> pacote(a, fonte)?.let { p -> try { (MainActivity.inst ?: a).startActivity(via(p, u)) } catch (e: Exception) { } } }
            if (toca || meios >= 60) {
                if (toca) prefs(a).edit().putString("link", link).putBoolean("ja_$fonte", true).apply()
                else aviso = "O ${nome(fonte)} abriu, mas não começou a tocar. Use o botão Tocar ou Abrir na TV e veja se ele pede conta, perfil ou play."
                h.postDelayed({ volta(a); mostra(a, 0) }, if (toca) 1000 else 0)
            } else espera(a, n, meios + 1, fonte, link)
        }, 500)
    }

    /** Só tira a capa quando a propaganda já está na frente. */
    private fun mostra(a: Activity, vezes: Int) {
        h.postDelayed({
            val m = MainActivity.inst
            if (m != null && m.naFrente) h.postDelayed({ descobre() }, 700)
            else if (vezes >= 10) descobre()
            else { if (vezes % 3 == 2) volta(a); mostra(a, vezes + 1) }
        }, 500)
    }

    private fun cobre(a: Activity, pronto: (Boolean) -> Unit) {
        val d = a.window.decorView
        if (d.width <= 0 || d.height <= 0) { pronto(false); return }
        val b = try { Bitmap.createBitmap(d.width, d.height, Bitmap.Config.ARGB_8888) } catch (e: Throwable) { pronto(false); return }
        val poe = {
            descobre()
            val ok = try {
                val v = ImageView(a.applicationContext)
                v.setImageBitmap(b)
                v.setBackgroundColor(android.graphics.Color.BLACK)
                v.scaleType = ImageView.ScaleType.FIT_XY
                @Suppress("DEPRECATION")
                val tipo = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE
                @Suppress("DEPRECATION")
                val l = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, tipo,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_FULLSCREEN or
                        WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON, PixelFormat.OPAQUE)
                (a.applicationContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager).addView(v, l)
                capa = v
                true
            } catch (e: Exception) { false }
            // Um instante para a capa aparecer antes de o outro app abrir.
            h.postDelayed({ pronto(ok) }, 300)
            Unit
        }
        if (Build.VERSION.SDK_INT >= 26) {
            try { PixelCopy.request(a.window, b, { poe() }, h); return } catch (e: Exception) { }
        }
        try { d.draw(Canvas(b)) } catch (e: Exception) { }
        poe()
    }

    private fun descobre() {
        val v = capa ?: return
        capa = null
        try { (v.context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(v) } catch (e: Exception) { }
    }

    fun volta(a: Activity) {
        try { (a.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).appTasks.firstOrNull()?.moveToFront() } catch (e: Exception) { }
        try {
            a.applicationContext.startActivity(Intent(a, MainActivity::class.java).putExtra("volta", true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        } catch (e: Exception) { }
    }

    private val foco = AudioManager.OnAudioFocusChangeListener { }

    /** A pausa não chegou ao outro app: manda direto e, se preciso, toma a vez do som, o que obriga ele a parar. */
    @Suppress("DEPRECATION")
    private fun para(c: Context) {
        for (p in SPOTIFY) botaoDireto(c, p, KeyEvent.KEYCODE_MEDIA_PAUSE)
        val n = vez
        h.postDelayed({
            if (n == vez && ativa(c)) try { am(c).requestAudioFocus(foco, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN) } catch (e: Exception) { }
        }, 1200)
    }

    @Suppress("DEPRECATION")
    fun tecla(c: Context, cmd: String) {
        if (cmd == "para") { para(c); return }
        // Só pede ao app da música, sem tomar o som: um vídeo nosso pode estar falando agora.
        if (cmd == "cala") { for (p in SPOTIFY) botaoDireto(c, p, KeyEvent.KEYCODE_MEDIA_PAUSE); return }
        if (cmd == "play") {
            try { am(c).abandonAudioFocus(foco) } catch (e: Exception) { }
            // O Android entrega o play a quem tocou por último, que pode ser o YouTube: fala direto com o app da música.
            val p = pacote(c, "spotify")
            if (p != null) {
                val n = vez
                botaoDireto(c, p)
                h.postDelayed({ if (n == vez && !ativa(c)) envia(c, KeyEvent.KEYCODE_MEDIA_PLAY) }, 2000)
                return
            }
        }
        val k = when (cmd) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "proxima" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "anterior" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> return
        }
        envia(c, k)
    }

    private fun envia(c: Context, k: Int) {
        try {
            am(c).dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, k))
            am(c).dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, k))
        } catch (e: Exception) { }
    }
}

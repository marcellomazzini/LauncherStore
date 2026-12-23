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
 * Spotify e YouTube Music tocam no app deles, em segundo plano. O player nunca pode aparecer na TV:
 * 1. manda "play" sem abrir nada (continua o que tocou por último);
 * 2. só abre o app para trocar de playlist, e sempre com a tela coberta por uma imagem da própria propaganda.
 * Sem a permissão de cobrir a tela, não abre.
 */
object Musica {
    private val SPOTIFY = listOf("com.spotify.tv.android", "com.spotify.music")
    private val YTM = listOf("com.google.android.youtube.tvmusic", "com.google.android.apps.youtube.music")
    private val h = Handler(Looper.getMainLooper())
    @Volatile private var aviso = ""
    private var capa: View? = null
    private var vez = 0

    private fun am(c: Context) = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private fun prefs(c: Context) = c.getSharedPreferences("musica", Context.MODE_PRIVATE)

    fun ativa(c: Context): Boolean = try { am(c).isMusicActive } catch (e: Exception) { false }
    private fun podeCobrir(c: Context): Boolean = try { Settings.canDrawOverlays(c) } catch (e: Exception) { false }

    fun estado(c: Context, tv: String): String = JSONObject(tv).put("cobre", podeCobrir(c)).put("aviso", aviso).toString()

    fun permite(c: Context) {
        try {
            c.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + c.packageName)).apply { if (c !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
        } catch (e: Exception) { Actions.toast(c, "Esta TV não tem essa opção. Veja no painel como permitir pelo computador.") }
    }

    private fun pacote(c: Context, fonte: String): String? = (if (fonte == "spotify") SPOTIFY else YTM).firstOrNull {
        try { c.packageManager.getPackageInfo(it, 0); true } catch (e: Exception) { false }
    }

    private fun endereco(fonte: String, link: String): String? = if (fonte == "spotify")
        Regex("(playlist|album|artist)[/:]([A-Za-z0-9]+)").find(link)?.let { "spotify:" + it.groupValues[1] + ":" + it.groupValues[2] + ":play" }
        else Regex("[?&]list=([A-Za-z0-9_-]+)").find(link)?.let { "https://music.youtube.com/watch?list=" + it.groupValues[1] }

    private fun nome(fonte: String) = if (fonte == "spotify") "Spotify" else "YouTube Music"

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
                else aviso = "O ${nome(fonte)} não começou. Dê play nele uma vez na TV e volte, ou permita cobrir a tela."
            }
        }, 7000)
    }

    /** "Play" direto para o app, quando o Android não sabe a quem entregar a tecla. */
    private fun botaoDireto(c: Context, p: String) {
        try {
            for (r in c.packageManager.queryBroadcastReceivers(Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(p), 0)) {
                for (acao in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                    c.sendBroadcast(Intent(Intent.ACTION_MEDIA_BUTTON)
                        .setComponent(ComponentName(r.activityInfo.packageName, r.activityInfo.name))
                        .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                        .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(acao, KeyEvent.KEYCODE_MEDIA_PLAY)))
                }
                break
            }
        } catch (e: Exception) { }
    }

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
                a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).setPackage(p).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
                espera(a, n, 0, fonte, link)
            } catch (e: Exception) { aviso = "O ${nome(fonte)} desta TV não abriu a playlist."; descobre() }
        }
    }

    /** Volta assim que a música começa, ou em 14 segundos. */
    private fun espera(a: Activity, n: Int, meios: Int, fonte: String, link: String) {
        h.postDelayed({
            if (n != vez) return@postDelayed
            val toca = meios >= 6 && ativa(a)
            if (meios == 14 && !toca) tecla(a, "play")
            if (toca || meios >= 28) {
                if (toca) prefs(a).edit().putString("link", link).apply()
                else aviso = "O ${nome(fonte)} abriu, mas não começou a tocar. Confira a conta e o link."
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

    private fun volta(a: Activity) {
        try { (a.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).appTasks.firstOrNull()?.moveToFront() } catch (e: Exception) { }
        try {
            a.applicationContext.startActivity(Intent(a, MainActivity::class.java).putExtra("volta", true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        } catch (e: Exception) { }
    }

    fun tecla(c: Context, cmd: String) {
        val k = when (cmd) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "proxima" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "anterior" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> return
        }
        try {
            am(c).dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, k))
            am(c).dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, k))
        } catch (e: Exception) { }
    }
}

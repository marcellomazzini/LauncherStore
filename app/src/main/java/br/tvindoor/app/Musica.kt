package br.tvindoor.app

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent

/** Playlists do Spotify e do YouTube Music tocam no app deles: aqui só abrimos, voltamos e mandamos teclas de mídia. */
object Musica {
    private val SPOTIFY = listOf("com.spotify.tv.android", "com.spotify.music")
    private val YTM = listOf("com.google.android.youtube.tvmusic", "com.google.android.apps.youtube.music")
    val PACOTES = SPOTIFY + YTM

    private fun am(c: Context) = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    fun ativa(c: Context): Boolean = try { am(c).isMusicActive } catch (e: Exception) { false }

    /** Abre a playlist e volta para a propaganda alguns segundos depois. */
    fun abre(a: Activity, fonte: String, link: String): Boolean {
        val sp = fonte == "spotify"
        val u = if (sp) {
            val m = Regex("(playlist|album|artist)[/:]([A-Za-z0-9]+)").find(link) ?: return false
            "spotify:" + m.groupValues[1] + ":" + m.groupValues[2]
        } else {
            val m = Regex("[?&]list=([A-Za-z0-9_-]+)").find(link) ?: return false
            "https://music.youtube.com/watch?list=" + m.groupValues[1]
        }
        val pm = a.packageManager
        for (p in if (sp) SPOTIFY else YTM) {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(u)).setPackage(p).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val ok = try { a.startActivity(i); true } catch (e: Exception) {
                val l = pm.getLeanbackLaunchIntentForPackage(p) ?: pm.getLaunchIntentForPackage(p)
                try { if (l != null) { a.startActivity(l); true } else false } catch (e2: Exception) { false }
            }
            if (ok) {
                val h = Handler(Looper.getMainLooper())
                h.postDelayed({ if (!ativa(a)) tecla(a, "play") }, 5000)
                h.postDelayed({ volta(a) }, 8000)
                return true
            }
        }
        Actions.toast(a, if (sp) "Instale o Spotify nesta TV" else "Instale o YouTube Music nesta TV")
        return false
    }

    /** Alguns Androids não deixam um app voltar sozinho: nesse caso, basta apertar Início ou abrir o TV Indoor. */
    private fun volta(a: Activity) {
        try { (a.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).appTasks.firstOrNull()?.moveToFront() } catch (e: Exception) { }
        try { a.startActivity(Intent(a, MainActivity::class.java).putExtra("volta", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)) } catch (e: Exception) { }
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

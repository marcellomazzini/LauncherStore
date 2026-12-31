package br.tvindoor.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.File

/**
 * A Fire TV não aceita outro launcher como padrão, então o TV Indoor se abre quando ela liga ou acorda.
 * Até a Fire OS 7 é direto. Da Fire OS 8 em diante, o sistema exige a permissão de cobrir a tela.
 */
object Ligou {
    private fun quer(c: Context): Boolean = Musica.fire && try {
        JSONObject(File(c.filesDir, "config.json").readText()).optBoolean("ligar", true)
    } catch (e: Exception) { true }

    /** Tenta de novo depois, porque a tela da Amazon pode aparecer por cima na primeira vez. */
    fun abre(c: Context) {
        val app = c.applicationContext
        if (!quer(app)) return
        val h = Handler(Looper.getMainLooper())
        for (t in longArrayOf(2000, 12000)) h.postDelayed({
            traz(app)
        }, t)
    }

    /** Põe o TV Indoor na frente, se ainda não estiver. */
    fun traz(c: Context) {
        if (MainActivity.inst?.naFrente != true) try {
            // Pelo serviço do botão Home, quando ligado: da Fire OS 8 em diante, ele pode abrir telas sem outra permissão.
            (Casa.inst ?: c.applicationContext).startActivity(Intent(c, MainActivity::class.java).putExtra("volta", true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        } catch (e: Exception) { }
    }

    fun vigia(c: Context) {
        if (!Musica.fire) return
        c.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(x: Context, i: Intent) = abre(x)
        }, IntentFilter(Intent.ACTION_SCREEN_ON))
    }
}

class LigouReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) = Ligou.abre(c)
}

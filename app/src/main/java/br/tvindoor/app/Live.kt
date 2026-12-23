package br.tvindoor.app

import android.content.Context
import org.json.JSONObject
import java.io.File

/** Live do YouTube, sempre pelo link colado no painel. A tela da TV avisa quando ela acaba. */
class Live(ctx: Context) {
    @Volatile private var id = ""
    @Volatile private var vez = 0
    @Volatile private var msg = ""
    @Volatile private var desde = 0L

    init { File(ctx.filesDir, "yt-chave.txt").delete(); File(ctx.filesDir, "yt-canal.json").delete() } // até a 1.5 a TV procurava no canal

    companion object {
        fun video(link: String): String? = Regex("(?:[?&]v=|youtu\\.be/|/live/|/embed/|/shorts/)([A-Za-z0-9_-]{11})").find(link)?.groupValues?.get(1)
    }

    fun estado(): JSONObject = JSONObject().put("id", id).put("vez", vez).put("msg", msg)
    fun atual() = id

    /** Devolve o erro. Entrar de novo na mesma live chama de volta quem saiu com o Voltar. */
    fun entra(link: String): String? {
        val i = video(link) ?: return "Cole o link de uma live do YouTube."
        msg = ""; desde = System.currentTimeMillis(); vez++; id = i
        return null
    }

    fun acabou(i: String) { if (i == id) id = "" }
    fun encerra() { id = "" }
    fun falhou(i: String) { acabou(i); msg = "O YouTube não deixou exibir esta live fora do site dele." }
    fun diz(m: String) { msg = m }

    /** Segurança: ninguém transmite tanto tempo assim. */
    fun tique() { if (id.isNotEmpty() && System.currentTimeMillis() - desde > 12 * 3600_000L) id = "" }
}

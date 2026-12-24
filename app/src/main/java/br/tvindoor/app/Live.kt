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
    @Volatile private var fase = ""
    /** Última live e se ela foi para todas as TVs: Encerrar precisa alcançar as outras mesmo se aqui já acabou. */
    @Volatile var ultima = ""; private set
    @Volatile var foiTodas = false

    init { File(ctx.filesDir, "yt-chave.txt").delete(); File(ctx.filesDir, "yt-canal.json").delete() } // até a 1.5 a TV procurava no canal

    companion object {
        fun video(link: String): String? = Regex("(?:[?&]v=|youtu\\.be/|/live/|/embed/|/shorts/)([A-Za-z0-9_-]{11})").find(link)?.groupValues?.get(1)
    }

    fun estado(): JSONObject = JSONObject().put("id", id).put("vez", vez).put("msg", msg).put("fase", fase)
    fun atual() = id

    /** Devolve o erro. Entrar de novo na mesma live chama de volta quem saiu com o Voltar. */
    fun entra(link: String): String? {
        val i = video(link) ?: return "Cole o link de uma live do YouTube."
        msg = ""; desde = System.currentTimeMillis(); vez++; fase = "abrindo"; ultima = i; id = i; foiTodas = false
        return null
    }

    fun acabou(i: String) { if (i == id) id = "" }
    fun encerra() { id = "" }
    fun muda(i: String, f: String) { if (i == id) fase = f }
    fun falhou(i: String, cod: Int) {
        if (i != id) return
        acabou(i)
        msg = when (cod) {
            0 -> "A live não abriu nesta TV. Confira se ela já começou, se é pública e se a internet da TV está boa."
            2, 100 -> "O YouTube não encontrou esta live. Confira o link e se ela é pública."
            else -> "O YouTube não deixou exibir esta live fora do site dele. Quem transmite precisa permitir a incorporação."
        }
    }
    fun diz(m: String) { msg = m }

    /** Segurança: ninguém transmite tanto tempo assim. */
    fun tique() { if (id.isNotEmpty() && System.currentTimeMillis() - desde > 12 * 3600_000L) id = "" }
}

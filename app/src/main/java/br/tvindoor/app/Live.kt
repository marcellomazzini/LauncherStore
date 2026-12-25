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
    /** Jeito de tocar em uso ("1 de 3") e quantas vezes o painel pediu outro. */
    @Volatile private var modo = ""
    @Volatile private var troca = 0
    /** Última live e se ela foi para todas as TVs: Encerrar precisa alcançar as outras mesmo se aqui já acabou. */
    @Volatile var ultima = ""; private set
    @Volatile var foiTodas = false

    init { File(ctx.filesDir, "yt-chave.txt").delete(); File(ctx.filesDir, "yt-canal.json").delete() } // até a 1.5 a TV procurava no canal

    companion object {
        fun video(link: String): String? = Regex("(?:[?&]v=|youtu\\.be/|/live/|/embed/|/shorts/)([A-Za-z0-9_-]{11})").find(link)?.groupValues?.get(1)
    }

    fun estado(): JSONObject = JSONObject().put("id", id).put("vez", vez).put("msg", msg).put("fase", fase).put("modo", modo).put("troca", troca)
    fun atual() = id

    /** Devolve o erro. Entrar de novo na mesma live chama de volta quem saiu com o Voltar. */
    fun entra(link: String): String? {
        val i = video(link) ?: return "Cole o link de uma live do YouTube."
        msg = ""; desde = System.currentTimeMillis(); vez++; fase = "abrindo"; ultima = i; id = i; foiTodas = false
        return null
    }

    fun acabou(i: String) { if (i == id) id = "" }
    fun encerra() { id = "" }
    fun muda(i: String, f: String, m: String) { if (i == id) { fase = f; modo = m } }
    fun outroModo() { if (id.isNotEmpty()) { troca++; fase = "abrindo" } }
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

package br.tvindoor.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Diário de quando o app fechou ou saiu da tela sem ninguém pedir. O painel mostra em Este Aparelho. */
object Quedas {
    private var l: JSONArray? = null
    private fun arq(c: Context) = File(c.filesDir, "quedas.json")

    @Synchronized fun lista(c: Context): JSONArray = l ?: (try { JSONArray(arq(c).readText()) } catch (e: Exception) { JSONArray() }).also { l = it }

    /** Guarda as 12 últimas. Grava na hora: o app pode estar a um passo de fechar. */
    @Synchronized fun anota(c: Context, tipo: String, texto: String, em: Long = System.currentTimeMillis()) {
        val o = JSONArray().put(JSONObject().put("em", em).put("tipo", tipo).put("t", texto.take(420)))
        val a = lista(c); for (i in 0 until minOf(11, a.length())) o.put(a.get(i))
        l = o
        try { val t = File(c.filesDir, "quedas.tmp"); t.writeText(o.toString()); t.renameTo(arq(c)) } catch (e: Throwable) { }
    }

    /** Erro do programa em uma linha: o que foi e onde, na parte que é nossa. */
    fun resumo(e: Throwable): String {
        var x: Throwable = e; var n = 0; while (x.cause != null && n++ < 5) x = x.cause!!
        val onde = (x.stackTrace.firstOrNull { it.className.startsWith("br.tvindoor") } ?: x.stackTrace.firstOrNull())?.let { it.className.substringAfterLast('.') + "." + it.methodName + ":" + it.lineNumber } ?: ""
        return (x.javaClass.simpleName + " " + (x.message ?: "").take(140) + " em " + onde).replace(Regex("\\s+"), " ")
    }

    /** Vezes que fechou nos últimos minutos: evita ficar reabrindo sem parar. */
    @Synchronized fun recentes(c: Context, ms: Long): Int { val a = lista(c); val d = System.currentTimeMillis() - ms; return (0 until a.length()).count { a.getJSONObject(it).let { x -> x.optString("tipo") == "caiu" && x.optLong("em") > d } } }
}

package br.tvindoor.app

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Validade do plano do cliente. Só a agência muda, pelo Tailscale. A data fica na própria TV: vale sem internet e sem servidor.
 * Perto do fim o painel avisa; depois vem a tolerância; por fim a propaganda pausa. Nada é apagado.
 */
class Plano(ctx: Context) {
    private val arq = File(ctx.filesDir, "plano.json")
    private val diaFile = File(ctx.filesDir, "plano-dia.txt")

    private fun fmt() = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC"); isLenient = false }
    private fun dia(s: String): Long? = try { if (Regex("\\d{4}-\\d{2}-\\d{2}").matches(s)) fmt().parse(s)!!.time / 86_400_000L else null } catch (e: Exception) { null }
    private fun texto(d: Long): String = fmt().format(Date(d * 86_400_000L))
    private fun relogio(): Long = dia(SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()))!!

    /** Atrasar o relógio da TV não estica o plano: vale o maior dia já visto. Um salto grande para a frente não fica gravado. */
    private fun hoje(): Long {
        val r = relogio(); val v = try { diaFile.readText().trim().toLong() } catch (e: Exception) { 0L }
        if (r > v && (v == 0L || r - v <= 60)) try { diaFile.writeText(r.toString()) } catch (e: Exception) { }
        return maxOf(r, v)
    }

    @Synchronized fun bruto(): JSONObject = try { JSONObject(arq.readText()) } catch (e: Exception) { JSONObject().put("v", 0L).put("on", false) }

    fun estado(): JSONObject {
        val p = bruto()
        val o = JSONObject().put("on", p.optBoolean("on")).put("ate", p.optString("ate")).put("tol", p.optInt("tol", 7))
            .put("contato", p.optString("contato")).put("fone", p.optString("fone")).put("pausa", p.optBoolean("pausa"))
        if (!p.optBoolean("on")) return o.put("estado", "livre")
        val fim = dia(p.optString("ate")) ?: return o.put("estado", if (p.optBoolean("pausa")) "pausado" else "ok")
        val falta = fim - hoje()
        val tol = p.optInt("tol", 7)
        return o.put("falta", falta).put("resta", tol + falta).put("estado", when {
            p.optBoolean("pausa") -> "pausado"
            falta >= 0 -> if (falta <= 5) "aviso" else "ok"
            -falta <= tol -> "tolerancia"
            else -> "pausado"
        })
    }

    private fun mais1mes(d: Long): Long = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = d * 86_400_000L; add(Calendar.MONTH, 1) }.timeInMillis / 86_400_000L

    @Synchronized
    private fun poe(p: JSONObject) { val n = File(arq.path + ".novo"); n.writeText(p.toString()); if (!n.renameTo(arq)) arq.writeText(p.toString()) }

    /** cmd: salva, renova, pausa, libera, desliga. Devolve o erro. */
    @Synchronized
    fun muda(b: JSONObject): String? {
        val p = bruto()
        when (b.optString("cmd")) {
            "salva" -> {
                if (dia(b.optString("ate")) == null) return "Escolha a data de vencimento."
                p.put("on", true).put("ate", b.optString("ate")).put("tol", b.optInt("tol", 7).coerceIn(0, 60))
                    .put("contato", b.optString("contato").trim().take(60)).put("fone", b.optString("fone").filter { it.isDigit() }.take(15))
            }
            "renova" -> { diaFile.delete(); p.put("on", true).put("pausa", false).put("ate", texto(mais1mes(maxOf(dia(p.optString("ate")) ?: 0L, hoje())))) }
            "pausa" -> p.put("on", true).put("pausa", true)
            "libera" -> p.put("pausa", false)
            "desliga" -> p.put("on", false).put("pausa", false)
            else -> return "Comando desconhecido."
        }
        poe(p.put("v", maxOf(System.currentTimeMillis(), p.optLong("v") + 1)))
        return null
    }

    /** Vindo da TV principal. */
    @Synchronized
    fun recebe(p: JSONObject): Boolean { if (p.optLong("v") <= bruto().optLong("v")) return false; poe(p); return true }
}

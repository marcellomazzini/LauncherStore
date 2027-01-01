package br.tvindoor.app

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import org.json.JSONObject

/** O que fazer com cada tela que aparece. Sem nada do Android, para poder testar à parte. */
class CasaRegra {
    enum class Tela { AMAZON, OUTRA, IGNORA }
    private val voltas = ArrayDeque<Long>()
    private var descanso = 0L
    private var ajuste = true

    /** Quanto esperar antes de voltar. A Fire OS mostra a tela inicial de passagem quando vai para as Configurações: vindo do TV Indoor
     * ou de telas da Amazon, é preciso conferir se ela fica. Vindo de um app comum, não há o que esperar. */
    fun espera(): Long = if (ajuste) 500 else 0
    fun veio(pkg: String, nosso: String) { ajuste = pkg == nosso || pkg.startsWith("com.amazon.tv.") || pkg.startsWith("com.android.tv.settings") || pkg == "com.android.settings" }

    fun tela(pkg: String, cls: String, nosso: String): Tela = when {
        pkg.isEmpty() || pkg == "android" || pkg == "com.android.systemui" || pkg.contains("inputmethod") -> Tela.IGNORA
        pkg == nosso -> Tela.OUTRA
        pkg == AMAZON && cls.contains("HomeActivity") -> Tela.AMAZON
        // Avisos e menus que a Amazon abre sobre a própria tela inicial. As configurações também moram neste app, e são uma tela.
        pkg == AMAZON && !cls.contains("Activity") -> Tela.IGNORA
        else -> Tela.OUTRA
    }

    /** Muitas voltas em pouco tempo: algo está brigando pela tela. Descansa 2 minutos. */
    fun pode(t: Long): Boolean {
        if (t < descanso) return false
        while (voltas.isNotEmpty() && t - voltas.first() > 60_000) voltas.removeFirst()
        if (voltas.size >= 8) { voltas.clear(); descanso = t + 120_000; return false }
        voltas.addLast(t); return true
    }
    companion object { const val AMAZON = "com.amazon.tv.launcher" }
}

/**
 * Botão Home da Fire TV: a Amazon não deixa trocar o launcher.
 * O caminho principal é o app Home Redirect (github.com/Home-Redirect/firetv-home-redirect, licença MIT), que pega o botão antes da Fire TV.
 * O serviço daqui traz o TV Indoor de volta quando a tela da Amazon aparece. Fica só onde já tinha sido liberado, e se desliga
 * com o Home Redirect instalado, para os dois não disputarem o botão.
 */
object Casa {
    private const val PERM = "android.permission.WRITE_SECURE_SETTINGS"
    private val h = Handler(Looper.getMainLooper())
    @Volatile var inst: CasaServico? = null
    /** A pessoa pediu a tela da Amazon: fica nela até o TV Indoor ser aberto de novo. */
    @Volatile var solta = false
    private var cuidou = 0L

    const val REDIRECT = "app.homeredirect.tv"
    /** 0: o Home Redirect não está instalado. 1: instalado, mas desligado. 2: ligado. */
    fun redirect(c: Context): Int = try {
        c.packageManager.getPackageInfo(REDIRECT, 0)
        if ((Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "").split(':').any { it.startsWith("$REDIRECT/") }) 2 else 1
    } catch (e: Exception) { 0 }

    /** Abre o Home Redirect na TV. Devolve "" se deu certo. */
    fun abreRedirect(c: Context): String = try {
        val i = c.packageManager.getLeanbackLaunchIntentForPackage(REDIRECT) ?: c.packageManager.getLaunchIntentForPackage(REDIRECT)
        if (i == null) "O Home Redirect não está instalado nesta TV." else { Vigia.abrimos(); c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); "" }
    } catch (e: Exception) { "Não foi possível abrir o Home Redirect." }

    /** Com o Home Redirect instalado, tira o nosso serviço da disputa. */
    private fun cede(c: Context) {
        try { if (pode(c)) { if (listado(c)) lista(c, false) } else inst?.disableSelf() } catch (e: Throwable) { }
    }
    private fun listado(c: Context) = (Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "").split(':').any { ComponentName.unflattenFromString(it) == id(c) }

    private fun p(c: Context) = c.applicationContext.getSharedPreferences("casa", Context.MODE_PRIVATE)
    fun quer(c: Context) = p(c).getBoolean("quer", false)
    private fun pode(c: Context) = c.checkCallingOrSelfPermission(PERM) == PackageManager.PERMISSION_GRANTED
    private fun id(c: Context) = ComponentName(c, CasaServico::class.java)

    fun json(c: Context): JSONObject = JSONObject().put("quer", quer(c)).put("pode", pode(c)).put("ativo", inst != null).put("redir", redirect(c))

    /** Devolve "" se deu certo, ou o motivo. */
    fun liga(c: Context, sim: Boolean): String {
        if (sim && redirect(c) != 0) return "O Home Redirect já cuida do botão Home nesta TV."
        p(c).edit().putBoolean("quer", sim).apply()
        if (!pode(c)) return if (sim) "" else { try { inst?.disableSelf() } catch (e: Throwable) { }; "" }
        return try { lista(c, sim); "" } catch (e: Exception) { "Esta Fire TV não aceitou. Rode os comandos de novo no computador." }
    }

    /** Põe ou tira só o nosso serviço da lista, sem mexer nos outros. */
    private fun lista(c: Context, sim: Boolean) {
        val r = c.contentResolver; val k = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        val outros = (Settings.Secure.getString(r, k) ?: "").split(':').filter { it.isNotBlank() && it != "null" && ComponentName.unflattenFromString(it) != id(c) }
        val novo = if (sim) outros + id(c).flattenToString() else outros
        Settings.Secure.putString(r, k, novo.joinToString(":"))
        if (novo.isNotEmpty()) Settings.Secure.putInt(r, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
    }

    /** A Fire OS desliga o serviço quando o app é forçado a parar. Religa ao abrir o app e ao ligar a TV. */
    fun cuida(c: Context) {
        if (!Musica.fire) return
        if (redirect(c) != 0) { cede(c); return }
        if (!quer(c) || !pode(c)) return
        val app = c.applicationContext; val t = SystemClock.elapsedRealtime()
        if (cuidou > 0 && t - cuidou < 60_000) return
        cuidou = t
        h.postDelayed({
            if (inst == null && quer(app) && redirect(app) == 0) try { lista(app, false); h.postDelayed({ try { if (quer(app) && redirect(app) == 0) lista(app, true) } catch (e: Exception) { } }, 700) } catch (e: Exception) { }
        }, 6_000)
    }

    fun amazon(c: Context) {
        solta = true; Vigia.abrimos()
        if (redirect(c) == 2) Actions.toast(c, "Se voltar sozinho, desligue Redirect Home button no Home Redirect")
        try {
            val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(CasaRegra.AMAZON)
            if (c !is android.app.Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            c.startActivity(i)
        } catch (e: Exception) { solta = false; Actions.toast(c, "Não foi possível abrir a tela da Amazon") }
    }
}

class CasaServico : AccessibilityService() {
    private val h = Handler(Looper.getMainLooper())
    private val regra = CasaRegra()
    private var naAmazon = false

    override fun onServiceConnected() { Casa.inst = this }
    override fun onUnbind(i: Intent?): Boolean { sai(); return super.onUnbind(i) }
    override fun onDestroy() { sai(); super.onDestroy() }
    override fun onInterrupt() { }
    private fun sai() { h.removeCallbacksAndMessages(null); if (Casa.inst === this) Casa.inst = null }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e == null || e.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = e.packageName?.toString() ?: ""
        when (regra.tela(pkg, e.className?.toString() ?: "", packageName)) {
            CasaRegra.Tela.IGNORA -> if (pkg == CasaRegra.AMAZON) regra.veio(pkg, packageName)
            CasaRegra.Tela.OUTRA -> { regra.veio(pkg, packageName); naAmazon = false; h.removeCallbacksAndMessages(null) }
            CasaRegra.Tela.AMAZON -> {
                if (naAmazon) return
                naAmazon = true
                if (!Casa.quer(this) || Casa.solta) return
                if (Casa.redirect(this) != 0) { Casa.cuida(this); return }
                h.postDelayed({
                    if (vale() && regra.pode(SystemClock.elapsedRealtime())) {
                        abre()
                        // Até a Fire OS 7, o Android pode segurar aberturas por 5 segundos depois do botão Home. Insiste só se ela ainda estiver na frente.
                        for (t in longArrayOf(1500, 5200)) h.postDelayed({ if (vale()) abre() }, t)
                    } else if (naAmazon) naAmazon = false
                }, regra.espera())
            }
        }
    }
    private fun vale() = naAmazon && !Casa.solta && Casa.quer(this) && MainActivity.inst?.naFrente != true
    private fun abre() = try {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT).putExtra("volta", !Vigia.apertouHome()))
    } catch (e: Exception) { }
}

package br.tvindoor.app

import android.app.ActivityManager
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock

/**
 * Mantém a propaganda no ar. Se o app fechar sozinho, um alarme do Android o abre de novo e a propaganda continua.
 * O alarme é sempre empurrado para a frente enquanto o app está vivo; só toca se ele parar de empurrar.
 */
object Vigia {
    private val h = Handler(Looper.getMainLooper())
    private lateinit var app: Context
    private val p get() = app.getSharedPreferences("vigia", Context.MODE_PRIVATE)
    private const val PASSO = 30_000L
    private const val PRAZO = 80_000L
    @Volatile private var nossa = 0L      // última tela que nós mesmos abrimos
    @Volatile private var casa = 0L       // última vez que apertaram Home
    @Volatile private var trouxe = 0L
    @Volatile private var apertada = false // memória da TV no fim
    private var pagina = 0L
    private var base = 0                   // memória do app com a página já carregada
    @Volatile private var uso = 0
    private var inicio = 0L

    fun nasceu(c: Context) {
        app = c.applicationContext; inicio = SystemClock.elapsedRealtime(); pagina = inicio
        try { conta() } catch (e: Throwable) { }
        val antes = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            var reabre = false
            try {
                Quedas.anota(app, "caiu", "Erro no app: " + Quedas.resumo(e) + ". " + memoria())
                reabre = p.getBoolean("aberto", false) && Quedas.recentes(app, 600_000) < 4
                p.edit().putBoolean("aberto", false).putBoolean("anotado", true).commit()
                if (reabre) alarme(2500) else cancela()
            } catch (x: Throwable) { }
            if (reabre) { android.os.Process.killProcess(android.os.Process.myPid()); System.exit(10) } else antes?.uncaughtException(t, e)
        }
        try {
            @Suppress("DEPRECATION") val f = IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)
            val r = object : BroadcastReceiver() { override fun onReceive(x: Context, i: Intent) { if (i.getStringExtra("reason") in setOf("homekey", "recentapps", "assist")) casa = SystemClock.elapsedRealtime() } }
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(r, f, Context.RECEIVER_EXPORTED) else app.registerReceiver(r, f)
        } catch (e: Exception) { }
    }

    /** O app estava na tela da última vez e sumiu sem avisar? Descobre e anota o motivo. */
    private fun conta() {
        val s = p; if (!s.getBoolean("aberto", false)) return
        val em = s.getLong("em", 0); val mesma = s.getInt("ver", 0) == versao()
        s.edit().putBoolean("aberto", false).putBoolean("retoma", s.getBoolean("toca", false) && System.currentTimeMillis() - em < 900_000).commit()
        if (!mesma) return // fechou porque foi atualizado
        if (SystemClock.elapsedRealtime() < s.getLong("ligada", 0) || s.getInt("vezes", -1) != vezesLigada()) { Quedas.anota(app, "tv", "A TV foi desligada ou reiniciou.", em); return }
        Quedas.anota(app, "caiu", motivo(em) + " " + (s.getString("mem", "") ?: ""), em)
    }

    private fun motivo(em: Long): String {
        if (Build.VERSION.SDK_INT >= 30) try {
            val am = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val x = am.getHistoricalProcessExitReasons(app.packageName, 0, 5).firstOrNull { it.processName == app.packageName && it.timestamp > em - 120_000 }
            if (x != null) return when (x.reason) {
                3 -> "O Android fechou o app por falta de memória."
                4 -> "O app fechou por um erro."
                5 -> "O navegador ou o vídeo da TV travou e derrubou o app."
                6 -> "O app parou de responder e o Android o fechou."
                9 -> "O Android fechou o app por uso excessivo."
                10, 11 -> "O app foi encerrado nas configurações da TV ou por outro programa."
                12 -> "O navegador da TV foi atualizado ou caiu e levou o app junto."
                2 -> "O sistema da TV encerrou o app (sinal ${x.status})."
                else -> "O Android fechou o app (motivo ${x.reason})."
            } + (x.description?.take(90)?.let { " [$it]" } ?: "")
        } catch (e: Throwable) { }
        return if (p.getBoolean("aperto", false)) "O app fechou de repente, com a memória da TV no fim." else "O app fechou de repente: a TV encerrou, ou o navegador ou o vídeo travou."
    }

    /** Quantas vezes a TV já ligou: o relógio dela pode estar errado logo depois de ligar. */
    private fun vezesLigada() = try { android.provider.Settings.Global.getInt(app.contentResolver, "boot_count", 0) } catch (e: Exception) { 0 }
    private fun versao() = try { @Suppress("DEPRECATION") app.packageManager.getPackageInfo(app.packageName, 0).versionCode } catch (e: Exception) { 0 }

    /** Memória do app agora, no começo, e livre na TV. */
    private fun memoria(): String = try {
        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val i = ActivityManager.MemoryInfo(); am.getMemoryInfo(i); if (i.lowMemory) apertada = true
        @Suppress("DEPRECATION") val u = am.getProcessMemoryInfo(intArrayOf(android.os.Process.myPid()))[0].totalPss / 1024
        uso = u; if (base == 0 && SystemClock.elapsedRealtime() - pagina > 120_000) base = u
        val s = p; if (s.getLong("nasc", -1) != inicio) s.edit().putLong("nasc", inicio).putInt("mem0", u).apply()
        "Aberto há ${dur(SystemClock.elapsedRealtime() - inicio)}, usando $u MB (começou com ${p.getInt("mem0", u)}), ${i.availMem / 1048576} MB livres na TV."
    } catch (e: Throwable) { "" }
    private fun dur(ms: Long): String { val m = ms / 60000; return if (m < 60) "$m min" else "${m / 60} h ${m % 60} min" }

    private val bate = object : Runnable {
        override fun run() {
            if (MainActivity.inst?.naFrente != true) return
            Thread { try { marca() } catch (e: Throwable) { } }.start()
            alarme(PRAZO); h.postDelayed(this, PASSO)
        }
    }
    private fun marca() {
        val m = memoria(); if (MainActivity.inst?.naFrente != true) return
        p.edit().putBoolean("aberto", true).putBoolean("anotado", false).putLong("em", System.currentTimeMillis()).putLong("ligada", SystemClock.elapsedRealtime()).putInt("ver", versao()).putInt("vezes", vezesLigada()).putString("mem", m).putBoolean("aperto", apertada).apply()
    }

    fun entrou() { h.removeCallbacks(bate); h.post(bate) }
    fun tocando(sim: Boolean) { p.edit().putBoolean("toca", sim).apply() }

    /** Uma vez só: a propaganda estava no ar quando o app caiu? */
    fun retoma(): Boolean { val s = p; val r = s.getBoolean("retoma", false); if (r) s.edit().putBoolean("retoma", false).apply(); return r }
    fun retomar() { p.edit().putBoolean("retoma", p.getBoolean("toca", false)).commit() }

    /** Apertaram Home agora há pouco? Então é para ir à tela inicial, e não continuar a propaganda. */
    fun apertouHome() = casa > 0 && SystemClock.elapsedRealtime() - casa < 8000

    /** Nós mesmos abrimos outra tela (app, configurações, música): não é queda. */
    fun abrimos() { nossa = SystemClock.elapsedRealtime() }

    /** A propaganda saiu da frente. Se ninguém pediu, volta uma vez; se sair de novo em 5 minutos, respeita. */
    fun saiu() {
        val t = SystemClock.elapsedRealtime(); val tocava = p.getBoolean("toca", false)
        h.removeCallbacks(bate)
        val pedido = { AppTela.on || t - nossa < 600_000 && nossa > 0 || casa > t - 3000 || !(app.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive }
        if (!tocava || pedido()) { fechou(); return }
        h.postDelayed({
            if (MainActivity.inst?.naFrente == true) return@postDelayed
            if (pedido()) { fechou(); return@postDelayed }
            val volta = trouxe == 0L || t - trouxe > 300_000
            Quedas.anota(app, "frente", "Outra tela da TV passou na frente da propaganda sem ninguém pedir." + (if (volta) " O TV Indoor voltou sozinho. " else " ") + memoria())
            fechou()
            if (volta) { trouxe = SystemClock.elapsedRealtime(); Ligou.traz(app) }
        }, 12_000)
    }
    private fun fechou() { p.edit().putBoolean("aberto", false).apply(); cancela() }

    /** O navegador interno caiu (só do Android 8 em diante o app sobrevive a isso). */
    fun navegador(travou: Boolean) { Quedas.anota(app, "nav", (if (travou) "O navegador da TV travou" else "O Android fechou o navegador da TV por falta de memória") + ", e o app abriu a propaganda de novo. " + memoria()) }

    fun aperto(nivel: Int) { if (nivel == 15 || nivel >= 80) apertada = true }
    /** A página pergunta entre um item e outro: vale começar limpa? Só se a memória do app cresceu, e no máximo uma vez por hora.
     * Aparelhos simples vivem com pouca memória livre: recomeçar sem o app ter crescido não adianta nada. */
    fun renova(): Boolean {
        val t = SystemClock.elapsedRealtime(); if (!apertada || t - pagina < 3_600_000) return false
        apertada = false; if (base == 0 || uso < base + 80) return false
        pagina = t; base = 0
        Quedas.anota(app, "mem", "A memória da TV estava no fim, e a propaganda recomeçou limpa. " + memoria()); return true
    }

    private fun pi(): PendingIntent = PendingIntent.getBroadcast(app, 41, Intent(app, VoltaReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    private fun alarme(ms: Long) {
        val a = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager; val q = SystemClock.elapsedRealtime() + ms
        try {
            if (Build.VERSION.SDK_INT < 31 || a.canScheduleExactAlarms()) a.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, q, pi())
            else a.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, q, pi())
        } catch (e: Exception) { try { a.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, q, pi()) } catch (x: Exception) { } }
    }
    private fun cancela() { try { (app.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(pi()) } catch (e: Exception) { } }
}

/** O alarme tocou: o app parou de empurrá-lo, então caiu. Abre de novo. */
class VoltaReceiver : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { if (Quedas.recentes(c, 900_000) < 6) Ligou.traz(c) } }

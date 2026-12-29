package br.tvindoor.app

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject

/**
 * Outro app na tela, com o banner e o rodapé da propaganda por cima dele.
 * O Android não deixa pôr um app dentro de outro: o escolhido abre em tela cheia e as faixas flutuam por cima.
 * Serve também para a live no app do YouTube, sem faixas.
 */
object AppTela {
    private val h = Handler(Looper.getMainLooper())
    @Volatile var on = false; private set
    @Volatile var live = false; private set
    @Volatile private var pkg = ""
    @Volatile private var aviso = ""
    private var motivo = "voltar"
    private var saiu = false
    private var n = 0
    private var faixa: WebView? = null
    private var ouvindo = false

    /** Sem a permissão de cobrir a tela não há faixas, e do Android 10 em diante o app não consegue voltar sozinho. */
    fun pode(c: Context) = Musica.podeCobrir(c)
    private fun volta(c: Context) = pode(c) || Build.VERSION.SDK_INT < 29

    private val YT = listOf("com.amazon.firetv.youtube", "com.google.android.youtube.tv", "com.google.android.youtube.googletv", "com.google.android.youtube")
    private fun tem(c: Context, p: String) = try { c.packageManager.getPackageInfo(p, 0); true } catch (e: Exception) { false }
    fun youtube(c: Context): String? = if (volta(c)) YT.firstOrNull { tem(c, it) } else null

    private fun intencao(c: Context, p: String): Intent? {
        val m = c.packageManager; val q = Actions.equivale(p)
        return m.getLeanbackLaunchIntentForPackage(p) ?: m.getLeanbackLaunchIntentForPackage(q) ?: m.getLaunchIntentForPackage(q) ?: m.getLaunchIntentForPackage(p)
    }

    fun estado(c: Context): JSONObject = JSONObject().put("on", on).put("live", live).put("pkg", pkg).put("aviso", aviso).put("cobre", pode(c)).put("uso", uso(c)).put("fire", Musica.fire)

    /** Responde na hora se dá para abrir. O resto acontece na tela. */
    fun abre(a: MainActivity, p: String): Boolean {
        aviso = ""
        if (!pode(a)) { aviso = "Falta a permissão para mostrar a propaganda por cima do app."; return false }
        val i = intencao(a, p)
        if (i == null) { aviso = "Este app não está instalado nesta TV."; return false }
        h.post { vai(a, p, i, null, true) }
        return true
    }

    fun abreLive(a: MainActivity, video: String): Boolean {
        val p = youtube(a) ?: return false
        if (!Regex("[A-Za-z0-9_-]{11}").matches(video)) return false
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=$video")).setPackage(p)
        h.post { vai(a, p, i, intencao(a, p), false) }
        return true
    }

    private fun vai(a: MainActivity, p: String, i: Intent, reserva: Intent?, faixas: Boolean) {
        tira(); n++
        pkg = p; live = !faixas; motivo = "voltar"; saiu = false; on = true
        ouve(a.applicationContext)
        if (faixas && !poe(a.applicationContext)) { falhou(a, "Esta TV não deixou mostrar a propaganda por cima do app."); return }
        val abriu = listOfNotNull(i, reserva).any { try { a.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)); true } catch (e: Exception) { false } }
        if (!abriu) { falhou(a, "O app não abriu nesta TV."); return }
        val v = n
        h.postDelayed({ if (v == n && on && !saiu) falhou(a, "O app não abriu nesta TV.") }, 10_000)
        vigia(a.applicationContext, v, 0, 0, System.currentTimeMillis())
    }

    private fun falhou(a: MainActivity, m: String) { aviso = m; on = false; n++; tira(); a.js("if(window.appFechou)appFechou('erro')") }

    private fun poe(c: Context): Boolean = try {
        val w = WebView(c)
        w.setBackgroundColor(Color.TRANSPARENT)
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.settings.useWideViewPort = true
        w.settings.loadWithOverviewMode = false
        w.settings.textZoom = 100
        w.settings.mediaPlaybackRequiresUserGesture = false
        w.isVerticalScrollBarEnabled = false; w.isHorizontalScrollBarEnabled = false
        w.webViewClient = object : WebViewClient() {
            @android.annotation.TargetApi(26) override fun onRenderProcessGone(v: WebView, d: android.webkit.RenderProcessGoneDetail): Boolean { tira(); MainActivity.inst?.caiu(d.didCrash()); return true }
        }
        @Suppress("DEPRECATION")
        val tipo = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE
        @Suppress("DEPRECATION")
        val l = WindowManager.LayoutParams(-1, -1, tipo,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or // o controle remoto comanda o app de baixo
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_FULLSCREEN or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON, PixelFormat.TRANSLUCENT)
        (c.getSystemService(Context.WINDOW_SERVICE) as WindowManager).addView(w, l)
        faixa = w
        w.loadUrl("http://127.0.0.1:8090/tv?faixa=1")
        true
    } catch (e: Exception) { false }

    private fun tira() {
        val w = faixa ?: return; faixa = null
        try { (w.context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(w) } catch (e: Exception) { }
        try { w.loadUrl("about:blank"); w.destroy() } catch (e: Exception) { }
    }

    /** Pedido do painel, da live ou do plano: traz a propaganda de volta. */
    fun fecha(m: String) { if (on) h.post {
        if (!on) return@post
        motivo = m
        val v = n
        fun tenta(q: Int) {
            val a = MainActivity.inst
            if (v != n || !on) return
            if (a == null || q >= 8) { on = false; n++; tira(); return }
            if (q % 3 == 0) Musica.volta(a)
            h.postDelayed({ tenta(q + 1) }, 700)
        }
        tenta(0)
    } }

    fun saindo() { if (on) saiu = true }

    /** A propaganda voltou para a frente. Devolve o motivo, ou nada se nenhum app estava aberto. */
    fun voltou(): String? {
        if (!saiu) return null
        saiu = false; on = false; n++; tira()
        solta(pkg)
        return motivo
    }

    /** O app que ficou por baixo (YouTube, por exemplo) segura o som e pode reaparecer por um instante: fecha de vez. */
    private fun solta(p: String) {
        if (p.isEmpty() || Musica.eh(p)) return
        val v = n
        for (t in longArrayOf(1500, 5000)) h.postDelayed({
            val a = MainActivity.inst
            if (v == n && !on && a != null && a.naFrente) try { (a.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).killBackgroundProcesses(p) } catch (e: Exception) { }
        }, t)
    }

    /** Saiu do app pelo botão Home: a tela agora é de outro, então as faixas somem. */
    private fun largou() { if (on) { on = false; n++; tira() } }

    private fun ouve(c: Context) {
        if (ouvindo) return; ouvindo = true
        val r = object : BroadcastReceiver() {
            override fun onReceive(x: Context, i: Intent) { if (i.getStringExtra("reason") in setOf("homekey", "recentapps")) largou() }
        }
        @Suppress("DEPRECATION")
        val f = IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)
        try { if (Build.VERSION.SDK_INT >= 33) c.registerReceiver(r, f, Context.RECEIVER_EXPORTED) else c.registerReceiver(r, f) } catch (e: Exception) { }
    }

    @Suppress("DEPRECATION")
    private fun uso(c: Context): Boolean = try {
        (c.getSystemService(Context.APP_OPS_SERVICE) as android.app.AppOpsManager).checkOpNoThrow("android:get_usage_stats", android.os.Process.myUid(), c.packageName) == android.app.AppOpsManager.MODE_ALLOWED
    } catch (e: Exception) { false }

    /** A cada 3 segundos: o plano venceu? E, com a permissão de uso, a TV foi para a tela inicial dela? */
    private fun vigia(c: Context, v: Int, vezes: Int, fora: Int, desde: Long) {
        h.postDelayed({
            if (v != n || !on) return@postDelayed
            if (vezes % 10 == 9 && Server.inst?.pausado() == true) { fecha("painel"); return@postDelayed }
            val agora = System.currentTimeMillis()
            var f = fora; var ate = desde
            if (saiu && uso(c)) try {
                val e = (c.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager).queryEvents(desde, agora)
                val x = UsageEvents.Event(); var ult = ""
                while (e.hasNextEvent()) { e.getNextEvent(x); @Suppress("DEPRECATION") if (x.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) ult = x.packageName }
                if (ult.isNotEmpty()) f = if (ult != c.packageName && ult != pkg && ult in casas(c)) 1 else 0
                else if (f > 0) f++
                ate = agora
            } catch (e: Exception) { }
            if (f >= 2) largou() else vigia(c, v, vezes + 1, f, ate)
        }, 3000)
    }

    private fun casas(c: Context): Set<String> = try {
        c.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0).map { it.activityInfo.packageName }.toSet() - "com.android.settings" - "com.android.tv.settings"
    } catch (e: Exception) { emptySet() }

    /** A configuração mudou com o app aberto: se ele não é mais o escolhido, volta. */
    fun confere(texto: String) {
        if (!on || live) return
        try {
            val c = JSONObject(texto); val p = c.optJSONObject("div")?.optJSONObject("pri")
            if (c.optString("tema") != "dividida" || c.optString("orient", "h") != "h" || p?.optString("tipo") != "app" || p.optString("pkg") != pkg) fecha("painel")
        } catch (e: Exception) { }
    }
}

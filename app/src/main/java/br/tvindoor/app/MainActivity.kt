package br.tvindoor.app

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import java.net.Inet4Address
import java.net.NetworkInterface

class MainActivity : Activity() {
    companion object { @Volatile var inst: MainActivity? = null; private const val GRAVAR = "android.permission.WRITE_EXTERNAL_STORAGE" }

    fun requestHome() {
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            val rm = getSystemService(android.app.role.RoleManager::class.java)
            if (rm != null && rm.isRoleAvailable(android.app.role.RoleManager.ROLE_HOME)) {
                if (rm.isRoleHeld(android.app.role.RoleManager.ROLE_HOME)) {
                    Actions.toast(this, "Este launcher já é o padrão"); return
                }
                try {
                    startActivityForResult(rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_HOME), 77)
                    return
                } catch (e: Exception) { }
            }
        }
        Actions.homeSettings(this)
    }
    private lateinit var web: WebView
    private lateinit var video: Video
    private lateinit var telaLive: TelaLive
    private var askedBt = false
    private val home = "http://127.0.0.1:8090/tv"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        inst = this
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        web = WebView(this)
        // Fundo transparente: o vídeo toca atrás da página. Sem camada extra, para o YouTube não ser desenhado duas vezes.
        web.setBackgroundColor(Color.TRANSPARENT)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        // A página ocupa exatamente a tela, em HD, Full HD ou 4K, sem zoom nem fonte aumentada pelo sistema.
        web.settings.useWideViewPort = true
        web.settings.loadWithOverviewMode = false
        web.settings.textZoom = 100
        web.settings.setSupportZoom(false)
        web.overScrollMode = View.OVER_SCROLL_NEVER
        web.isVerticalScrollBarEnabled = false
        web.isHorizontalScrollBarEnabled = false
        web.settings.mediaPlaybackRequiresUserGesture = false
        web.addJavascriptInterface(Bridge(), "Android")
        web.webViewClient = object : WebViewClient() {
            override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) {
                if (r.isForMainFrame) v.postDelayed({ v.loadUrl(home) }, 1500)
            }
            // Sem isto, a queda do navegador interno fecha o app inteiro.
            @android.annotation.TargetApi(26) override fun onRenderProcessGone(v: WebView, d: android.webkit.RenderProcessGoneDetail): Boolean { caiu(d.didCrash()); return true }
        }
        web.isFocusable = true
        web.isFocusableInTouchMode = true
        val raiz = android.widget.FrameLayout(this); raiz.setBackgroundColor(Color.BLACK)
        video = Video(this, raiz)
        raiz.addView(web, android.widget.FrameLayout.LayoutParams(-1, -1))
        telaLive = TelaLive(this, raiz)
        setContentView(raiz)
        web.requestFocus()
        val retoma = Vigia.retoma(); Vigia.tocando(false) // a página avisa quando a propaganda começar
        web.loadUrl(if (retoma) "$home?volta=1" else home)
        // Até o Android 10, gravar na pasta Downloads pede permissão. Do 11 em diante, não.
        if (android.os.Build.VERSION.SDK_INT <= 29 && checkSelfPermission(GRAVAR) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(GRAVAR), 79)
        val f = android.content.IntentFilter().apply {
            addAction(android.content.Intent.ACTION_MEDIA_MOUNTED); addAction(android.content.Intent.ACTION_MEDIA_REMOVED)
            addAction(android.content.Intent.ACTION_MEDIA_UNMOUNTED); addAction(android.content.Intent.ACTION_MEDIA_BAD_REMOVAL); addDataScheme("file")
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(pendrive, f, RECEIVER_NOT_EXPORTED) else registerReceiver(pendrive, f)
    }

    private var caindo = false
    /** O navegador interno caiu: troca por um novo e continua a propaganda. */
    fun caiu(travou: Boolean) = runOnUiThread {
        if (caindo) return@runOnUiThread
        caindo = true
        Vigia.navegador(travou); Vigia.retomar()
        try { (web.parent as? android.view.ViewGroup)?.removeView(web); web.destroy() } catch (e: Exception) { }
        recreate()
    }
    override fun startActivityForResult(i: android.content.Intent, codigo: Int, o: Bundle?) { Vigia.abrimos(); super.startActivityForResult(i, codigo, o) }

    private val pendrive = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context, i: android.content.Intent) { Server.inst?.midia?.remontou() }
    }

    override fun onRequestPermissionsResult(codigo: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(codigo, p, r)
        if (codigo == 79) Server.inst?.midia?.remontou()
    }

    @Suppress("DEPRECATION")
    private fun immersive() {
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }

    override fun onResume() {
        super.onResume(); if (caindo) return; naFrente = true; Casa.solta = false; Casa.cuida(this); Vigia.entrou(); web.onResume(); telaLive.volta(); immersive(); web.requestFocus()
        val m = AppTela.voltou()
        web.evaluateJavascript("if(window.aoVoltar)aoVoltar()" + (if (m != null) ";if(window.appFechou)appFechou('$m')" else ""), null)
    }

    // Botão Home do controle: volta para a tela inicial.
    override fun onNewIntent(intent: android.content.Intent?) {
        super.onNewIntent(intent)
        if (intent?.getBooleanExtra("volta", false) == true) return // voltou sozinho depois de abrir a música
        web.evaluateJavascript("if(window.irInicio)irInicio()", null)
    }
    override fun onDestroy() { try { unregisterReceiver(pendrive) } catch (e: Exception) { }; video.para(0); telaLive.larga(); if (inst === this) inst = null; super.onDestroy() }
    @Volatile var naFrente = false
    override fun onPause() {
        naFrente = false; AppTela.saindo()
        if (caindo) { super.onPause(); return }
        Vigia.saiu()
        web.evaluateJavascript("if(window.aoSair)aoSair()", null)
        video.pausa()
        telaLive.pausa(); web.onPause(); super.onPause()
    }

    fun js(codigo: String) = runOnUiThread { if (!caindo) web.evaluateJavascript(codigo, null) }

    @Volatile private var tocando = false

    /** Durante a propaganda, as teclas do controle comandam a galeria (mesmo se o YouTube pegar o foco). */
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.keyCode == KeyEvent.KEYCODE_MENU) { // botão de três linhas do controle: abre os ajustes
            if (e.action == KeyEvent.ACTION_UP) web.evaluateJavascript("if(window.teclaMenu)teclaMenu()", null)
            return true
        }
        val c = if (!tocando) null else when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> "esq"
            KeyEvent.KEYCODE_DPAD_RIGHT -> "dir"
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> "ok"
            KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_REWIND -> "anterior"
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> "proximo"
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> "alterna"
            KeyEvent.KEYCODE_MEDIA_PLAY -> "play"
            KeyEvent.KEYCODE_MEDIA_PAUSE -> "pause"
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_MEDIA_STOP -> "voltar"
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> "abre"
            else -> null
        }
        if (c == null) return super.dispatchKeyEvent(e)
        if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0)
            web.evaluateJavascript("if(window.controle)controle('$c')", null)
        return true
    }

    @Deprecated("Launcher: voltar fecha a propaganda ou o menu")
    override fun onBackPressed() {
        web.evaluateJavascript("if(window.voltar)voltar()", null)
    }

    inner class Bridge {
        @JavascriptInterface
        fun launch(pkg: String) {
            runOnUiThread {
                val i = packageManager.getLeanbackLaunchIntentForPackage(pkg)
                    ?: packageManager.getLeanbackLaunchIntentForPackage(Actions.equivale(pkg))
                    ?: packageManager.getLaunchIntentForPackage(Actions.equivale(pkg))
                    ?: packageManager.getLaunchIntentForPackage(pkg)
                if (i != null) try { startActivity(i) } catch (e: Exception) { } else Actions.semApp(this@MainActivity, pkg)
            }
        }

        @JavascriptInterface
        fun ip(): String = try {
            NetworkInterface.getNetworkInterfaces().toList()
                .flatMap { it.inetAddresses.toList() }
                .filter { !it.isLoopbackAddress && it is Inet4Address }
                .sortedByDescending { it.isSiteLocalAddress && !Agencia.ehTs(it.hostAddress) } // o QR code usa o Wi-Fi, não o Tailscale
                .firstOrNull()?.hostAddress ?: ""
        } catch (e: Exception) { "" }

        /** onde: "esquerda,topo,largura,altura", de 0 a 1 da tela. */
        private fun lugar(s: String): DoubleArray = s.split(",").map { it.toDoubleOrNull() ?: 0.0 }.toDoubleArray().let { if (it.size == 4) it else doubleArrayOf(0.0, 0.0, 1.0, 1.0) }
        @JavascriptInterface fun videoAbre(n: Int, url: String, onde: String, giro: Int, cobre: Boolean, mudo: Boolean, cor: String) {
            val nome = url.substringBefore('?').substringAfterLast('/')
            runOnUiThread { video.abre(n, nome, lugar(onde), giro, cobre, mudo, cor) }
        }
        @JavascriptInterface fun videoLugar(onde: String) { runOnUiThread { video.move(lugar(onde)) } }
        @JavascriptInterface fun videoMudo(sim: Boolean) { runOnUiThread { video.mudo(sim) } }
        @JavascriptInterface fun videoPausa() { runOnUiThread { video.pausa() } }
        /** Devolve false quando o vídeo se perdeu e precisa ser aberto de novo. */
        @JavascriptInterface fun videoToca(): Boolean { runOnUiThread { video.toca() }; return video.vivo }
        @JavascriptInterface fun videoDeNovo() { runOnUiThread { video.deNovo() } }
        @JavascriptInterface fun vivoAbre(n: Int, video: String, orient: String, pc: Boolean, alt: Int) { runOnUiThread { telaLive.abre(n, video, orient, pc, alt) } }
        @JavascriptInterface fun vivoManda(n: Int, cmd: String) { runOnUiThread { telaLive.manda(n, cmd) } }
        @JavascriptInterface fun vivoFecha(n: Int) { runOnUiThread { telaLive.fecha(n) } }
        @JavascriptInterface fun vivoOlha(n: Int) { runOnUiThread { telaLive.olha(n) } }
        @JavascriptInterface fun appAbre(pkg: String): Boolean = AppTela.abre(this@MainActivity, pkg)
        @JavascriptInterface fun appLive(video: String): Boolean = AppTela.abreLive(this@MainActivity, video)
        /** "": não dá para abrir a live no app do YouTube. "fire": dá, e é o melhor jeito neste aparelho. */
        @JavascriptInterface fun appYoutube(): String = if (AppTela.youtube(this@MainActivity) == null) "" else if (Musica.fire) "fire" else "sim"
        @JavascriptInterface fun aparelho(): String = Aparelho.json(this@MainActivity).toString()
        @JavascriptInterface fun videoPara(n: Int) { runOnUiThread { video.para(n) } }
        @JavascriptInterface fun tocando(sim: Boolean) { tocando = sim; Vigia.tocando(sim) }
        /** Pouca memória: a página recomeça limpa entre um item e outro. */
        @JavascriptInterface fun renova(): Boolean = Vigia.renova()
        @JavascriptInterface fun musicaAbre(fonte: String, link: String) { runOnUiThread { Musica.abre(this@MainActivity, fonte, link) } }
        @JavascriptInterface fun musicaTroca(fonte: String, link: String) { runOnUiThread { Musica.troca(this@MainActivity, fonte, link) } }
        @JavascriptInterface fun musicaMostra(fonte: String, link: String) { runOnUiThread { Musica.mostraApp(this@MainActivity, fonte, link) } }
        @JavascriptInterface fun musicaTecla(cmd: String) { Musica.tecla(this@MainActivity, cmd) }
        @JavascriptInterface fun musicaLarga() { runOnUiThread { Musica.larga(this@MainActivity) } }
        @JavascriptInterface fun musicaAtiva(): Boolean = Musica.ativa(this@MainActivity)
        @JavascriptInterface fun musicaEstado(s: String) { Server.inst?.musicaEstado(s) }
        @JavascriptInterface fun status(): String = Status.json(this@MainActivity)
        @JavascriptInterface fun bluetooth() {
            runOnUiThread {
                if (Status.needsBtPermission(this@MainActivity) && !askedBt) {
                    askedBt = true
                    requestPermissions(arrayOf("android.permission.BLUETOOTH_CONNECT"), 78)
                } else Actions.bluetooth(this@MainActivity)
            }
        }
        @JavascriptInterface fun settings() { runOnUiThread { Actions.android(this@MainActivity) } }
        @JavascriptInterface fun wifi() { runOnUiThread { Actions.wifi(this@MainActivity) } }
        @JavascriptInterface fun telaAmazon() { runOnUiThread { Casa.amazon(this@MainActivity) } }
        @JavascriptInterface fun setDefault() { runOnUiThread { Actions.setDefault(this@MainActivity) } }
        @JavascriptInterface fun factory() { runOnUiThread { Actions.factory(this@MainActivity) } }
    }
}

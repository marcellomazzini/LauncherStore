package br.tvindoor.app

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout

/**
 * Tela só da live, por cima da página: em algumas TVs, a live dentro da página toca o som e não mostra a imagem.
 * No modo computador o YouTube entrega a live no mesmo formato dos vídeos comuns.
 */
class TelaLive(private val act: MainActivity, private val raiz: FrameLayout) {
    private val h = Handler(Looper.getMainLooper())
    private var web: WebView? = null
    private var n = 0

    @SuppressLint("SetJavaScriptEnabled")
    fun abre(id: Int, video: String, orient: String, pc: Boolean, alt: Int) {
        larga(); n = id
        if (!Regex("[A-Za-z0-9_-]{11}").matches(video)) return
        val w = try { WebView(act) } catch (e: Exception) { return }
        web = w
        w.setBackgroundColor(Color.BLACK)
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.settings.useWideViewPort = true
        w.settings.loadWithOverviewMode = false
        w.settings.setSupportZoom(false)
        w.settings.textZoom = 100
        w.settings.mediaPlaybackRequiresUserGesture = false
        if (pc) w.settings.userAgentString = computador(w.settings.userAgentString)
        w.isFocusable = false; w.isFocusableInTouchMode = false // o controle remoto continua com a página
        w.isVerticalScrollBarEnabled = false; w.isHorizontalScrollBarEnabled = false
        w.addJavascriptInterface(Ponte(id), "Ponte")
        w.webChromeClient = object : WebChromeClient() {
            override fun getDefaultVideoPoster(): Bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        }
        w.webViewClient = object : WebViewClient() {
            @android.annotation.TargetApi(26) override fun onRenderProcessGone(v: WebView, d: android.webkit.RenderProcessGoneDetail): Boolean { act.caiu(d.didCrash()); return true }
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean = r.isForMainFrame
        }
        raiz.addView(w, FrameLayout.LayoutParams(-1, -1))
        // Só abre depois de a tela ter o tamanho final, e diz esse tamanho à página.
        w.post {
            if (web !== w) return@post
            val d = act.resources.displayMetrics.density
            w.loadUrl("http://127.0.0.1:8090/vivo?v=$video&o=${if (orient == "vd" || orient == "ve") orient else "h"}&a=${alt.coerceIn(240, 2160)}&w=${Math.round(raiz.width / d)}&h=${Math.round(raiz.height / d)}")
        }
    }

    private fun computador(ua: String): String {
        val v = Regex("Chrome/([0-9.]+)").find(ua)?.groupValues?.get(1) ?: "120.0.0.0"
        return "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$v Safari/537.36"
    }

    inner class Ponte(private val id: Int) {
        @JavascriptInterface fun diz(tipo: String, v: Double) {
            if (tipo.matches(Regex("[a-z]{1,8}")) && !v.isNaN() && !v.isInfinite()) act.js("if(window.vivoEv)vivoEv($id,'$tipo',$v)")
        }
    }

    fun manda(id: Int, cmd: String) { if (id == n && cmd.matches(Regex("[a-z]{1,8}(:[0-9]{1,4})?"))) web?.evaluateJavascript("if(window.manda)manda('$cmd')", null) }
    fun fecha(id: Int) { if (id == n) larga() }
    fun pausa() { web?.onPause() }
    fun volta() { web?.onResume() }

    fun larga() {
        val w = web ?: return; web = null
        raiz.removeView(w)
        try { w.stopLoading(); w.loadUrl("about:blank"); w.removeAllViews(); w.destroy() } catch (e: Exception) { }
    }

    /** Olha a tela: 1 = tem imagem, 0 = miolo preto, 2 = imagem só em um canto, -1 = esta TV não deixa olhar. */
    fun olha(id: Int) {
        fun diz(v: Int) = act.js("if(window.vivoViu)vivoViu($id,$v)")
        val lw = raiz.width; val lh = raiz.height
        if (Build.VERSION.SDK_INT < 26 || lw < 8 || lh < 8 || !act.naFrente) { diz(-1); return }
        val b = Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888)
        try {
            PixelCopy.request(act.window, Rect(0, 0, lw, lh), b, { r ->
                if (r != PixelCopy.SUCCESS) diz(-1) else {
                    val p = IntArray(64 * 36); b.getPixels(p, 0, 64, 0, 0, 64, 36)
                    var miolo = 0; var todos = 0; var x0 = 64; var x1 = -1; var y0 = 36; var y1 = -1
                    for (y in 0 until 36) for (x in 0 until 64) {
                        val c = p[y * 64 + x]
                        if (maxOf(Color.red(c), Color.green(c), Color.blue(c)) <= 28) continue
                        todos++; if (x in 13..50 && y in 7..28) miolo++
                        x0 = minOf(x0, x); x1 = maxOf(x1, x); y0 = minOf(y0, y); y1 = maxOf(y1, y)
                    }
                    // Encosta em um canto e sobra pelo menos um terço preto nos dois sentidos.
                    val canto = todos > 40 && x1 - x0 < 43 && y1 - y0 < 24 && (x0 <= 2 || x1 >= 61) && (y0 <= 2 || y1 >= 33)
                    diz(if (canto) 2 else if (miolo > 8) 1 else 0)
                }
                b.recycle()
            }, h)
        } catch (e: Exception) { diz(-1) }
    }
}

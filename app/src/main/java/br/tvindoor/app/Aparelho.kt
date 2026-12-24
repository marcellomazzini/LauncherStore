package br.tvindoor.app

import android.app.ActivityManager
import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.media.MediaCodecList
import android.os.Build
import android.view.Display
import org.json.JSONArray
import org.json.JSONObject

/** Que aparelho é este e até onde ele vai: a TV escolhe a qualidade por aqui, e o painel mostra. */
object Aparelho {
    private var pronto: JSONObject? = null
    val id: String get() = (Build.MANUFACTURER + " " + Build.MODEL + " " + Build.VERSION.SDK_INT).trim()

    @Synchronized fun json(ctx: Context): JSONObject {
        pronto?.let { return it }
        val o = JSONObject().put("id", id)
        // Cada parte por si: um aparelho que não responde uma delas ainda mostra o resto.
        fun tenta(f: () -> Unit) { try { f() } catch (e: Throwable) { } }
        tenta {
            val tv = (ctx.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
            val pm = ctx.packageManager
            o.put("tipo", when {
                Musica.fire -> "Amazon Fire TV"
                pm.hasSystemFeature("com.google.android.tv") || pm.hasSystemFeature("android.software.leanback") || tv -> "Android TV ou Google TV"
                else -> "TV Box com Android"
            })
            o.put("modelo", if (Build.MODEL.startsWith(Build.MANUFACTURER, true)) Build.MODEL else Build.MANUFACTURER + " " + Build.MODEL).put("android", Build.VERSION.RELEASE)
        }
        tenta { val m = ctx.resources.displayMetrics; o.put("tela", minOf(m.widthPixels, m.heightPixels)) }
        tenta {
            val d = (ctx.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).getDisplay(Display.DEFAULT_DISPLAY)
            o.put("saida", minOf(d.mode.physicalWidth, d.mode.physicalHeight)).put("hz", Math.round(d.mode.refreshRate))
        }
        var fraco = false
        tenta {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val i = ActivityManager.MemoryInfo(); am.getMemoryInfo(i)
            o.put("ram", i.totalMem / 1048576); fraco = am.isLowRamDevice || i.totalMem < 1300L * 1048576
        }
        tenta { if (Build.VERSION.SDK_INT >= 26) android.webkit.WebView.getCurrentWebViewPackage()?.versionName?.let { o.put("web", it.substringBefore('.')) } }
        tenta {
            val l = JSONArray(); val chips = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder && !lento(it.name) }
            for ((mime, nome) in listOf("video/avc" to "H.264", "video/hevc" to "HEVC", "video/x-vnd.on2.vp9" to "VP9", "video/av01" to "AV1")) {
                var alt = 0; var fps = 0
                for (c in chips) if (c.supportedTypes.any { it.equals(mime, true) }) {
                    val v = c.getCapabilitiesForType(mime).videoCapabilities ?: continue
                    for ((w, h) in listOf(3840 to 2160, 1920 to 1080, 1280 to 720)) if (h >= alt && v.isSizeSupported(w, h)) {
                        val q = if (v.areSizeAndRateSupported(w, h, 60.0)) 60 else 30
                        if (h > alt || q > fps) { alt = h; fps = q }
                        break
                    }
                }
                if (alt > 0) l.put(JSONObject().put("n", nome).put("h", alt).put("fps", fps))
            }
            o.put("chip", l)
        }
        o.put("fraco", fraco)
        pronto = o
        return o
    }

    /** Decodificador feito por programa, sem chip: serve para vídeo pequeno, trava nos grandes. */
    fun lento(c: String) = Regex("^(OMX\\.google|c2\\.android|OMX\\.ffmpeg)", RegexOption.IGNORE_CASE).containsMatchIn(c)
}

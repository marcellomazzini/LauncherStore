package br.tvindoor.app

import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import org.json.JSONObject
import java.io.File

/** Abre o vídeo na própria TV antes de colocar na propaganda: tamanho, capa e se o chip dela dá conta. */
object Exame {
    private val NOMES = mapOf("video/avc" to "H.264", "video/hevc" to "HEVC", "video/dolby-vision" to "Dolby Vision", "video/av01" to "AV1",
        "video/x-vnd.on2.vp9" to "VP9", "video/x-vnd.on2.vp8" to "VP8", "video/mp4v-es" to "MPEG-4", "video/mpeg2" to "MPEG-2", "video/3gpp" to "H.263")

    fun de(f: File, midia: Midia, capa: Boolean): JSONObject {
        val o = JSONObject()
        try { le(f, o) } catch (e: Throwable) { if (e !is LinkageError) o.put("aviso", "A TV não reconheceu este arquivo. Exporte o vídeo como MP4 (H.264) e envie de novo.").put("ruim", true) }
        if (capa) try { foto(f, midia)?.let { o.put("thumb", it) } } catch (e: Throwable) { }
        return o
    }

    private fun MediaFormat.num(k: String): Int = try { if (containsKey(k)) getInteger(k) else 0 } catch (e: Exception) { try { getFloat(k).toInt() } catch (x: Exception) { 0 } }

    private fun le(f: File, o: JSONObject) {
        val e = MediaExtractor()
        try {
            e.setDataSource(f.path)
            val t = (0 until e.trackCount).map { e.getTrackFormat(it) }.firstOrNull { (it.getString(MediaFormat.KEY_MIME) ?: "").startsWith("video/") }
                ?: throw Exception("sem vídeo")
            val mime = t.getString(MediaFormat.KEY_MIME) ?: ""
            var w = t.num(MediaFormat.KEY_WIDTH); var h = t.num(MediaFormat.KEY_HEIGHT)
            val fps = t.num(MediaFormat.KEY_FRAME_RATE)
            // O mesmo teste que o Android faz para escolher o chip: tamanho, perfil e quadros por segundo.
            val tipo = if (mime == "video/dolby-vision") "video/hevc" else mime // vídeo HDR do iPhone: por baixo é HEVC
            val lista = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            fun acha(comFps: Boolean): String? = try {
                val x = MediaFormat.createVideoFormat(tipo, w, h)
                if (comFps && fps in 1..240) x.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                if (tipo == mime && t.containsKey(MediaFormat.KEY_PROFILE)) x.setInteger(MediaFormat.KEY_PROFILE, t.getInteger(MediaFormat.KEY_PROFILE))
                lista.findDecoderForFormat(x)
            } catch (x: Exception) { null }
            val cheio = acha(true); val algum = cheio ?: acha(false)
            val g = t.num("rotation-degrees"); if (g == 90 || g == 270) { val a = w; w = h; h = a }
            val lado = minOf(w, h)
            val info = (if (lado >= 2000) "4K" else if (lado >= 1400) "2K" else if (lado >= 1000) "Full HD" else if (lado >= 700) "HD" else "$w x $h") +
                (if (fps > 0) ", $fps quadros" else "") + ", " + (NOMES[mime] ?: mime.removePrefix("video/"))
            val seg = try { if (t.containsKey(MediaFormat.KEY_DURATION)) t.getLong(MediaFormat.KEY_DURATION) / 1e6 else 0.0 } catch (x: Exception) { 0.0 }
            val mbps = if (seg > .5) Math.round(f.length() * 8 / seg / 1e5) / 10.0 else 0.0
            o.put("w", w).put("h", h).put("mbps", mbps).put("info", info)
            if (algum == null) o.put("ruim", true).put("aviso", "O chip desta TV não toca este vídeo ($info). Envie em Full HD, MP4 (H.264).")
            else if ((cheio == null || Aparelho.lento(algum)) && w * h > 1280 * 720) o.put("aviso", "Este vídeo é pesado para esta TV ($info) e pode travar. Em Full HD com 30 quadros fica liso.")
        } finally { e.release() }
    }

    fun dura(f: File): Double {
        if (!f.exists()) return 0.0
        return try { val r = MediaMetadataRetriever(); try { r.setDataSource(f.path); (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) / 1000.0 } finally { r.release() } } catch (e: Throwable) { 0.0 }
    }

    private fun foto(f: File, midia: Midia): String? {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(f.path)
            val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val b = r.getFrameAtTime(minOf(1_000_000L, dur * 1000 / 3), MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return null
            val s = minOf(1f, 480f / maxOf(b.width, b.height))
            val p = android.graphics.Bitmap.createScaledBitmap(b, maxOf(1, (b.width * s).toInt()), maxOf(1, (b.height * s).toInt()), true)
            val nome = "mini-${System.currentTimeMillis()}-${(100..999).random()}.jpg"
            val tmp = midia.novo(nome)
            tmp.outputStream().use { p.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, it) }
            return if (midia.fecha(tmp, nome) != null) "/media/$nome" else null
        } finally { r.release() }
    }
}

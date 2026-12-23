package br.tvindoor.app

import org.json.JSONObject
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Cópia de segurança em um .zip: ajustes e arquivos da galeria. Não inclui a chave do Google nem o que vem da nuvem e do Instagram. */
object Copia {
    fun grava(cfg: String, midia: Midia, saida: OutputStream) {
        ZipOutputStream(saida.buffered(65536)).use { z ->
            z.setLevel(Deflater.NO_COMPRESSION)
            z.putNextEntry(ZipEntry("config.json")); z.write(cfg.toByteArray(Charsets.UTF_8)); z.closeEntry()
            // "\/media/" é como o JSON do Android escreve a barra.
            Regex("/media\\\\?/([A-Za-z0-9_-]+\\.[a-z0-9]{1,5})").findAll(cfg).map { it.groupValues[1] }.distinct()
                .filter { !it.startsWith("nuvem-") && !it.startsWith("insta-") }.map { midia.acha(it) }.filter { it.exists() }.forEach { f ->
                z.putNextEntry(ZipEntry("media/" + f.name)); f.inputStream().use { it.copyTo(z, 65536) }; z.closeEntry()
            }
        }
    }

    private class Limite(e: InputStream, var falta: Long) : FilterInputStream(e) {
        override fun read(): Int { if (falta <= 0) return -1; val r = super.read(); if (r >= 0) falta--; return r }
        override fun read(b: ByteArray, o: Int, n: Int): Int {
            if (falta <= 0) return -1
            val r = super.read(b, o, minOf(n.toLong(), falta).toInt())
            if (r > 0) falta -= r
            return r
        }
        override fun close() { }
    }

    /** Devolve o config.json da cópia, já com os arquivos no lugar. */
    fun le(entrada: InputStream, tam: Long, midia: Midia): String {
        val l = Limite(entrada, tam)
        var cfg = ""
        val z = ZipInputStream(l.buffered(65536))
        while (true) {
            val e = z.nextEntry ?: break
            if (e.name == "config.json") cfg = z.readBytes().toString(Charsets.UTF_8)
            else if (Regex("media/[A-Za-z0-9_-]+\\.[a-z0-9]{1,5}").matches(e.name)) {
                val n = e.name.removePrefix("media/")
                val tmp = midia.novo(n)
                tmp.outputStream().use { z.copyTo(it, 65536) }
                midia.fecha(tmp, n)
            }
        }
        val b = ByteArray(65536)
        while (l.read(b, 0, b.size) >= 0) { }
        if (!JSONObject(cfg).has("galeria")) throw Exception("sem galeria")
        return cfg
    }
}

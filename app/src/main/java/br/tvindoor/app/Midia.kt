package br.tvindoor.app

import android.content.Context
import android.os.Environment
import android.os.storage.StorageManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Onde ficam os arquivos. Fotos, vídeos e músicas vão para Download/Imagens, Download/Vídeos, Download/Músicas e Download/Notícias,
 * na TV, em um pendrive ou em um cartão. Miniaturas, logotipo e ícones ficam sempre na pasta interna do app.
 */
class Midia(private val ctx: Context) {
    class Local(val id: String, val nome: String, val raiz: File, val doApp: File?)

    private val interna = File(ctx.filesDir, "media").also { it.mkdirs() }
    private val escolhaFile = File(ctx.filesDir, "guardar.txt")
    private val meusFile = File(ctx.filesDir, "meus.txt") // só apaga das pastas públicas o que o próprio app gravou
    private val meus = HashSet<String>()
    private val achados = java.util.concurrent.ConcurrentHashMap<String, File>()
    private val testados = HashMap<String, Long>()
    @Volatile private var mudando = false
    @Volatile private var feitos = 0
    @Volatile private var total = 0
    @Volatile private var erro = ""

    init { try { if (meusFile.exists()) meus.addAll(meusFile.readLines()) } catch (e: Exception) { } }

    companion object {
        private val VIDEO = setOf("mp4", "mov", "m4v", "webm", "mkv", "avi", "3gp", "ts", "mpg", "mpeg")
        private val SOM = setOf("mp3", "m4a", "aac", "ogg", "wav", "flac", "opus", "wma")
        const val TV = "tv"
        const val FOLGA = 200_000_000L
        private fun visivel(n: String) = Regex("(foto|video|mus|nuvem|insta|not|gal)-.*").matches(n) && !n.endsWith("-capa.jpg")
        private fun sub(n: String): String {
            val x = n.removeSuffix(".part").substringAfterLast('.').lowercase()
            // Fotos das notícias: as escolhidas em cada fonte e as das notícias escritas no painel.
            return if (n.startsWith("not-") || n.startsWith("gal-")) "Notícias" else if (x in VIDEO) "Vídeos" else if (x in SOM) "Músicas" else "Imagens"
        }
    }

    fun escolhido(): String = try { escolhaFile.readText().trim().ifEmpty { TV } } catch (e: Exception) { TV }

    /** A TV e tudo o que estiver espetado nela e o Android deixar usar. */
    @Suppress("DEPRECATION")
    fun locais(): List<Local> {
        val out = ArrayList<Local>()
        out.add(Local(TV, "Memória da TV", Environment.getExternalStorageDirectory(), null))
        val sm = try { ctx.getSystemService(Context.STORAGE_SERVICE) as? StorageManager } catch (e: Exception) { null }
        fun nome(f: File): String = try {
            (if (android.os.Build.VERSION.SDK_INT >= 24) sm?.getStorageVolume(f)?.getDescription(ctx) else null) ?: ""
        } catch (e: Exception) { "" }
        try {
            ctx.getExternalFilesDirs(null).drop(1).filterNotNull().forEach { d ->
                val raiz = File(d.path.substringBefore("/Android/"))
                if (Environment.getExternalStorageState(d) == Environment.MEDIA_MOUNTED && out.none { it.raiz == raiz })
                    out.add(Local(raiz.name, nome(raiz).ifEmpty { "Pendrive ou cartão" }, raiz, d))
            }
        } catch (e: Exception) { }
        if (android.os.Build.VERSION.SDK_INT >= 30) try {
            sm?.storageVolumes?.forEach { v ->
                val raiz = v.directory
                if (raiz != null && !v.isPrimary && v.state == Environment.MEDIA_MOUNTED && out.none { it.raiz == raiz })
                    out.add(Local(raiz.name, v.getDescription(ctx) ?: "Pendrive ou cartão", raiz, null))
            }
        } catch (e: Exception) { }
        return out
    }

    private fun bases(l: Local): List<File> = listOfNotNull(File(l.raiz, "Download"), l.doApp)

    /** Grava um arquivo vazio de teste: é o único jeito confiável de saber se o Android deixa. */
    private fun grava(d: File): Boolean {
        synchronized(testados) {
            if (d.isDirectory && System.currentTimeMillis() - (testados[d.path] ?: 0L) < 60_000) return true
            return try {
                d.mkdirs()
                val t = File(d, "tv-indoor-teste.part")
                t.delete(); t.writeText("x"); val ok = t.length() == 1L; t.delete()
                if (ok) testados[d.path] = System.currentTimeMillis()
                ok
            } catch (e: Exception) { false }
        }
    }

    private fun base(l: Local): File? = bases(l).firstOrNull { grava(File(it, "Imagens")) }

    /** Pasta em uso agora: a escolhida, senão a Downloads da TV, senão a interna. */
    private fun atual(): Pair<Local?, File> {
        val ls = locais()
        val quero = escolhido()
        for (l in listOfNotNull(ls.find { it.id == quero }, ls.first())) base(l)?.let { return Pair(l, it) }
        return Pair(null, interna)
    }

    private fun pasta(nome: String): File {
        if (!visivel(nome)) return interna
        val (l, b) = atual()
        if (l == null) return interna
        val d = File(b, sub(nome))
        return if (grava(d)) d else interna
    }

    fun livre(): Long = atual().let { it.second.usableSpace }
    fun total(): Long = atual().let { it.second.totalSpace }
    fun livrePara(nome: String): Long = pasta(nome).usableSpace

    /** Arquivo temporário já na pasta certa. Termine com [fecha]. */
    fun novo(nome: String): File { anota(nome); return File(pasta(nome), "$nome.part") }

    fun fecha(tmp: File, nome: String): File? {
        var f = File(tmp.parentFile, nome)
        if (!tmp.renameTo(f)) {
            // Já existe um arquivo de outra instalação com o mesmo nome: guarda na pasta interna.
            f = File(interna, nome)
            try { tmp.inputStream().use { e -> f.outputStream().use { e.copyTo(it, 65536) } } } catch (e: Exception) { f.delete(); tmp.delete(); return null }
            tmp.delete()
        }
        anota(nome); achados[nome] = f
        return f
    }

    @Synchronized private fun anota(nome: String) { if (meus.add(nome)) try { meusFile.appendText(nome + "\n") } catch (e: Exception) { } }

    private fun pastas(): List<File> {
        val out = ArrayList<File>(); out.add(interna)
        for (l in locais()) for (b in bases(l)) for (s in listOf("Imagens", "Vídeos", "Músicas", "Notícias")) out.add(File(b, s))
        return out
    }

    /** Procura em todas as pastas. Se não achar, devolve um caminho que não existe. */
    fun acha(n: String): File {
        val nome = File(n).name
        achados[nome]?.let { if (it.canRead() && it.length() > 0) return it }
        achados.remove(nome)
        for (d in pastas()) { val f = File(d, nome); if (f.isFile && f.canRead() && f.length() > 0) { achados[nome] = f; return f } }
        return File(interna, nome)
    }

    /** Tudo o que o app gravou, em qualquer pasta. */
    private fun lista(): List<File> = pastas().flatMap { d ->
        (d.listFiles()?.toList() ?: emptyList()).filter { it.isFile && (d == interna || synchronized(this) { meus.contains(it.name.removeSuffix(".part")) }) }
    }

    fun limpa(sobra: (String) -> Boolean, idade: Long) {
        lista().forEach { if (sobra(it.name) && System.currentTimeMillis() - it.lastModified() > idade) apaga(it) }
    }

    /** Excluído no painel: sai do disco na hora, em qualquer pasta em que esteja. */
    fun exclui(nomes: Set<String>) { if (nomes.isNotEmpty()) lista().forEach { if (it.name in nomes) apaga(it) } }

    private fun apaga(f: File) {
        achados.remove(f.name)
        f.delete()
        if (f.exists()) return // a faxina de hora em hora tenta de novo
        if (f.parentFile == interna) return
        // Até o Android 10, o índice de mídia guarda a miniatura de arquivos apagados: tira de lá também.
        try {
            if (android.os.Build.VERSION.SDK_INT <= 29)
                ctx.contentResolver.delete(android.provider.MediaStore.Files.getContentUri("external"), "_data=?", arrayOf(f.path))
        } catch (e: Throwable) { }
    }

    fun estado(): JSONObject {
        val (l, b) = atual()
        val ls = locais()
        val quero = escolhido()
        val meusArq = lista().filter { visivel(it.name) && !it.name.endsWith(".part") }
        return JSONObject().put("arquivos", meusArq.size).put("ocupa", meusArq.sumOf { it.length() }).put("escolhido", quero).put("emUso", l?.id ?: "interna").put("falta", ls.none { it.id == quero })
            .put("caminho", if (l == null) "Pasta interna do app" else if (l.id == TV) b.name else b.path.removePrefix(l.raiz.path + "/"))
            .put("doApp", l != null && l.id != TV && b == l.doApp)
            .put("mudando", mudando).put("feitos", feitos).put("total", total).put("erro", erro)
            .put("locais", JSONArray().apply { ls.forEach { put(JSONObject().put("id", it.id).put("nome", it.nome)
                .put("livre", it.raiz.usableSpace).put("total", it.raiz.totalSpace)) } })
    }

    fun escolhe(id: String): String? {
        val l = locais().find { it.id == id } ?: return "Este local não está mais conectado na TV."
        if (mudando) return "Espere terminar de mover os arquivos."
        if (base(l) == null) return "O Android desta TV não deixa gravar neste local."
        escolhaFile.writeText(id)
        arruma()
        return null
    }

    fun remontou() { achados.clear(); synchronized(testados) { testados.clear() }; arruma() }

    /** Leva para o local em uso o que ficou em outro. Copia, confere e só então apaga o antigo. */
    fun arruma() {
        synchronized(this) { if (mudando) return; mudando = true }
        feitos = 0; total = 0; erro = ""
        Thread {
            try {
                val ls = locais()
                val alvo = ls.find { it.id == escolhido() }
                if (alvo != null && base(alvo) != null) {
                    val fora = lista().filter { visivel(it.name) && !it.name.endsWith(".part") && it.parentFile != pasta(it.name) }
                    if (fora.sumOf { it.length() } > livre() - FOLGA) { if (fora.isNotEmpty()) erro = "Não há espaço para mover os arquivos. Eles continuam onde estavam." }
                    else {
                        total = fora.size
                        for (f in fora) { leva(f); feitos++ }
                    }
                }
            } catch (e: Exception) { erro = "Não foi possível mover todos os arquivos. Os que faltam continuam onde estavam." }
            finally { mudando = false }
        }.start()
    }

    private fun leva(f: File) {
        val d = File(pasta(f.name), f.name)
        if (d.path == f.path) return
        if (!(d.canRead() && d.length() == f.length())) {
            val tmp = novo(f.name)
            try { f.inputStream().use { e -> tmp.outputStream().use { e.copyTo(it, 262144) } } } catch (e: Exception) { tmp.delete(); throw e }
            if (tmp.length() != f.length() || !tmp.renameTo(d)) { tmp.delete(); throw Exception("cópia") }
            d.setLastModified(f.lastModified())
        }
        anota(f.name); achados[f.name] = d; f.delete()
    }
}

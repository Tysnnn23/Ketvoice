package com.ketvoice.app.data

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.lang.reflect.Type

/**
 * 9.3 (owner: « Améliore la rapidité de chargement »): what a page showed last, kept in the cache folder, so that the page
 * opened again (after a new start too, or offline) shows it at once while the catalogue is asked again behind it.
 * One small file per page, the least recently opened deleted first. Only a real answer is ever written: never a
 * failure nor an empty one, and never the address of a sound, which would be out of date.
 */
object SavedAnswers {
    const val MAX_FILES = 240
    const val MAX_BYTES = 12L * 1024 * 1024
    const val KEEP_MS = 30L * 24 * 3_600_000
    private const val MAX_ONE = 600_000
    @Volatile private var folder: File? = null
    private val gson = Gson()

    fun init(context: Context) { if (folder == null) folder = File(context.applicationContext.cacheDir, "answers-v1") }
    /** Host tests: null keeps nothing. */
    internal fun useFolder(dir: File?) { folder = dir }

    /** The key of a catalogue page. */
    fun page(request: CatalogRequest) = "page:${request.kind}:${request.id}"

    private fun file(key: String): File? = folder?.let { File(it, DiskBudget.sha256(key)) }

    fun <T : Any> read(key: String, type: Type, now: Long = System.currentTimeMillis()): T? = runCatching {
        val saved = file(key)?.takeIf { it.isFile && now - it.lastModified() < KEEP_MS } ?: return null
        gson.fromJson<T>(saved.readText(), type)
    }.getOrNull()

    fun write(key: String, value: Any) {
        runCatching {
            val target = file(key) ?: return
            val text = gson.toJson(value)
            if (text.length > MAX_ONE) return
            val dir = target.parentFile!!.apply { mkdirs() }
            val part = File.createTempFile("answer", ".part", dir)
            part.writeText(text)
            if (!part.renameTo(target)) part.delete()
            synchronized(this) { if (++written % 16 == 1) trim(dir) }
        }
    }
    private var written = 0

    /** [value], shown now, for the next time. */
    suspend fun keep(key: String, value: Any) = withContext(Dispatchers.IO) { write(key, value) }

    internal fun trim(dir: File) {
        DiskBudget.trim(dir, MAX_BYTES)
        val all = dir.listFiles().orEmpty().filter { !it.name.endsWith(".part") }.map { it to it.lastModified() }
        if (all.size > MAX_FILES) all.sortedBy { it.second }.take(all.size - MAX_FILES * 9 / 10).forEach { it.first.delete() }
    }

    fun forget(key: String) { runCatching { file(key)?.delete() } }

    /**
     * [show]s what was saved under [key], then what [ask] answers now when it is another answer. An answer [real] refuses
     * (a failure, an empty page) is never kept and never takes the place of the saved one. True when something was shown.
     */
    suspend inline fun <reified T : Any> latest(key: String, noinline real: (T) -> Boolean, noinline ask: suspend () -> T?, noinline show: (T) -> Unit): Boolean =
        latest(key, object : TypeToken<T>() {}.type, real, ask, show)

    @PublishedApi internal suspend fun <T : Any> latest(key: String, type: Type, real: (T) -> Boolean, ask: suspend () -> T?, show: (T) -> Unit): Boolean {
        val saved = withContext(Dispatchers.IO) { read<T>(key, type)?.takeIf { runCatching { real(it) }.getOrDefault(false) } }
        if (saved != null) show(saved)
        val fresh = try { ask() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        if (fresh == null || !real(fresh)) return saved != null
        if (fresh != saved) show(fresh)
        // Written again when it is the same too: its age starts again.
        withContext(Dispatchers.IO) { write(key, fresh) }
        return true
    }
}

/** What the search page showed for a query: ranked titles, artists and albums. */
internal data class SavedSearch(val tracks: List<Track> = emptyList(), val artists: List<MusicArtist> = emptyList(), val albums: List<CatalogAlbum> = emptyList()) {
    companion object {
        private fun key(query: String) = "search:" + query.trim().lowercase()

        suspend fun read(query: String): SavedSearch? = withContext(Dispatchers.IO) {
            SavedAnswers.read<SavedSearch>(key(query), SavedSearch::class.java)?.takeIf { it.tracks.isNotEmpty() }
        }

        suspend fun write(query: String, shown: SavedSearch) {
            // A title that carries the address of its sound comes from a source of the listener's: asked again each time.
            val lasting = shown.copy(tracks = shown.tracks.filter { it.streamUrl == null && it.downloadUrl == null }.take(60))
            if (lasting.tracks.isNotEmpty()) withContext(Dispatchers.IO) { SavedAnswers.write(key(query), lasting) }
        }

        /** Most services did not answer this time: what was saved says more than what came. */
        fun poorer(fresh: List<Track>, saved: SavedSearch): Boolean = fresh.size * 2 < saved.tracks.size
    }
}

/** The catalogue's categories and chart, the last ones known first. */
object SavedCatalogue {
    suspend fun genres(show: (List<CatalogGenre>) -> Unit) = SavedAnswers.latest<List<CatalogGenre>>("genres", { it.isNotEmpty() }, { CatalogRepo.genres() }, show)
    suspend fun chart(show: (CatalogChart) -> Unit) = SavedAnswers.latest<CatalogChart>("chart", { !it.isEmpty }, { CatalogRepo.chart() }, show)
}

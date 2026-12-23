package com.ketvoice.app.data

import android.content.Context
import android.net.Uri
import coil.intercept.Interceptor
import coil.request.ImageResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * The size of a cover asked from the catalogue's image server (9.3). It hands out 1000 × 1000 pictures (150 to 250 KB); a tile
 * or a row of [SMALL_PX] pixels at most is served by the same picture at that size, about 70 % lighter, never enlarged.
 */
internal object CoverSizes {
    const val SMALL_PX = 500
    private const val WHOLE = "/1000x1000-000000-80-0-0.jpg"
    private const val SMALL = "/${SMALL_PX}x$SMALL_PX-000000-80-0-0.jpg"

    /** The address of the lighter picture, or null when [url] has none. */
    fun small(url: String): String? = if (url.endsWith(WHOLE) && ".dzcdn.net/" in url) url.removeSuffix(WHOLE) + SMALL else null

    /** The address that suits a picture shown [width] × [height] pixels ([url] itself for a large one, or an unknown size). */
    fun forSize(url: String, width: Int?, height: Int?): String =
        if (width == null || height == null || width !in 1..SMALL_PX || height !in 1..SMALL_PX) url else small(url) ?: url
}

class PermanentImageInterceptor(context: Context) : Interceptor {
    private val dir = File(context.filesDir, "artwork-permanent").apply { mkdirs() }
    private val locks = ConcurrentHashMap<String, Mutex>()
    /** Addresses whose picture is saved, found once per session (7.5). */
    private val saved = ConcurrentHashMap<String, File>()
    /** Opens a connection; the host tests count them. */
    internal var open: (URL) -> HttpURLConnection = { Net.open(it) }

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val url = when (val data = chain.request.data) {
            is String -> data
            is Uri -> data.toString()
            else -> return chain.proceed(chain.request)
        }
        if (!url.startsWith("https://")) return chain.proceed(chain.request)
        fun pixels(d: coil.size.Dimension) = (d as? coil.size.Dimension.Pixels)?.px
        val wanted = CoverSizes.forSize(url, pixels(chain.size.width), pixels(chain.size.height))
        // 7.5: a cover already saved goes on at once, on the caller's thread, so that Coil finds it in its memory
        // cache in the same frame instead of after a hop to the disk threads (the cover flashed empty, then faded in).
        // 9.3: the whole picture first, when it is there: never two copies of a cover for a page and its tile.
        (saved[url] ?: saved[wanted])?.takeIf { it.isFile }?.let { return chain.proceed(chain.request.newBuilder().data(it).build()) }
        val local = withContext(Dispatchers.IO) {
            onDisk(url) ?: keep(wanted)
                // The lighter picture refused: the whole one. The whole one out of reach (offline): the lighter one seen in a list.
                ?: (if (wanted != url) keep(url) else CoverSizes.small(url)?.let(::onDisk))
        }
        return chain.proceed(if (local != null) chain.request.newBuilder().data(local).build() else chain.request)
    }

    /**
     * The whole cover of the title heard, kept once its sound plays (9.3): lists ask for the lighter one, and the player
     * must show the whole one offline as well.
     */
    suspend fun keepWhole(url: String) { if (CoverSizes.small(url) != null && saved[url] == null) withContext(Dispatchers.IO) { onDisk(url) ?: keep(url) } }

    private fun key(url: String) = MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun onDisk(url: String): File? = File(dir, key(url)).takeIf { it.isFile && it.length() > 0 }?.also { DiskBudget.touch(it); saved[url] = it }

    private suspend fun keep(url: String): File? {
        val key = key(url)
        return locks.getOrPut(key) { Mutex() }.withLock {
            onDisk(url)?.let { return@withLock it }
            val dest = File(dir, key)
            var c: HttpURLConnection? = null
            val tmp = File(dir, "$key.part")
            try {
                c = open(URL(url)).apply {
                    connectTimeout = 8000; readTimeout = 12000
                    setRequestProperty("User-Agent", "Ketvoice/2.0")
                }
                if (c.responseCode !in 200..299) return@withLock null
                val type = c.contentType.orEmpty()
                if (!type.startsWith("image/") && type != "application/octet-stream") return@withLock null
                c.inputStream.use { input -> tmp.outputStream().use { output ->
                    val buffer = ByteArray(16384)
                    var total = 0
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        require(total <= 25_000_000)
                        output.write(buffer, 0, n)
                    }
                } }
                if (tmp.length() > 0 && tmp.renameTo(dest)) dest.also { saved[url] = it } else null
            } catch (_: Exception) { null }
            finally { c?.disconnect(); tmp.delete() }
        }
    }

    companion object {
        /** The app's own, for what keeps a cover without showing it. */
        @Volatile internal var shared: PermanentImageInterceptor? = null
    }
}

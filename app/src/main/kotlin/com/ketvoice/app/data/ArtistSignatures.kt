package com.ketvoice.app.data

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

internal data class ArtistSignature(val url: String, val format: String, val source: String,
                                    val attribution: String, val monochrome: Boolean = true)

/** HD portrait/background from Fanart, plus an authentic signature or logo. */
internal data class ArtistArtwork(
    val photo: String? = null,
    val background: String? = null,
    val signature: ArtistSignature? = null,
    val logo: ArtistSignature? = null
) {
    val hero: String? get() = photo ?: background
}

/** Opt-in artist identity artwork. Provider credentials never leave the broker. */
internal object ArtistSignatures {
    private val base = KetvoiceApi.BASE.substringBeforeLast('/') + "/ketvoice-artists"
    private data class Entry(val signature: ArtistSignature?, val expires: Long)
    private val cache = linkedMapOf<String, Entry>()
    private val lock = Mutex()
    private fun name(value: String) = value.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")

    private data class ArtEntry(val artwork: ArtistArtwork, val expires: Long)
    // Access-ordered LRU: frequently opened artists stay warm.
    private val artCache = object : LinkedHashMap<String, ArtEntry>(64, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ArtEntry>?) = size > 256
    }
    private var disk: File? = null

    @Synchronized fun init(context: Context) {
        if (disk != null) return
        val target = File(context.applicationContext.filesDir, "artist-artwork-v1.json")
        disk = target
        runCatching {
            if (!target.isFile || target.length() > 4 * 1024 * 1024) return@runCatching
            val root = JSONObject(target.readText(Charsets.UTF_8))
            val now = System.currentTimeMillis()
            root.keys().forEach { key ->
                val entry = root.optJSONObject(key) ?: return@forEach
                if (entry.optLong("expires") <= now) return@forEach
                artCache[key] = ArtEntry(ArtworkCodec.decode(entry.optJSONObject("art")), entry.optLong("expires"))
            }
        }
    }

    private suspend fun persist() = withContext(Dispatchers.IO) {
        val target = disk ?: return@withContext
        runCatching {
            val root = JSONObject()
            artCache.forEach { (key, entry) ->
                root.put(key, JSONObject().put("expires", entry.expires).put("art", ArtworkCodec.encode(entry.artwork)))
            }
            val atomic = android.util.AtomicFile(target)
            val out = atomic.startWrite()
            try { out.write(root.toString().toByteArray(Charsets.UTF_8)); atomic.finishWrite(out) }
            catch (failure: Exception) { atomic.failWrite(out); throw failure }
        }
    }

    suspend fun find(artist: String): ArtistSignature? = artwork(artist).logo

    /**
     * Multi-source artist artwork. Fanart portraits/backgrounds come from the same
     * MusicBrainz identity as the logo; an authentic Wikidata P109 signature wins
     * over the logo. Photos are gated by [AppSettings.artistPhotos], signatures and
     * logos by [AppSettings.artistSignatures] (network consent).
     */
    suspend fun artwork(artist: String, includeSignature: Boolean = AppSettings.artistSignatures.value): ArtistArtwork {
        val photos = AppSettings.artistPhotos.value
        val signatures = includeSignature && AppSettings.artistSignatures.value
        if ((!photos && !signatures) || artist.isBlank() || artist.length > 160) return ArtistArtwork()
        return lock.withLock {
            val key = name(artist) + if (signatures) "|sig3" else "|photo"
            artCache[key]?.takeIf { it.expires > System.currentTimeMillis() }?.let { return@withLock it.artwork }
            var lifetime = 10 * 60_000L
            // The two services are asked side by side and judged apart: the broker is often
            // rate-limited (429), and that must never cost the signature of the archive.
            val (broker, archive) = coroutineScope {
                val fromBroker = async(Dispatchers.IO) {
                    try { request(artist, signatures) } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
                }
                val fromArchive = async(Dispatchers.IO) {
                    if (!signatures) null
                    else try { requestArchive(artist) } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
                }
                fromBroker.await() to fromArchive.await()
            }
            if (broker == null) lifetime = 60_000L
            val base = broker ?: ArtistArtwork()
            // Respect each consent independently: the broker returns everything it knows, the app
            // only keeps what the user allowed. A handwritten signature comes before a logo.
            val result = base.copy(
                photo = base.photo.takeIf { photos },
                background = base.background.takeIf { photos },
                signature = (base.signature ?: archive).takeIf { signatures },
                logo = base.logo.takeIf { signatures }
            )
            if (result.hero != null || result.logo != null || result.signature != null)
                lifetime = if (broker == null) 3 * 60_000L else 12 * 60 * 60_000L
            artCache[key] = ArtEntry(result, System.currentTimeMillis() + lifetime)
            persist()
            result
        }
    }

    /** Kept for the existing settings screen and tests. */
    suspend fun fetchLogo(artist: String): ArtistSignature? = find(artist)

    /** Drops the cached portrait/background/signature so the next open refetches. */
    suspend fun invalidate(artist: String) = lock.withLock {
        val clean = name(artist)
        artCache.keys.filter { it.startsWith(clean) }.forEach { artCache.remove(it) }
        cache.keys.filter { it == clean }.forEach { cache.remove(it) }
        persist()
    }

    private fun request(artist: String, signature: Boolean): ArtistArtwork {
        val suffix = if (signature) "&signature=1" else ""
        val connection = URL("$base/logo?artist=${URLEncoder.encode(artist.trim(), "UTF-8")}$suffix")
            .openConnection() as HttpURLConnection
        return try {
            // A cached broker answer is fast; a cold one must not freeze the page.
            connection.connectTimeout = 6_000
            connection.readTimeout = 10_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("apikey", KetvoiceApi.ANON_KEY)
            connection.setRequestProperty("Authorization", "Bearer ${KetvoiceApi.ANON_KEY}")
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36")
            when (connection.responseCode) {
                404 -> ArtistArtwork()
                200 -> {
                    val bytes = connection.inputStream.use { input ->
                        val output = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            require(output.size() + count <= 256 * 1024) { "Oversized artwork response" }
                            output.write(buffer, 0, count)
                        }
                        output.toByteArray()
                    }
                    parseArtwork(JSONObject(bytes.toString(Charsets.UTF_8)), artist)
                }
                else -> throw java.io.IOException("Artwork service unavailable")
            }
        } finally { connection.disconnect() }
    }

    private const val ARCHIVE = "https://artistsignature.velixir.run/v1/signatures"

    private fun requestArchive(artist: String): ArtistSignature? {
        val connection = URL("$ARCHIVE?artist=${URLEncoder.encode(artist.trim(), "UTF-8")}").openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 6_000
            connection.readTimeout = 10_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("User-Agent", "Ketvoice/${com.ketvoice.app.BuildConfig.VERSION_NAME} (Android)")
            if (connection.responseCode != 200) return null
            val bytes = connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(output.size() + count <= 256 * 1024) { "Oversized signature response" }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            parseArchive(JSONObject(bytes.toString(Charsets.UTF_8)), artist)
        } finally { connection.disconnect() }
    }

    private fun words(value: String): String = java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    /** What a Commons file name says about whose signature it is: no possessive, no note in brackets, no "signature". */
    internal fun signatureStem(name: String): String {
        val decoded = runCatching { java.net.URLDecoder.decode(name, "UTF-8") }.getOrDefault(name)
        val bare = decoded.replace(Regex("\\([^)]*\\)"), " ").replace(Regex("(?i)['’]s(?![\\p{L}\\p{N}])"), "")
        val noise = setOf("sig", "signature", "signatures", "signatur", "autograph", "autographe", "firma", "assinatura", "handwritten", "unterschrift", "original")
        return words(bare).split(' ').filterNot { it in noise || it.all(Char::isDigit) }.joinToString(" ")
    }

    /**
     * The first signature of the archive's answer whose file is named after the artist
     * alone ("Drake_sig.svg" for Drake, never "Francis_Drake_Signature.svg"). Wikimedia
     * files are read through Commons' own PNG rendering, so SVG signatures display too.
     */
    internal fun parseArchive(root: JSONObject, artist: String): ArtistSignature? {
        val wanted = words(artist).takeIf { it.isNotEmpty() } ?: return null
        val items = root.optJSONArray("signatures") ?: return null
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val asset = item.optJSONObject("asset") ?: continue
            val source = item.optJSONObject("source") ?: continue
            val license = item.optJSONObject("license")?.optString("name").orEmpty()
            when (source.optString("provider")) {
                "signature_archive" -> {
                    val uri = runCatching { URI(asset.optString("url")) }.getOrNull() ?: continue
                    if (uri.scheme != "https" || uri.host != "raw.githubusercontent.com" || uri.rawUserInfo != null ||
                        uri.rawQuery != null || !uri.path.startsWith("/itsmeadarsh2008/signature-archive/") ||
                        !Regex("(?i).*\\.(png|webp)$").matches(uri.path)) continue
                    val file = words(uri.path.substringAfterLast('/').substringBeforeLast('.'))
                    if (file != wanted) continue
                    return ArtistSignature(uri.toASCIIString(), "image", source.optString("url"),
                        listOf("Signature Archive", license).filter { it.isNotBlank() }.joinToString(" · "))
                }
                "wikimedia_commons" -> {
                    val page = runCatching { URI(source.optString("url")) }.getOrNull() ?: continue
                    if (page.scheme != "https" || page.host != "commons.wikimedia.org" || !page.path.startsWith("/wiki/File:")) continue
                    val fileName = page.path.removePrefix("/wiki/File:")
                    if (fileName.isBlank() || fileName.contains('/') || !Regex("(?i).*\\.(svg|png)$").matches(fileName)) continue
                    val stem = signatureStem(fileName.substringBeforeLast('.'))
                    if (stem != wanted) continue
                    return ArtistSignature("https://commons.wikimedia.org/wiki/Special:FilePath/${page.rawPath.removePrefix("/wiki/File:")}?width=800", "image",
                        page.toASCIIString(), listOf("Wikimedia Commons", license).filter { it.isNotBlank() }.joinToString(" · "))
                }
            }
        }
        return null
    }

    internal fun parseArtwork(root: JSONObject, artist: String): ArtistArtwork {
        val logo = parse(root, artist)
        val photo = safeArt(root.optJSONObject("photo"), "portrait")
        val background = safeArt(root.optJSONObject("background"), "background")
        val signature = parseSignature(root.optJSONObject("signature"))
        return ArtistArtwork(photo, background, signature, logo)
    }

    private fun safeArt(value: JSONObject?, kind: String): String? {
        if (value == null || value.optString("kind") != kind || value.optString("provider") != "fanart.tv") return null
        val uri = runCatching { URI(value.optString("url")) }.getOrNull() ?: return null
        if (uri.scheme != "https" || uri.host != "assets.fanart.tv" || uri.rawUserInfo != null ||
            uri.port !in setOf(-1, 443) || uri.rawQuery != null || uri.rawFragment != null ||
            !uri.path.startsWith("/fanart/") ||
            !Regex("(?i).*\\.(png|jpe?g|webp)$").matches(uri.path)) return null
        return uri.toASCIIString()
    }

    private fun parseSignature(value: JSONObject?): ArtistSignature? {
        if (value == null || value.optString("kind") != "signature" ||
            value.optString("provider") != "wikimedia-commons") return null
        val uri = runCatching { URI(value.optString("url")) }.getOrNull() ?: return null
        if (uri.scheme != "https" || uri.host != "commons.wikimedia.org" || uri.rawUserInfo != null ||
            uri.port !in setOf(-1, 443) || uri.rawFragment != null ||
            !uri.path.startsWith("/wiki/Special:FilePath/")) return null
        val width = Regex("(?:^|&)width=(\\d{1,4})(?:&|$)").find(uri.rawQuery.orEmpty())?.groupValues?.get(1)?.toIntOrNull()
        if (uri.rawQuery != null && (width == null || width !in 100..2000)) return null
        val source = value.optString("source")
        if (!Regex("https://www\\.wikidata\\.org/wiki/Q\\d+").matches(source)) return null
        return ArtistSignature(uri.toASCIIString(), "image", source, "Wikimedia Commons", monochrome = true)
    }

    suspend fun findLegacy(artist: String): ArtistSignature? {
        if (!AppSettings.artistSignatures.value || artist.isBlank() || artist.length > 160) return null
        return lock.withLock {
            val key = name(artist)
            cache[key]?.takeIf { it.expires > System.currentTimeMillis() }?.let { return@withLock it.signature }
            var lifetime = 10 * 60_000L
            val result = try {
                withContext(Dispatchers.IO) {
                    val connection = URL("$base/logo?artist=${URLEncoder.encode(artist.trim(), "UTF-8")}")
                        .openConnection() as HttpURLConnection
                    try {
                        connection.connectTimeout = 10_000
                        connection.readTimeout = 18_000
                        connection.instanceFollowRedirects = false
                        connection.setRequestProperty("Accept", "application/json")
                        connection.setRequestProperty("apikey", KetvoiceApi.ANON_KEY)
                        connection.setRequestProperty("Authorization", "Bearer ${KetvoiceApi.ANON_KEY}")
                        connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36")
                        when (connection.responseCode) {
                            404 -> null
                            200 -> {
                                val bytes = connection.inputStream.use { input ->
                                    val output = java.io.ByteArrayOutputStream()
                                    val buffer = ByteArray(8192)
                                    while (true) {
                                        val count = input.read(buffer)
                                        if (count < 0) break
                                        require(output.size() + count <= 256 * 1024) { "Oversized signature response" }
                                        output.write(buffer, 0, count)
                                    }
                                    output.toByteArray()
                                }
                                parse(JSONObject(bytes.toString(Charsets.UTF_8)), artist)
                            }
                            else -> throw java.io.IOException("Signature service unavailable")
                        }
                    } finally { connection.disconnect() }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { lifetime = 60_000L; null }
            if (result != null) lifetime = 12 * 60 * 60_000L
            if (cache.size >= 128) cache.remove(cache.keys.first())
            cache[key] = Entry(result, System.currentTimeMillis() + lifetime)
            result.takeIf { AppSettings.artistSignatures.value }
        }
    }

    /** Strict broker schema: branded logos are not labelled as public-domain handwriting. */
    internal fun parse(root: JSONObject, artist: String): ArtistSignature? {
        if (name(root.optString("artist")) != name(artist)) return null
        val mbid = root.optString("mbid").lowercase(Locale.ROOT)
        if (!Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}").matches(mbid)) return null
        val logo = root.optJSONObject("logo") ?: return null
        if (logo.optString("kind") != "logo" || logo.optString("provider") != "fanart.tv" || logo.optString("format") != "png") return null
        val uri = runCatching { URI(logo.optString("url")) }.getOrNull() ?: return null
        if (uri.scheme != "https" || uri.host != "assets.fanart.tv" || uri.rawUserInfo != null ||
            uri.port !in setOf(-1, 443) || uri.rawQuery != null || uri.rawFragment != null ||
            !uri.path.startsWith("/fanart/") || !uri.path.endsWith(".png")) return null
        val source = "https://fanart.tv/artist/$mbid/"
        if (logo.optString("source") != source) return null
        return ArtistSignature(uri.toASCIIString(), "png", source, "fanart.tv", monochrome = false)
    }
}

/** Persisted form of [ArtistArtwork]; URLs are re-validated by the broker schema. */
internal object ArtworkCodec {
    fun encode(art: ArtistArtwork): JSONObject = JSONObject().apply {
        put("photo", art.photo ?: "")
        put("background", art.background ?: "")
        art.signature?.let { put("signature", sig(it)) }
        art.logo?.let { put("logo", sig(it)) }
    }

    fun decode(value: JSONObject?): ArtistArtwork {
        value ?: return ArtistArtwork()
        fun https(key: String) = value.optString(key).takeIf { it.startsWith("https://") }
        return ArtistArtwork(
            photo = https("photo"),
            background = https("background"),
            signature = read(value.optJSONObject("signature")),
            logo = read(value.optJSONObject("logo"))
        )
    }

    private fun sig(value: ArtistSignature): JSONObject = JSONObject().apply {
        put("url", value.url); put("format", value.format); put("source", value.source)
        put("attribution", value.attribution); put("monochrome", value.monochrome)
    }

    private fun read(value: JSONObject?): ArtistSignature? {
        value ?: return null
        val url = value.optString("url")
        if (!url.startsWith("https://")) return null
        return ArtistSignature(url, value.optString("format"), value.optString("source"),
            value.optString("attribution"), value.optBoolean("monochrome", true))
    }
}

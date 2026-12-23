package com.ketvoice.app.data

import android.content.Context
import androidx.compose.runtime.snapshotFlow
import com.google.gson.Gson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.net.URLEncoder
import kotlin.random.Random

data class HomeShelf(val title: String, val subtitle: String, val tracks: List<Track>)

object HomeFeed {
    private val _shelves = MutableStateFlow<List<HomeShelf>>(emptyList())
    val shelves: StateFlow<List<HomeShelf>> = _shelves
    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading
    private val _albums = MutableStateFlow<List<Album>>(emptyList())
    val albums: StateFlow<List<Album>> = _albums
    private var started = false
    private var personal = false
    private var localShelves: List<HomeShelf> = emptyList()
    private val _origin = MutableStateFlow("Sélections locales")
    val origin: StateFlow<String> = _origin
    @Volatile private var prefs: android.content.SharedPreferences? = null
    private const val PREFS = "home-feed-v1"
    private const val YOUTUBE_KEY = "youtube-home"

    fun refreshYouTube() {
        scope.launch {
            if (!AppSettings.personalizedYouTubeHome.value) return@launch
            val data = YouTubeCatalog.personalHome()
            if (data.isNotEmpty() && YouTubeMusicSession.profile.value.connected) {
                showYouTube(data)
                // 8.1: the next start shows this home at once from the disk, then asks YouTube Music again.
                prefs?.edit()?.putString(YOUTUBE_KEY, Gson().toJson(data))?.apply()
                ArtworkRepo.enrich(data.flatMap { it.tracks })
            }
        }
    }

    private fun showYouTube(data: List<HomeShelf>) {
        _shelves.value = data
        personal = true
        _origin.value = "Accueil YouTube Music personnel"
    }

    /** Back to Ketvoice's own shelves; [forget] (sign-out, the setting turned off) also removes the saved YouTube home. */
    fun clearPersonalized(forget: Boolean = true) {
        personal = false; _shelves.value = localShelves; _origin.value = "Sélections locales"
        if (forget) prefs?.edit()?.remove(YOUTUBE_KEY)?.apply()
    }

    /**
     * 8.1: the YouTube Music home of the last start, shown at once while the remembered session is confirmed again.
     * If YouTube does not confirm it within a while, Ketvoice's own shelves come back (the saved copy stays for later).
     */
    private fun showSavedYouTube(home: List<HomeShelf>) {
        if (!AppSettings.personalizedYouTubeHome.value || !YouTubeMusicSession.remembered()) return
        val saved = home.filter { it.tracks.isNotEmpty() }
        if (saved.isEmpty()) return
        showYouTube(saved)
        scope.launch {
            val confirmed = kotlinx.coroutines.withTimeoutOrNull(20_000) { YouTubeMusicSession.profile.first { it.connected } } != null
            if (!confirmed && personal && _shelves.value === saved) clearPersonalized(forget = false)
        }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val random = Random(System.nanoTime())

    fun pick(pool: List<Track>, previous: Set<String>, limit: Int, random: Random): List<Track> {
        val unique = pool.distinctBy { it.id }
        return (unique.filterNot { it.id in previous }.shuffled(random) +
            unique.filter { it.id in previous }.shuffled(random)).take(limit)
    }

    internal fun personalizedPick(pool: List<Track>, previous: Set<String>, recent: List<Track>,
                                  favorites: List<Track>, limit: Int, random: Random): List<Track> {
        fun recording(track: Track) = "${track.title.trim().lowercase()}|${track.artist.trim().lowercase()}"
        val recentRecordings = recent.map(::recording).toSet()
        val artists = (favorites + recent).map { it.artist.substringBefore(',').trim().lowercase() }
            .filter { it.isNotBlank() }.toSet()
        return pool.distinctBy { it.id }.shuffled(random)
            .sortedWith(compareBy<Track> { if (it.id in previous || recording(it) in recentRecordings) 1 else 0 }
                .thenBy { if (it.artist.substringBefore(',').trim().lowercase() in artists) 0 else 1 })
            .take(limit)
    }

    /** What the last start saved: its titles, and the personal YouTube home. */
    private class Saved(val pool: List<Track>, val youtube: List<HomeShelf>)
    private var saved: Saved? = null

    /** The saved Home, read once: beside the main thread as the app starts (StartWarmup, 9.2), or by the first that asks. */
    @Synchronized private fun saved(prefs: android.content.SharedPreferences): Saved = saved ?: Saved(
        runCatching { Gson().fromJson(prefs.getString("pool", "[]"), Array<Track>::class.java).toList() }.getOrDefault(emptyList()),
        runCatching { Gson().fromJson(prefs.getString(YOUTUBE_KEY, null) ?: "[]", Array<HomeShelf>::class.java).toList() }.getOrDefault(emptyList())
    ).also { saved = it }

    internal fun warm(context: Context) { if (!started) saved(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)) }

    fun start(context: Context) {
        if (started) return
        started = true
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        this.prefs = prefs
        val gson = Gson()
        val previous = prefs.getStringSet("previous", emptySet()).orEmpty().toSet()
        val poolLock = Any()
        var latestPool = emptyList<Track>()
        var latestDiscoveries = emptyList<Track>()
        fun shelves(pool: List<Track>, discoveries: List<Track>, recent: List<Track>): List<HomeShelf> {
            val favorites = ListeningHistory.knownTracks.value.filter { it.id in AppSettings.favoriteIds.value }
            val forYou = personalizedPick(pool, previous, recent, favorites, 12, random)
            val discovered = personalizedPick(discoveries, previous + forYou.map { it.id }, recent, emptyList(), 12, random)
            return listOf(
                HomeShelf("Fait pour vous", if (recent.isEmpty() && favorites.isEmpty()) "Une sélection pour commencer"
                    else "Basé sur vos favoris et écoutes", forYou),
                HomeShelf("À découvrir", "Changez d'horizon", discovered),
                HomeShelf("À écouter aujourd'hui", "Votre sélection du jour", personalizedPick(pool + discoveries,
                    previous + forYou.map { it.id } + discovered.map { it.id }, recent, favorites, 12, random))
            )
        }
        fun updateLocal(pool: List<Track>, discoveries: List<Track>, recent: List<Track>) = synchronized(poolLock) {
            latestPool = pool
            latestDiscoveries = discoveries
            localShelves = shelves(pool, discoveries, recent)
            if (!personal) _shelves.value = localShelves
            localShelves
        }
        val stored = saved(prefs)
        val cached = stored.pool
        if (cached.isNotEmpty()) {
            updateLocal(cached, cached, ListeningHistory.tracks.value)
            _albums.value = cached.filter { !it.albumId.isNullOrBlank() && it.albumId!!.all(Char::isDigit) }
                .distinctBy { it.albumId }.shuffled(random).take(12).map {
                    Album(it.albumId!!, it.album, it.artist, "Sortie du catalogue", it.coverUrl)
                }
        }
        showSavedYouTube(stored.youtube)
        synchronized(this) { saved = null }
        // 8.1: the personal YouTube home is asked beside the catalogue, no longer after it.
        refreshYouTube()
        scope.launch {
            combine(ListeningHistory.tracks, snapshotFlow { AppSettings.favoriteIds.value }) { history, _ -> history }
                .drop(1).collect { history ->
                synchronized(poolLock) {
                    if (latestPool.isNotEmpty()) updateLocal(latestPool, latestDiscoveries, history)
                }
            }
        }
        _loading.value = true
        scope.launch {
            try {
                val defaults = listOf("Werenoi", "Juice WRLD", "PNL", "Damso", "Gazo", "Tiakola", "Orelsan",
                    "The Weeknd", "Aya Nakamura", "SZA", "Billie Eilish", "Travis Scott", "Ninho", "SCH", "Dua Lipa", "Kendrick Lamar")
                val recent = ListeningHistory.tracks.value
                val favorites = ListeningHistory.knownTracks.value.filter { it.id in AppSettings.favoriteIds.value }
                val artists = (favorites + recent).map { it.artist.substringBefore(',').trim() }.distinct().take(3)
                    .ifEmpty { defaults.shuffled(random).take(3) }
                val fetched = coroutineScope {
                    val personalized = async { coroutineScope {
                        artists.map { artist -> async { byArtist(artist) } }.flatMap { it.await() }
                    } }
                    val fresh = async { search(defaults.filterNot { it in artists }.random(random)) }
                    personalized.await() to fresh.await()
                }
                val pool = fetched.first.ifEmpty { cached }
                val discover = fetched.second.ifEmpty { pool }
                if (pool.isNotEmpty()) {
                    _albums.value = (pool + discover).filter { !it.albumId.isNullOrBlank() && it.albumId!!.all(Char::isDigit) }
                        .distinctBy { it.albumId }.shuffled(random).take(12).map {
                            Album(it.albumId!!, it.album, it.artist, "Sortie du catalogue", it.coverUrl)
                        }
                    val result = updateLocal(pool, discover, ListeningHistory.tracks.value)
                    prefs.edit().putString("pool", gson.toJson((pool + discover).distinctBy { it.id }))
                        .putStringSet("previous", result.flatMap { it.tracks.take(4) }.map { it.id }.toSet()).apply()
                    ArtworkRepo.enrich(result.flatMap { it.tracks })
                }
            } catch (_: Exception) {

            } finally {
                _loading.value = false
                // A session confirmed meanwhile already asked for its home (YouTubeMusicSession); one more try otherwise.
                if (!personal) refreshYouTube()
            }
        }
    }

    /**
     * The titles of [artist] in the catalogue. 9.2: the catalogue no longer understands `artist:"…"` (it searches those very
     * words: a mix « for you » of strangers, or one title): the name itself is asked, and only titles of that artist are
     * kept while there are enough of them.
     */
    private fun byArtist(artist: String): List<Track> {
        val found = search(artist)
        val key = MediaOverrides.normalize(artist)
        val own = found.filter { MediaOverrides.normalize(it.artist).let { name -> name == key || name.startsWith("$key ") } }
        return own.ifEmpty { found }
    }

    private fun search(query: String): List<Track> =
        runCatching { CatalogRepo.parseTracks(CatalogRepo.get("search?q=${URLEncoder.encode(query, "UTF-8")}&limit=35")?.optJSONArray("data")) }.getOrDefault(emptyList())
}

package com.ketvoice.app.data

import android.content.Context
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** 9.3: a page seen before is shown at once, then as it is now; failures and empty answers are never kept; the folder stays small. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SavedAnswersHostTest {
    private val dir = File.createTempFile("answers", "").apply { delete(); mkdirs() }
    private fun page(n: Int, title: String = "Album") = CatalogPage(title, "Artiste", "https://covers.invalid/1.jpg",
        (1..n).map { Track("um:$it", "Titre $it", "Artiste", title, durationMs = 200_000, addon = "um", addonId = "$it") }, "2026-01-01")
    @Before fun start() = SavedAnswers.useFolder(dir)
    @After fun end() { SavedAnswers.useFolder(null); dir.deleteRecursively() }
    private fun ms(from: Long) = (System.nanoTime() - from) / 1_000_000

    /** One opening of an album page: when it was first shown, and all it showed. */
    private fun open(key: String, takes: Long, answer: CatalogPage?): Pair<Long, List<CatalogPage>> = runBlocking {
        val started = System.nanoTime(); var first = -1L; val shown = ArrayList<CatalogPage>()
        SavedAnswers.latest<CatalogPage>(key, { it.tracks.isNotEmpty() }, ask = { delay(takes); answer }, show = { if (first < 0) first = ms(started); shown += it })
        first to shown
    }

    @Test fun aPageOpenedAgainShowsAtOnceAndFollowsTheCatalogue() {
        val (cold, _) = open("page:album:1", 400, page(14))
        val (again, same) = open("page:album:1", 400, page(14))
        println("perf93 album page after a new start: $cold ms the first time, $again ms the next one")
        assertTrue(cold >= 400); assertTrue("$again ms", again < 200)
        assertEquals("the same answer shows nothing twice", 1, same.size)
        val (_, changed) = open("page:album:1", 50, page(15))
        assertEquals(listOf(14, 15), changed.map { it.tracks.size })
        assertEquals(15, open("page:album:1", 50, null).second.single().tracks.size)
    }

    @Test fun failuresAndEmptyAnswersAreNeverKept() {
        assertEquals(emptyList<CatalogPage>(), open("page:album:2", 0, null).second)
        assertEquals(emptyList<CatalogPage>(), open("page:album:2", 0, page(0)).second)
        assertEquals(0, dir.listFiles()!!.size)
        open("page:album:2", 0, page(3)); open("page:album:2", 0, page(0))
        assertEquals("the page known stays", 3, open("page:album:2", 0, null).second.single().tracks.size)
        File(dir, dir.list()!!.single()).writeText("{broken")
        assertEquals("a damaged file is no answer", emptyList<CatalogPage>(), open("page:album:2", 0, null).second)
    }

    @Test fun aMonthOldPageIsForgottenAndTheFolderStaysBounded() {
        SavedAnswers.write("old", page(1))
        assertNull(SavedAnswers.read<CatalogPage>("old", CatalogPage::class.java, System.currentTimeMillis() + SavedAnswers.KEEP_MS + 1_000))
        repeat(SavedAnswers.MAX_FILES + 40) { SavedAnswers.write("p$it", page(1)) }
        val files = dir.listFiles()!!
        assertTrue("${files.size} files", files.size <= SavedAnswers.MAX_FILES + 16)
        assertTrue(files.none { it.name.endsWith(".part") })
    }

    @Test fun aSearchIsKeptWithoutTheAddressesOfSounds() = runBlocking {
        val plain = page(4).tracks
        SavedSearch.write(" Damso ", SavedSearch(plain + Track("cs:1", "Source", "Artiste", "A", streamUrl = "https://mine.invalid/x?token=1"),
            listOf(MusicArtist("UC1", "Damso", null)), listOf(CatalogAlbum("1", "Ipséité", "Damso", null))))
        val saved = SavedSearch.read("damso")!!
        assertEquals(plain, saved.tracks); assertEquals("Damso", saved.artists.single().name); assertEquals("Ipséité", saved.albums.single().title)
        assertFalse(dir.listFiles()!!.any { "token" in it.readText() })
        assertTrue("one service of three answered", SavedSearch.poorer(plain.take(1), saved)); assertFalse(SavedSearch.poorer(plain.take(3), saved))
        assertNull(SavedSearch.read("autre"))
    }

    @Test fun anArtistSeenLastWeekShowsWhileTheirPageIsAskedAgain() = runBlocking<Unit> {
        val app = org.robolectric.RuntimeEnvironment.getApplication() as Context
        val file = File(app.filesDir, "artist-cache-v1.json")
        fun reopen() { ArtistCache::class.java.getDeclaredField("loaded").apply { isAccessible = true }.setBoolean(ArtistCache, false)
            ArtistCache::class.java.getDeclaredField("file").apply { isAccessible = true }.set(ArtistCache, null); ArtistCache.init(app) }
        ArtistCache.clear(); reopen()
        val artist = ArtistPage(MusicArtist("UC1", "Damso", null), "", page(5).tracks, emptyList(), emptyList(), "", 1f)
        ArtistCache.put("UC1", "Damso", artist)
        val week = org.json.JSONObject(file.readText()).apply { keys().forEach { getJSONObject(it).put("expires", System.currentTimeMillis() - 7L * 86_400_000) } }
        file.writeText(week.toString()); reopen()
        ArtistCache::class.java.getDeclaredField("memory").apply { isAccessible = true }.get(ArtistCache).let { (it as MutableMap<*, *>).clear() }
        assertEquals(5, ArtistCache.last("UC1", "Damso")!!.tracks.size)
        assertNull("not the page of today", ArtistCache.get("UC1", "Damso"))
        ArtistCache.clear()
    }
}

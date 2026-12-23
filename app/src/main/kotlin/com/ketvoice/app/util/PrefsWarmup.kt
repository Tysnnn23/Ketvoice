package com.ketvoice.app.util

import android.content.Context

/**
 * Faster start (6.2.2): Android reads each settings file the first time it is asked for and the main thread waits
 * for it. The files the first screen reads are loaded here, on a thread of their own, while the main thread builds the
 * screen; when it asks, they are already in memory. Nothing is written and no file is created.
 */
object PrefsWarmup {
    /** The files the first screen and the playback service read, most needed first. */
    val NAMES = listOf(
        "ketvoice_settings", "ketvoice-account", "ketvoice-account-sync", "home-feed-v1", "home-learning",
        "listening-history", "for-you", "artist-prefs", "ketvoice_custom_sources",
        "custom-lyrics", "ketvoice_overrides", "ketvoice_canvas", "ketvoice_art", "ketvoice-editions",
        "playback-revival", "background-playback", "ketmix-points-v1", "ketvoice-smartlib", "ketvoice_updates",
        // 9.2: the others the main thread asks for before the first frame (StartupWorkHostTest checks the list).
        "ketvoice_source_priority", "ketvoice_provider_config", "search-history-real", "ketvoice_matches", "lyrics-offsets-v1",
        "smart-offline", "offline-capsule", "ketvoice_listener_tracker", "ketvoice-device", "playlist-updates", "private-sessions",
    )

    fun start(context: Context) {
        val app = context.applicationContext
        Thread({ load(app, NAMES) }, "ketvoice-prefs-warmup").apply {
            isDaemon = true; priority = Thread.NORM_PRIORITY - 1
        }.start()
    }

    /** Loads each file in turn; one that fails to load never stops the others. Returns how many were loaded. */
    internal fun load(context: Context, names: List<String>): Int =
        names.count { runCatching { context.getSharedPreferences(it, Context.MODE_PRIVATE).all; true }.getOrDefault(false) }
}

/**
 * 9.2 (owner: « Améliore la rapidité de chargement »): what the first screen reads of the listener's library — the history,
 * the playlists, the saved Home, the covers, the owner's visuals, the remembered sessions — is read and decoded on three
 * threads from the first moment of the process, while the main thread opens the activity. Each store keeps its rule:
 * once its init() returned, everything is there; init() waits for a reading under way, or does it itself.
 */
object StartWarmup {
    fun start(context: Context) {
        val app = context.applicationContext
        launch("ketvoice-library-warmup", { com.ketvoice.app.data.ListeningHistory.init(app) }, { com.ketvoice.app.data.PlaylistStore.init(app) },
            { com.ketvoice.app.data.HomeFeed.warm(app) })
        // The models' files, the separations' folder, and the class behind them; the catalogue's rules (a file of the APK).
        models = launch("ketvoice-models-warmup", { com.ketvoice.app.stems.StemModel.init(app) }, { com.ketvoice.app.stems.VoiceSeparation.init(app) },
            { com.ketvoice.app.data.ProviderConfig.init(app) })
        launch("ketvoice-covers-warmup", { com.ketvoice.app.data.SecureSessionStore.warm(app) }, { com.ketvoice.app.data.MediaOverrides.warm(app) },
            { com.ketvoice.app.data.ArtworkRepo.init(app) }, { com.ketvoice.app.data.CanvasRepo.init(app) },
            { com.ketvoice.app.data.ArtistSignatures.init(app) }, { com.ketvoice.app.player.AudioCache.init(app) },
            { com.ketvoice.app.data.NetWatch.start(app) })
    }

    @Volatile private var models: Thread? = null
    /** For the playback service, which may be the first thing this process opens: Ketmix finds its models there. */
    fun awaitModels() { runCatching { models?.join(3_000) }; models = null }

    private fun launch(name: String, vararg work: () -> Unit) = Thread({ work.forEach { runCatching(it) } }, name)
        .apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1; start() }
}

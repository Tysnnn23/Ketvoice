package com.ketvoice.app.data

import android.content.Context
import android.content.SharedPreferences

object SettingsStore {

    private const val NAME = "ketvoice_settings"
    private var prefs: SharedPreferences? = null

    /**
     * The glass intensity (7.5). A listener of 6.0 to 7.4 keeps the stepped transparency and the Clair / Teinté
     * choice they had, and one of 5.x their continuous tint. Wrong preference types never crash loading.
     */
    internal fun glassIntensity(p: SharedPreferences): Float {
        val glass = com.ketvoice.app.glass.GlassClarity
        if (p.contains("glassIntensity")) return glass.fromStored(
            runCatching { p.getFloat("glassIntensity", glass.DEFAULT) }.getOrDefault(glass.DEFAULT))
        val tinted = runCatching { p.getBoolean("glassTinted", false) }.getOrDefault(false)
        if (p.contains("glassTintLevel") || tinted) return glass.fromLevel(
            runCatching { p.getInt("glassTintLevel", 2) }.getOrDefault(2), tinted)
        return glass.fromLegacyTint(runCatching { p.getFloat("glassTint", 0f) }.getOrDefault(0f))
    }

    /** Whether this process read the settings already. */
    val loaded: Boolean get() = prefs != null

    fun load(context: Context) {
        val p = context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)
        prefs = p
        // A new install is told apart from an update before anything is written (6.2, the first-launch welcome).
        runCatching { FirstRun.init(context, p) }
        val s = AppSettings
        DesignChoices.all.forEach { DesignChoices.set(it.code, p.getBoolean("design212_${it.code}", true)) }

        s.themeMode.value = p.getInt("themeMode", s.themeMode.value)
        s.accentArgb.value = p.getLong("accentArgb", s.accentArgb.value)
        s.syncYouTubeHistory.value = p.getBoolean("syncYouTubeHistory", true)
        s.personalizedYouTubeHome.value = p.getBoolean("personalizedYouTubeHome", true)
        s.reduceAnimations.value = p.getBoolean("reduceAnimations", s.reduceAnimations.value)
        s.reduceDynamicBlur.value = p.getBoolean("reduceDynamicBlur", s.reduceDynamicBlur.value)
        s.liquidGlass.value = p.getBoolean("liquidGlass", s.liquidGlass.value)
        s.fullArtwork.value = p.getBoolean("fullArtwork", s.fullArtwork.value)
        s.classicGradient.value = p.getBoolean("classicGradient", s.classicGradient.value)
        s.animatedArtwork.value = p.getBoolean("animatedArtwork", s.animatedArtwork.value)
        s.albumHeroCanvas.value = p.getBoolean("albumHeroCanvas", true)
        s.albumHeader.value = com.ketvoice.app.ui.sub.AlbumHeader.normalize(runCatching { p.getInt("albumHeader", 0) }.getOrDefault(0))
        s.glassStyle.value = p.getInt("glassStyle", 0).coerceIn(0, com.ketvoice.app.glass.GlassStyles.MAX)
        s.glassIntensity.value = glassIntensity(p)
        s.glassLook.value = runCatching { p.getInt("glassLook", 0) }.getOrDefault(0).coerceIn(0, com.ketvoice.app.glass.GlassLook.MAX)
        s.trueBlack.value = p.getBoolean("trueBlack", false)
        s.glassTilt.value = p.getBoolean("glassTilt", false)
        s.downloadsWifiOnly.value = p.getBoolean("downloadsWifiOnly", false)
        s.playlistUpdates.value = runCatching { p.getBoolean("playlistUpdates", true) }.getOrDefault(true)
        s.panoramicCanvas.value = p.getBoolean("panoramicCanvas", false)
        s.sonicCanvas.value = p.getBoolean("sonicCanvas", false)
        s.albumColors.value = p.getBoolean("albumColors", true)
        s.artworkDepth.value = p.getBoolean("artworkDepth", true)
        s.livingArtwork.value = p.getBoolean("livingArtwork", true)
        s.coverAccent.value = p.getBoolean("coverAccent", false)
        s.volumeLeveling.value = p.getBoolean("volumeLeveling", false)
        s.coverBackground.value = p.getBoolean("coverBackground", false)
        s.ketmixStems.value = p.getBoolean("ketmixStems", false)
        s.ketmixStemsCharging.value = p.getBoolean("ketmixStemsCharging", false)
        s.ketmixStemsQuality.value = p.getInt("ketmixStemsQuality", com.ketvoice.app.LiteTuning.defaultStemsQuality()).coerceIn(0, 2)
        s.voiceLevel.value = p.getInt("voiceLevel", 100).coerceIn(0, 100)
        com.ketvoice.app.stems.VoiceLevel.level = s.voiceLevel.value / 100f
        s.ketmixSmartQueue.value = p.getBoolean("ketmixSmartQueue", true)
        s.ketmixOnSkip.value = p.getBoolean("ketmixOnSkip", true)
        s.ketmixBeatModel.value = p.getBoolean("ketmixBeatModel", true)
        s.ketmixLibrary.value = p.getBoolean("ketmixLibrary", true)
        s.autoResume.value = p.getBoolean("autoResume", true)
        s.lyricVideoSound.value = p.getBoolean("lyricVideoSound", true)
        s.wrappedSound.value = runCatching { p.getBoolean("wrappedSound", true) }.getOrDefault(true)
        s.lockscreenLyrics.value = p.getBoolean("lockscreenLyrics", true)
        s.lyricsBlur.value = p.getBoolean("lyricsBlur", true)
        s.standbyMode.value = runCatching { p.getBoolean("standbyMode", false) }.getOrDefault(false)
        s.autoOfflineFavorites.value = p.getBoolean("autoOfflineFavorites", true)
        s.smartOffline.value = p.getBoolean("smartOffline", false)
        s.smartOfflineGb.value = SmartOfflinePlan.clampGb(p.getInt("smartOfflineGb", SmartOfflinePlan.DEFAULT_GB))
        s.smartOfflinePercent.value = SmartOfflinePlan.clampPercent(p.getInt("smartOfflinePercent", SmartOfflinePlan.DEFAULT_PERCENT))
        s.smartOfflineCharging.value = p.getBoolean("smartOfflineCharging", true)
        s.canvasWithMobileData.value = p.getBoolean("canvasWithMobileData", s.canvasWithMobileData.value)
        s.releaseAlerts.value = p.getBoolean("releaseAlerts", s.releaseAlerts.value)
        s.canvasCacheMb.value = com.ketvoice.app.data.CanvasCachePlan.clampMb(p.getInt("canvasCacheMb", 512))
        s.canvasPreloadWifi.value = p.getBoolean("canvasPreloadWifi", true)
        // The old unused flag was saved as true without any consent screen.
        // A new key makes the network-backed feature genuinely opt-in.
        s.artistSignatures.value = p.getBoolean("artistSignaturesOptIn", false)
        s.artistPhotos.value = p.getBoolean("artistPhotos", true)
        s.highRefreshRate.value = p.getBoolean("highRefreshRate", false)
        s.syncedLyrics.value = p.getBoolean("syncedLyrics", s.syncedLyrics.value)
        // "automix" was the switch of the AutoMix retired in 3.10: it stays retired and never turns this one on.
        s.automix.value = p.getBoolean("automixOn", s.automix.value)
        s.automixIntensity.value = p.getInt("automixIntensity", s.automixIntensity.value).coerceIn(0, 2)
        s.automixAlbums.value = p.getBoolean("automixAlbums", true)
        s.ketmixAnalysis.value = p.getInt("ketmixAnalysis", s.ketmixAnalysis.value).coerceIn(0, 2)
        s.ketmixLoops.value = p.getBoolean("ketmixLoops", true)
        s.smartShuffle.value = p.getBoolean("smartShuffle", true)
        s.ketmixStyle.value = p.getInt("ketmixStyle", 0).coerceIn(0, 9)
        s.ketmixHaptics.value = p.getBoolean("ketmixHaptics", false)
        s.ketmixLearns.value = p.getBoolean("ketmixLearns", false)
        s.ketmixTaste.value = runCatching { p.getString("ketmixTaste", "") }.getOrNull().orEmpty()
        s.lyricsSource.value = p.getString("lyricsSource", s.lyricsSource.value) ?: "auto"
        if (s.lyricsSource.value !in MusicApi.lyricSources + listOf("auto", "off")) {
            s.lyricsSource.value = "auto"
        }
        s.lyricsOrder.value = runCatching { p.getString("lyricsOrder", "") }.getOrNull().orEmpty().let { if (LyricsOrder.valid(it)) LyricsOrder.encode(LyricsOrder.parse(it)) else "" }
        s.favoriteIds.value = p.getStringSet("favoriteIds", emptySet())?.toSet() ?: emptySet()
        s.translateLanguage.value = p.getString("translateLanguage", s.translateLanguage.value) ?: "Français"
        s.lyricsRomanization.value = p.getBoolean("lyricsRomanization", false)
        s.betterLyricsKey.value = p.getString("betterLyricsKey", "").orEmpty()
        s.lyricaUrl.value = p.getString("lyricaUrl", "").orEmpty()
        s.translationSource.value = p.getString("translationSource", "en").orEmpty()

        s.wifiQuality.value = p.getString("wifiQuality", s.wifiQuality.value) ?: "Sans perte"
        s.mobileQuality.value = p.getString("mobileQuality", s.mobileQuality.value) ?: "Élevé"
        s.skipSilence.value = p.getBoolean("skipSilence", s.skipSilence.value)
        s.firstLaunchAt.value = p.getLong("firstLaunchAt", 0L)
        if (s.firstLaunchAt.value <= 0L) {
            s.firstLaunchAt.value = System.currentTimeMillis()
            p.edit().putLong("firstLaunchAt", s.firstLaunchAt.value).apply()
        }
        s.equalizerEnabled.value = p.getBoolean("equalizerEnabled", false)
        s.reverbAmount.value = p.getInt("reverbAmount", 0).coerceIn(0, 100)
        s.reverbSize.value = p.getInt("reverbSize", 50).coerceIn(0, 100)
        s.reverbDamping.value = p.getInt("reverbDamping", 35).coerceIn(0, 100)
        com.ketvoice.app.player.ReverbControl.amount = s.reverbAmount.value / 100f
        com.ketvoice.app.player.ReverbControl.size = s.reverbSize.value / 100f
        com.ketvoice.app.player.ReverbControl.damping = s.reverbDamping.value / 100f
        s.progressiveQuality.value = p.getBoolean("progressiveQuality", true)
        s.discordPresence.value = p.getBoolean("discordPresence", false)
        s.shareNowPlaying.value = p.getBoolean("shareNowPlaying", false)
        s.haptics.value = p.getBoolean("haptics", true)
        s.meshBackground.value = p.getBoolean("meshBackground", true)
        s.coverTintedGlass.value = p.getBoolean("coverTintedGlass", true)
        s.equalizerGains.value = com.ketvoice.app.player.EqualizerProfile.normalize(
            p.getString("equalizerGains", "").orEmpty().split(',').mapNotNull { it.toIntOrNull() })
        loadHeadphoneEq(p)
        s.wifiHandoffEnabled.value = p.getBoolean("wifiHandoffEnabled", false)
        s.lyricsMode.value = p.getInt("lyricsMode", s.lyricsMode.value)
        s.downloadQualityMode.value = p.getInt("downloadQualityMode", s.downloadQualityMode.value)

        s.highPerformanceMode.value = p.getBoolean("highPerformanceMode", s.highPerformanceMode.value)
        s.autoEconomy.value = p.getBoolean("autoEconomy", true)
        s.diagnostics.value = p.getBoolean("diagnostics", false)
        s.lyricsTextSize.value = p.getInt("lyricsTextSize", p.getInt("questLyricsSize", 0)).coerceIn(0, 2)
        s.questKeepAwake.value = p.getBoolean("questKeepAwake", true)
        s.localMusicFolder.value = p.getString("localMusicFolder", s.localMusicFolder.value)
        s.filterNonAudio.value = p.getBoolean("filterNonAudio", s.filterNonAudio.value)
        s.localMusicEnrich.value = p.getBoolean("localMusicEnrich", s.localMusicEnrich.value)
        s.cacheBytes.value = p.getLong("cacheBytes", s.cacheBytes.value)
            .coerceIn(500_000_000L, 10_000_000_000L)

        if (!p.getBoolean("cacheMigrated10g", false)) {
            s.cacheBytes.value = 10_000_000_000L
            p.edit().putBoolean("cacheMigrated10g", true).apply()
        }
        s.cacheBytes.value = (kotlin.math.round(s.cacheBytes.value / 500_000_000.0).toLong() * 500_000_000L)
            .coerceIn(500_000_000L, 10_000_000_000L)

        p.edit()
            .remove("artistSignatures")
            .remove("automix")
            .remove("automixAutoFade")
            .remove("automixFadeSeconds")
            .remove("automixPerformance")
            .remove("spDc")
            .remove("canvasUrl")
            .remove("addonLastBabe")
            .remove("addonLosslessBridge")
            .remove("addonUltraMax")
            .apply()

        // Retired analysis cache only; never touch downloaded music or artwork.
        val retiredAnalysis = java.io.File(context.filesDir, "automix")
        if (retiredAnalysis.exists()) runCatching { retiredAnalysis.deleteRecursively() }

        s.playNextOnSwipe.value = p.getBoolean("playNextOnSwipe", s.playNextOnSwipe.value)
        s.noRepeatSuggestions.value = p.getBoolean("noRepeatSuggestions", s.noRepeatSuggestions.value)
        s.stopOnSwipeFromRecents.value = p.getBoolean("stopOnSwipeFromRecents", s.stopOnSwipeFromRecents.value)
        s.hideVolumeBar.value = p.getBoolean("hideVolumeBar", s.hideVolumeBar.value)
        s.hideStatusBarInPlayer.value = p.getBoolean("hideStatusBarInPlayer", s.hideStatusBarInPlayer.value)
        s.showQueueHistory.value = p.getBoolean("showQueueHistory", s.showQueueHistory.value)
        s.hideTitleStatus.value = p.getBoolean("hideTitleStatus", s.hideTitleStatus.value)
        s.languageChosen.value = p.getBoolean("languageChosen", false)
        s.language.value = if (s.languageChosen.value)
            p.getString("language", AppLocales.systemLanguage().label) ?: AppLocales.systemLanguage().label
        else AppLocales.systemLanguage().label
        s.lastfmGenres.value = p.getBoolean("lastfmGenres", s.lastfmGenres.value)
        s.smartAudioAlignment.value = p.getBoolean("smartAudioAlignment", s.smartAudioAlignment.value)
        s.techStats.value = p.getBoolean("techStats", s.techStats.value)
        s.bitPerfect.value = p.getBoolean("bitPerfect", false)
        // 7.6: the GTA VI icon is the default; the old default stored before 7.6 moves to it once (LauncherIcons.loaded).
        // `viceCityTheme` (the 6.1 edition's theme) is retired: never read, written or backed up.
        s.appIconVariant.value = com.ketvoice.app.util.LauncherIcons.loaded(
            if (p.contains("appIconVariant")) runCatching { p.getInt("appIconVariant", -1) }.getOrDefault(-1) else null,
            p.getBoolean(com.ketvoice.app.util.LauncherIcons.MIGRATED_KEY, false))
        s.seasonTheme.value = runCatching { p.getString("seasonTheme", "") }.getOrNull().orEmpty()
        loadPersonalization(p)
        // 9.0 « Disposition »: tabs, Home, player, library, menu and swipes (empty or missing: today's layout).
        LayoutSettings.load(p)
        // A season is over: its theme goes back to the listener's look, silently.
        if (Seasons.expire()) p.edit()
            .putString("seasonTheme", s.seasonTheme.value)
            .apply()
    }

    /** « Égaliseur par casque » (9.0): what is not a readable list is left out, never half read. */
    private fun loadHeadphoneEq(p: android.content.SharedPreferences) {
        val s = AppSettings
        s.headphoneEq.value = p.getBoolean("headphoneEq", true)
        s.headphoneProfiles.value = runCatching { p.getString("headphoneProfiles", "") }.getOrNull().orEmpty()
            .takeIf(com.ketvoice.app.player.HeadphoneProfiles::valid).orEmpty()
        s.headphoneLinks.value = runCatching { p.getString("headphoneLinks", "") }.getOrNull().orEmpty()
            .takeIf(com.ketvoice.app.player.HeadphoneEq::validLinks).orEmpty()
        com.ketvoice.app.player.HeadphoneEq.changed()
    }

    fun save() {
        val p = prefs ?: return
        val s = AppSettings
        p.edit()
            .putInt("themeMode", s.themeMode.value)
            .putLong("accentArgb", s.accentArgb.value)
            .putBoolean("syncYouTubeHistory", s.syncYouTubeHistory.value)
            .putBoolean("personalizedYouTubeHome", s.personalizedYouTubeHome.value)
            .putBoolean("reduceAnimations", s.reduceAnimations.value)
            .putBoolean("reduceDynamicBlur", s.reduceDynamicBlur.value)
            .putBoolean("liquidGlass", s.liquidGlass.value)
            .putBoolean("fullArtwork", s.fullArtwork.value)
            .putBoolean("classicGradient", s.classicGradient.value)
            .putBoolean("animatedArtwork", s.animatedArtwork.value)
            .putBoolean("albumHeroCanvas", s.albumHeroCanvas.value)
            .putInt("albumHeader", com.ketvoice.app.ui.sub.AlbumHeader.normalize(s.albumHeader.value))
            .putInt("glassStyle", s.glassStyle.value)
            .putInt("glassLook", s.glassLook.value.coerceIn(0, com.ketvoice.app.glass.GlassLook.MAX))
            .putFloat("glassIntensity", com.ketvoice.app.glass.GlassClarity.toStored(s.glassIntensity.value))
            // The tint of 5.x, the levels of 6.0 and Teinté of 7.1 have been converted on loading; they are not written again.
            .remove("glassTint").remove("glassTintLevel").remove("glassTinted")
            .putBoolean("trueBlack", s.trueBlack.value)
            .putBoolean("glassTilt", s.glassTilt.value)
            .putBoolean("downloadsWifiOnly", s.downloadsWifiOnly.value)
            .putBoolean("playlistUpdates", s.playlistUpdates.value)
            .putBoolean("panoramicCanvas", s.panoramicCanvas.value)
            .putBoolean("sonicCanvas", s.sonicCanvas.value)
            .putBoolean("albumColors", s.albumColors.value)
            .putBoolean("artworkDepth", s.artworkDepth.value)
            .putBoolean("livingArtwork", s.livingArtwork.value)
            .putBoolean("coverAccent", s.coverAccent.value)
            .putBoolean("volumeLeveling", s.volumeLeveling.value)
            .putBoolean("coverBackground", s.coverBackground.value)
            .putBoolean("ketmixStems", s.ketmixStems.value)
            .putBoolean("ketmixStemsCharging", s.ketmixStemsCharging.value)
            .putInt("ketmixStemsQuality", s.ketmixStemsQuality.value)
            .putInt("voiceLevel", s.voiceLevel.value)
            .putBoolean("ketmixSmartQueue", s.ketmixSmartQueue.value)
            .putBoolean("ketmixOnSkip", s.ketmixOnSkip.value)
            .putBoolean("ketmixBeatModel", s.ketmixBeatModel.value)
            .putBoolean("ketmixLibrary", s.ketmixLibrary.value)
            .putBoolean("autoResume", s.autoResume.value)
            .putBoolean("lyricVideoSound", s.lyricVideoSound.value)
            .putBoolean("wrappedSound", s.wrappedSound.value)
            .putBoolean("lockscreenLyrics", s.lockscreenLyrics.value)
            .putBoolean("lyricsBlur", s.lyricsBlur.value)
            .putBoolean("standbyMode", s.standbyMode.value)
            .putBoolean("autoOfflineFavorites", s.autoOfflineFavorites.value)
            .putBoolean("smartOffline", s.smartOffline.value)
            .putInt("smartOfflineGb", s.smartOfflineGb.value)
            .putInt("smartOfflinePercent", s.smartOfflinePercent.value)
            .putBoolean("smartOfflineCharging", s.smartOfflineCharging.value)
            .putInt("lyricsTextSize", s.lyricsTextSize.value)
            .putBoolean("canvasWithMobileData", s.canvasWithMobileData.value)
            .putBoolean("releaseAlerts", s.releaseAlerts.value)
            .putInt("canvasCacheMb", s.canvasCacheMb.value)
            .putBoolean("canvasPreloadWifi", s.canvasPreloadWifi.value)
            .putBoolean("artistSignaturesOptIn", s.artistSignatures.value)
            .putBoolean("artistPhotos", s.artistPhotos.value)
            .putBoolean("highRefreshRate", s.highRefreshRate.value)
            .putBoolean("syncedLyrics", s.syncedLyrics.value)
            .putBoolean("automixOn", s.automix.value)
            .putInt("automixIntensity", s.automixIntensity.value)
            .putBoolean("automixAlbums", s.automixAlbums.value)
            .putInt("ketmixAnalysis", s.ketmixAnalysis.value)
            .putBoolean("ketmixLoops", s.ketmixLoops.value)
            .putBoolean("smartShuffle", s.smartShuffle.value)
            .putInt("ketmixStyle", s.ketmixStyle.value)
            .putBoolean("ketmixHaptics", s.ketmixHaptics.value)
            .putBoolean("ketmixLearns", s.ketmixLearns.value)
            .putString("ketmixTaste", s.ketmixTaste.value)
            .putString("lyricsSource", s.lyricsSource.value)
            .putString("lyricsOrder", s.lyricsOrder.value)
            .putStringSet("favoriteIds", s.favoriteIds.value)
            .putString("translateLanguage", s.translateLanguage.value)
            .putBoolean("lyricsRomanization", s.lyricsRomanization.value)
            .putString("betterLyricsKey", s.betterLyricsKey.value)
            .putString("lyricaUrl", s.lyricaUrl.value)
            .putString("translationSource", s.translationSource.value)
            .putString("wifiQuality", s.wifiQuality.value)
            .putString("mobileQuality", s.mobileQuality.value)
            .putBoolean("skipSilence", s.skipSilence.value)
            .putLong("firstLaunchAt", s.firstLaunchAt.value)
            .putBoolean("equalizerEnabled", s.equalizerEnabled.value)
            .putInt("reverbAmount", s.reverbAmount.value.coerceIn(0, 100))
            .putInt("reverbSize", s.reverbSize.value.coerceIn(0, 100))
            .putInt("reverbDamping", s.reverbDamping.value.coerceIn(0, 100))
            .putBoolean("progressiveQuality", s.progressiveQuality.value)
            .putBoolean("discordPresence", s.discordPresence.value)
            .putBoolean("shareNowPlaying", s.shareNowPlaying.value)
            .putBoolean("haptics", s.haptics.value)
            .putBoolean("meshBackground", s.meshBackground.value)
            .putBoolean("coverTintedGlass", s.coverTintedGlass.value)
            .putString("equalizerGains", s.equalizerGains.value.joinToString(","))
            .putBoolean("headphoneEq", s.headphoneEq.value)
            .putString("headphoneProfiles", s.headphoneProfiles.value)
            .putString("headphoneLinks", s.headphoneLinks.value)
            .putBoolean("wifiHandoffEnabled", s.wifiHandoffEnabled.value)
            .putInt("lyricsMode", s.lyricsMode.value)
            .putInt("downloadQualityMode", s.downloadQualityMode.value)
            // 8.2: while the automatic economy holds it on, the listener's own choice is what is kept.
            .putBoolean("highPerformanceMode", com.ketvoice.app.util.EconomyMode.stored(s.highPerformanceMode.value))
            .putBoolean("autoEconomy", s.autoEconomy.value)
            .putBoolean("diagnostics", s.diagnostics.value)
            .putInt("questLyricsSize", s.questLyricsSize.value)
            .putBoolean("questKeepAwake", s.questKeepAwake.value)
            .putString("localMusicFolder", s.localMusicFolder.value)
            .putBoolean("filterNonAudio", s.filterNonAudio.value)
            .putBoolean("localMusicEnrich", s.localMusicEnrich.value)
            .putLong("cacheBytes", s.cacheBytes.value)
            .putBoolean("playNextOnSwipe", s.playNextOnSwipe.value)
            .putBoolean("noRepeatSuggestions", s.noRepeatSuggestions.value)
            .putBoolean("stopOnSwipeFromRecents", s.stopOnSwipeFromRecents.value)
            .putBoolean("hideVolumeBar", s.hideVolumeBar.value)
            .putBoolean("hideStatusBarInPlayer", s.hideStatusBarInPlayer.value)
            .putBoolean("showQueueHistory", s.showQueueHistory.value)
            .putBoolean("hideTitleStatus", s.hideTitleStatus.value)
            .putString("language", s.language.value)
            .putBoolean("languageChosen", s.languageChosen.value)
            .putBoolean("lastfmGenres", s.lastfmGenres.value)
            .putBoolean("smartAudioAlignment", s.smartAudioAlignment.value)
            .putBoolean("techStats", s.techStats.value)
            .putBoolean("bitPerfect", s.bitPerfect.value)
            .putInt("appIconVariant", s.appIconVariant.value)
            .putBoolean(com.ketvoice.app.util.LauncherIcons.MIGRATED_KEY, true)
            .putString("seasonTheme", s.seasonTheme.value)
            .also { editor -> DesignChoices.all.forEach { editor.putBoolean("design212_${it.code}", DesignChoices.enabled(it.code)) } }
            .also(::savePersonalization)
            .also(LayoutSettings::save)
            .apply()
    }

    /**
     * « Personnalisation » (2026-11-22): theme colours, font, sizes, corners, density and the lyrics' look. Its own
     * methods keep load/save small for ART's verifier; a wrong type or a value no version writes reads as the default.
     */
    private fun loadPersonalization(p: SharedPreferences) {
        val s = AppSettings
        fun int(key: String, default: Int, range: IntRange) = runCatching { p.getInt(key, default) }.getOrDefault(default).let { if (it in range) it else default }
        fun text(key: String, default: String) = runCatching { p.getString(key, default) }.getOrNull() ?: default
        s.themeColors.value = text("themeColors", "").takeIf(com.ketvoice.app.theme.ThemeCodec::valid) ?: ""
        s.appFont.value = text("appFont", com.ketvoice.app.theme.AppFonts.INTER).takeIf(com.ketvoice.app.theme.AppFonts::valid) ?: com.ketvoice.app.theme.AppFonts.INTER
        s.textScale.value = int("textScale", 100, com.ketvoice.app.theme.AppShape.TEXT_MIN..com.ketvoice.app.theme.AppShape.TEXT_MAX)
        s.cornerScale.value = int("cornerScale", 100, com.ketvoice.app.theme.AppShape.CORNER_MIN..com.ketvoice.app.theme.AppShape.CORNER_MAX)
        s.listDensity.value = int("listDensity", 1, 0..2)
        s.lyricsFont.value = text("lyricsFont", "").takeIf { it.isEmpty() || com.ketvoice.app.theme.AppFonts.valid(it) } ?: ""
        s.lyricsScale.value = int("lyricsScale", 100, com.ketvoice.app.theme.LyricsLook.SIZE_MIN..com.ketvoice.app.theme.LyricsLook.SIZE_MAX)
        s.lyricsAlign.value = int("lyricsAlign", 0, 0..1)
        s.lyricsSung.value = int("lyricsSung", 0, 0..3)
        s.lyricsSungArgb.value = runCatching { p.getLong("lyricsSungArgb", 0xFFFFFFFFL) }.getOrDefault(0xFFFFFFFFL).takeIf { it in 0L..0xFFFFFFFFL } ?: 0xFFFFFFFFL
        s.lyricsBlurLevel.value = int("lyricsBlurLevel", 100, 0..100)
        s.lyricsMotion.value = int("lyricsMotion", 100, 0..100)
    }

    private fun savePersonalization(e: SharedPreferences.Editor) {
        val s = AppSettings
        e.putString("themeColors", s.themeColors.value).putString("appFont", s.appFont.value)
            .putInt("textScale", s.textScale.value).putInt("cornerScale", s.cornerScale.value).putInt("listDensity", s.listDensity.value)
            .putString("lyricsFont", s.lyricsFont.value).putInt("lyricsScale", s.lyricsScale.value).putInt("lyricsAlign", s.lyricsAlign.value)
            .putInt("lyricsSung", s.lyricsSung.value).putLong("lyricsSungArgb", s.lyricsSungArgb.value)
            .putInt("lyricsBlurLevel", s.lyricsBlurLevel.value).putInt("lyricsMotion", s.lyricsMotion.value)
    }
}

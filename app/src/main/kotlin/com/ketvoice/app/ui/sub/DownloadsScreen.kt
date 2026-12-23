package com.ketvoice.app.ui.sub

import com.ketvoice.app.theme.pageBackground
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.border
import com.ketvoice.app.ui.common.trackRowClick
import com.ketvoice.app.ui.common.SwipeTrackActions
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ketvoice.app.ui.common.Icon
import com.ketvoice.app.ui.common.Text
import com.ketvoice.app.data.*
import com.ketvoice.app.player.Player
import com.ketvoice.app.theme.LocalTheme
import com.ketvoice.app.ui.AppUi
import com.ketvoice.app.ui.adaptive.LocalAdaptiveLayout
import com.ketvoice.app.ui.common.*
import com.ketvoice.app.ui.motion.Motion
import com.ketvoice.app.ui.library.localAlbums
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Transfers are not playable files. Keep the two collections separate. */
@Composable
@OptIn(ExperimentalLayoutApi::class)
fun DownloadsScreen() {
    val theme = LocalTheme.current
    val saved by Downloader.items.collectAsState()
    val active by Downloader.activeTracks.collectAsState()
    val tasks by Downloader.tasks.collectAsState()
    val busy by Downloader.busy.collectAsState()
    val artwork by ArtworkRepo.covers.collectAsState()
    val playingId by remember { Player.state.pick { it.current?.id } }.collectPick()
    // 7.0: what « Hors ligne intelligent » downloaded carries « Auto »; Settings can open the list of those alone.
    val autoIds by SmartOffline.autoIds.collectAsState()
    val autoOnly = SmartOffline.showAutoOnly.value
    DisposableEffect(Unit) { onDispose { SmartOffline.showAutoOnly.value = false } }
    var query by rememberSaveable { mutableStateOf("") }
    var deleteIds by rememberSaveable { mutableStateOf(listOf<String>()) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf(listOf<String>()) }
    // 0 = titles, 1 = albums, 2 = artists
    var view by rememberSaveable { mutableIntStateOf(0) }
    var albumKey by rememberSaveable { mutableStateOf<String?>(null) }
    var artistKey by rememberSaveable { mutableStateOf<String?>(null) }
    var filterName by rememberSaveable { mutableStateOf(DownloadFilter.All.name) }
    var order by com.ketvoice.app.ui.common.rememberListOrder("downloads", DefaultDownloadOrder)
    var deleting by remember { mutableStateOf(false) }
    // 7.3: the titles « Retélécharger en meilleure qualité » is checking, from the selection's menu.
    var upgradeIds by remember { mutableStateOf<List<String>?>(null) }
    var deleteError by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val context = LocalContext.current
    // Transfer states only matter while something is being transferred.
    val filter = if (active.isEmpty()) DownloadFilter.All
        else DownloadFilter.entries.firstOrNull { it.name == filterName } ?: DownloadFilter.All
    val base = remember(saved, active, tasks, query, filter, autoOnly, autoIds) {
        if (autoOnly) downloadSections(saved.filter { it.track.id in autoIds }, emptyList(), tasks, query, filter)
        else downloadSections(saved, active.values, tasks, query, filter)
    }
    val groups = remember(base.saved) { localAlbums(base.saved.map { it.track }) }
    val artists = remember(base.saved) { downloadArtists(base.saved) }
    val chosen = groups.firstOrNull { it.key == albumKey }
    val chosenArtist = artists.firstOrNull { it.key == artistKey }
    val narrowed = when {
        chosen != null -> base.copy(saved = base.saved.filter { item -> chosen.tracks.any { it.id == item.track.id } }, transfers = emptyList())
        chosenArtist != null -> base.copy(saved = chosenArtist.items, transfers = emptyList())
        else -> base
    }
    val sections = remember(narrowed, order) { narrowed.copy(saved = sortDownloads(narrowed.saved, order)) }
    val deleteItems = saved.filter { it.track.id in deleteIds }
    LaunchedEffect(saved) { selected = selected.filter { id -> saved.any { it.track.id == id } } }
    val adaptive = LocalAdaptiveLayout.current
    val large = com.ketvoice.app.ui.adaptive.LocalLargeScreen.current != null
    val summary = remember(saved) { downloadSummary(saved) }
    val mosaic = remember(saved, artwork) { com.ketvoice.app.ui.library.downloadMosaic(saved) }
    val freeBytes = remember(saved) { runCatching { android.os.StatFs(context.filesDir.path).availableBytes }.getOrDefault(0L) }
    // 9.2: Android builds a number format of the language for each size; a page of titles asked dozens, again at each composition.
    val sizes = remember(context, AppSettings.language.value) { HashMap<Long, String>() }
    fun size(bytes: Long) = sizes.getOrPut(bytes) { android.text.format.Formatter.formatShortFileSize(context, bytes) }
    val showTitles = view == 0 || chosen != null || chosenArtist != null
    // 7.0: the playlists that hold downloaded titles, with how much of each is on the device.
    val lists by PlaylistStore.lists.collectAsState()
    val downloadedIds = remember(saved) { saved.mapTo(HashSet()) { it.track.id } }
    val offlinePlaylists = remember(lists, downloadedIds, query) {
        lists.mapNotNull { p ->
            val here = p.entries.count { it.track?.id in downloadedIds }
            if (here == 0 || (query.isNotBlank() && !p.name.contains(query.trim(), true))) null
            else p to com.ketvoice.app.ui.library.AlbumDownload(here, p.entries.size)
        }
    }
    // 7.3: no « Sélectionner » in the bar any more. A long press on a title opens its menu with « Sélectionner »
    // first; while selecting, taps tick titles and a long press opens one menu for the whole selection.
    fun toggle(ids: List<String>) {
        selected = if (ids.all { it in selected }) selected - ids.toSet() else (selected + ids).distinct()
    }
    fun chosenItems(): List<Downloader.Item> = (sections.saved + saved).distinctBy { it.track.id }.filter { it.track.id in selected }
    fun openSelectionMenu(anchor: androidx.compose.ui.geometry.Rect?) {
        val items = chosenItems()
        val first = items.firstOrNull()?.track ?: return
        ContextMenus.open(first, anchor, only = true,
            headline = AppText.t(if (items.size == 1) "1 titre sélectionné" else "${items.size} titres sélectionnés"),
            subline = items.map { it.track.artist }.distinct().take(3).joinToString(", "), extra = listOf(
                ContextMenus.Item("Écouter", KetIcons.Play, tag = "selection-play") {
                    Player.setShuffle(false); Player.playQueue(items.map { it.track }); selecting = false; selected = emptyList()
                },
                ContextMenus.Item("Ajouter à une playlist", KetIcons.Plus, tag = "selection-playlist") {
                    AppUi.addTracksToPlaylist.value = items.map { it.track }; selecting = false; selected = emptyList()
                },
                ContextMenus.Item("Supprimer", KetIcons.Trash, destructive = true, tag = "selection-delete") { deleteIds = items.map { it.track.id } },
                ContextMenus.Item("Retélécharger en meilleure qualité", KetIcons.Download, tag = "selection-upgrade") {
                    upgradeIds = items.map { it.track.id }
                }))
    }
    fun openTitleMenu(track: Track, anchor: androidx.compose.ui.geometry.Rect?) {
        if (selecting) {
            if (track.id !in selected) selected = selected + track.id
            openSelectionMenu(anchor)
        } else ContextMenus.open(track, anchor, listOf(ContextMenus.Item("Sélectionner", KetIcons.Check, tag = "download-select") {
            selecting = true; selected = listOf(track.id)
        }, ContextMenus.Item("Supprimer le téléchargement", KetIcons.Trash, destructive = true, tag = "download-delete") {
            deleteIds = listOf(track.id)
        }))
    }
    fun holdGroup(ids: List<String>) {
        if (!selecting) { selecting = true; selected = ids }
        else { selected = (selected + ids).distinct(); openSelectionMenu(null) }
    }
    androidx.activity.compose.BackHandler(enabled = selecting) { selecting = false; selected = emptyList() }
    // An album opens as an album (7.0): its cover, its titles and their download state, « Supprimer le téléchargement ».
    if (chosen != null && !selecting) {
        Box(Modifier.fillMaxSize().pageBackground(theme).statusBarsPadding()) {
            com.ketvoice.app.ui.library.AlbumPage(chosen, { albumKey = null }, backLabel = "Téléchargements",
                bottomPadding = adaptive.bottomPaddingDp.dp)
        }
        return
    }

    val backdrop = com.ketvoice.app.glass.rememberGlassBackdrop(theme.background)
    BoxWithConstraints(Modifier.fillMaxSize().pageBackground(theme)) {
    // The width the rows and covers share once the page's margins are taken off.
    val paneDp = maxWidth.value - 2 * DownloadsLayout.EDGE_DP
    val pageDp = maxWidth.value
    val columns = DownloadsLayout.columns(paneDp)
    val grid = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 64.dp
    com.ketvoice.app.glass.BackdropCapture(backdrop, Modifier.fillMaxSize()) {
        // Ket 27, after Apple Music's « Téléchargé »: a large title, Play and Shuffle, the storage, then the list.
        // Albums and artists are a grid of covers; titles are rows, two side by side on a wide pane.
        LazyVerticalGrid(columns = GridCells.Fixed(columns), state = grid,
            modifier = Modifier.fillMaxSize().testTag("downloads-list"),
            contentPadding = PaddingValues(start = DownloadsLayout.EDGE_DP.dp, end = DownloadsLayout.EDGE_DP.dp,
                top = 0.dp, bottom = adaptive.bottomPaddingDp.dp),
            horizontalArrangement = Arrangement.spacedBy(DownloadsLayout.GAP_DP.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "summary", contentType = "downloads-header") {
                Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // 7.2, after Apple Music and Spotify: a mosaic of the latest titles' covers (distinct pictures),
                    // the name, what is saved, Play and Shuffle; the categories and the storage follow.
                    val meta = listOf(AppText.t(if (summary.count == 1) "1 titre" else "${summary.count} titres"),
                        size(summary.bytes).takeIf { summary.count > 0 }.orEmpty(), playtimeLabel(summary.durationMs))
                        .filter { it.isNotBlank() }.joinToString(" · ")
                    val wideHeader = large && paneDp >= 700f
                    com.ketvoice.app.ui.common.CollectionHero(cover = mosaic.firstOrNull(), top = top, title = AppText.t("Téléchargements"),
                        titleTag = "downloads-title", meta = meta, artworkTag = "downloads-cover",
                        // 7.4 (owner): a bigger cover, and the header scrolls away with the list instead of fading.
                        beside = wideHeader, bleed = DownloadsLayout.EDGE_DP.dp,
                        artworkSide = com.ketvoice.app.ui.common.libraryArtworkSide(pageDp, wideHeader).dp,
                        artwork = { com.ketvoice.app.ui.library.MosaicCover(mosaic) }) {
                        if (saved.isNotEmpty()) com.ketvoice.app.ui.common.CollectionActionPair(
                            { Player.setShuffle(false); Player.playQueue(saved.map { it.track }) },
                            { Player.playShuffled(saved.map { it.track }) }, Modifier.widthIn(max = 440.dp).fillMaxWidth(), minHeight = 50.dp)
                    }
                    // As under Apple Music's « Téléchargé »: the categories come right after Play and Shuffle.
                    val categories: @Composable (Modifier) -> Unit = { place ->
                        if (saved.isNotEmpty()) DownloadCategories(view, listOf(base.saved.size, groups.size, artists.size, offlinePlaylists.size),
                            place) { view = it; albumKey = null; artistKey = null }
                    }
                    if (wideHeader) Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.Top) {
                        categories(Modifier.weight(1f))
                        DownloadSummaryCard(summary, freeBytes, ::size, Modifier.weight(1f)) { AppUi.showCapsule.value = true }
                    } else {
                        categories(Modifier.widthIn(max = 640.dp))
                        DownloadSummaryCard(summary, freeBytes, ::size, Modifier.widthIn(max = 640.dp)) { AppUi.showCapsule.value = true }
                    }
                    com.ketvoice.app.ui.smartlib.DuplicatesHint(saved)
                    if (saved.isNotEmpty() || active.isNotEmpty()) {
                        CompactSearchField(query, { query = it }, { keyboard?.hide() }, Modifier.testTag("downloads-search"))
                        if (active.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(DownloadFilter.entries) { option ->
                                CollectionFilter(option.label, filter == option, {
                                    filterName = option.name; albumKey = null; artistKey = null
                                })
                            }
                        }
                    }
                    val crumb = chosen?.title ?: chosenArtist?.name
                    if (crumb == null && autoOnly) SmartOfflineCrumb { SmartOffline.showAutoOnly.value = false }
                    if (crumb != null) Row(verticalAlignment = Alignment.CenterVertically) {
                        com.ketvoice.app.ui.common.BackLink(if (chosen != null) "Albums" else "Artistes", { albumKey = null; artistKey = null })
                        Text(crumb, localize = false, color = theme.onBackground, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (deleteError) Text("Impossible de supprimer certains fichiers.", color = theme.secondary)
                }
            }
            if (sections.transfers.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "transfers-heading") { DownloadSectionTitle("Transferts", sections.transfers.size) }
                items(sections.transfers, key = { it.id }, span = { GridItemSpan(DownloadsLayout.rowSpan(maxLineSpan, paneDp)) },
                    contentType = { "download-transfer" }) { track ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(16.dp)).background(theme.card)
                        .padding(14.dp).testTag("transfer-download")) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Cover(track.title, com.ketvoice.app.data.MediaOverrides.cover(track, artwork["t:${track.id}"] ?: track.coverUrl), 48.dp, 6.dp,
                                Modifier.downloadFill(track.id, 6.dp))
                            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                                TrackTitle(track.title, color = theme.onBackground)
                                Text(track.artist, localize = false, color = theme.secondary, fontSize = 13.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        DownloadTaskControls(track, tasks[track.id], track.id in busy)
                    }
                }
            }
            if (sections.saved.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "saved-heading") {
                    DownloadSectionTitle(when { showTitles -> "Titres"; view == 1 -> "Albums"; view == 3 -> "Playlists"; else -> "Artistes" },
                        when { showTitles -> sections.saved.size; view == 1 -> groups.size; view == 3 -> offlinePlaylists.size; else -> artists.size })
                }
                if (view == 3) items(offlinePlaylists, key = { "offline-playlist:${it.first.id}" }, contentType = { "download-cell" }) { (playlist, state) ->
                    DownloadCoverCell(title = playlist.name, subtitle = null,
                        meta = AppText.t(if (playlist.entries.size == 1) "1 titre" else "${playlist.entries.size} titres"),
                        cover = playlist.coverUrl ?: playlist.entries.firstNotNullOfOrNull { e -> e.track?.let { ArtworkRepo.coverForTrack(it) ?: it.coverUrl } },
                        round = false, checked = null, badge = state) { AppUi.openPlaylist(playlist.id) }
                }
                else if (view == 1 && chosen == null) items(groups, key = { "offline-album:${it.key}" }, contentType = { "download-cell" }) { group ->
                    val ids = group.tracks.map { it.id }
                    DownloadCoverCell(
                        title = group.title, subtitle = group.artist,
                        meta = size(base.saved.filter { it.track.id in ids }.sumOf { it.bytes }),
                        cover = ArtworkRepo.coverForTrack(group.tracks.first()) ?: group.tracks.first().coverUrl,
                        round = false, checked = if (selecting) ids.all { it in selected } else null,
                        badge = com.ketvoice.app.ui.library.AlbumDownloads.state(group, downloadedIds), onLongClick = { holdGroup(ids) }) {
                        if (selecting) toggle(ids)
                        else albumKey = group.key
                    }
                }
                else if (view == 2 && chosenArtist == null) items(artists, key = { "offline-artist:${it.key}" }, contentType = { "download-cell" }) { artist ->
                    val ids = artist.items.map { it.track.id }
                    DownloadCoverCell(
                        title = artist.name, subtitle = null,
                        meta = AppText.t(if (ids.size == 1) "1 titre" else "${ids.size} titres") + " · " + size(artist.bytes),
                        cover = artist.items.first().track.let { ArtworkRepo.coverForTrack(it) ?: it.coverUrl },
                        round = true, checked = if (selecting) ids.all { it in selected } else null, onLongClick = { holdGroup(ids) }) {
                        if (selecting) toggle(ids)
                        else artistKey = artist.key
                    }
                }
                else items(sections.saved, key = { it.track.id }, span = { GridItemSpan(DownloadsLayout.rowSpan(maxLineSpan, paneDp)) },
                    contentType = { "download-row" }) { item ->
                    val track = item.track
                    SwipeTrackActions(track, if (Motion.reduced) Modifier else Modifier.animateItem(), enabled = !selecting) {
                        SavedDownloadRow(item, playingId == track.id, track.id in autoIds, selecting, track.id in selected,
                            cover = com.ketvoice.app.data.MediaOverrides.cover(track, artwork["t:${track.id}"] ?: track.coverUrl),
                            size = size(item.bytes), onMenu = { openTitleMenu(track, it) },
                            onClick = {
                                if (selecting) selected = if (track.id in selected) selected - track.id else selected + track.id
                                else {
                                    val tracks = sections.saved.map { it.track }
                                    Player.setShuffle(false)
                                    Player.playQueue(tracks, tracks.indexOfFirst { it.id == track.id }.coerceAtLeast(0))
                                }
                            })
                    }
                }
                if (view == 1 && chosen == null && groups.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "no-albums") {
                    EmptyState("Aucun album", "Les titres sans album restent disponibles dans Titres.", "Titres", icon = com.ketvoice.app.ui.common.KetIcons.Album, onAction = { view = 0 })
                }
                if (view == 3 && offlinePlaylists.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "no-playlists") {
                    EmptyState("Aucune playlist", "Les playlists dont un titre est téléchargé apparaissent ici.", "Titres",
                        icon = com.ketvoice.app.ui.common.KetIcons.Music, onAction = { view = 0 })
                }
            }
            if (sections.saved.isEmpty() && sections.transfers.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "empty") {
                if (query.isNotBlank() || filter != DownloadFilter.All) EmptyState("Aucun résultat", "Essayez un autre titre ou artiste.", "Effacer", icon = com.ketvoice.app.ui.common.KetIcons.Search,
                    onAction = { query = ""; filterName = DownloadFilter.All.name; albumKey = null; artistKey = null })
                else EmptyState("Aucun téléchargement", "Pour écouter hors ligne, ouvrez le menu d'un titre puis choisissez Télécharger.",
                    "Rechercher des titres", icon = com.ketvoice.app.ui.common.KetIcons.Download, onAction = ::openTrackSearch)
            }
        }
    }
    CompositionLocalProvider(com.ketvoice.app.glass.LocalBackdropLayer provides backdrop) {
        // 7.3 (owner): the bar names nothing and has no « Sélectionner »; while selecting it counts the titles
        // ticked and offers « Tout » and « Annuler ».
        com.ketvoice.app.ui.common.CollectionTopBar(
            AppText.t(if (selected.size == 1) "1 sélectionné" else "${selected.size} sélectionnés"),
            { if (selecting) 1f else 0f }, { if (selecting) { selecting = false; selected = emptyList() } else AppUi.closeOverlay() },
            titleTag = "downloads-selection-count") {
            if (selecting) {
                val all = sections.saved.map { it.track.id }
                SelectionBarButton("Tout", "downloads-select-all") { selected = (selected + all).distinct() }
                SelectionBarButton("Annuler", "downloads-select-cancel") { selecting = false; selected = emptyList() }
            }
            // 7.4: the bar's « … » is the page's own menu (select, the order of the titles as Apple Music sorts
            // its lists, the capsule); a title's « … » opens that title's glass menu.
            else if (saved.isNotEmpty()) com.ketvoice.app.ui.common.KetMenuButton(downloadsPageMenu(saved.size, order,
                onSelect = { selecting = true; selected = emptyList() }, onSort = { order = it },
                onCapsule = { AppUi.showCapsule.value = true }), "Options", tag = "downloads-menu")
        }
    }
    }
    upgradeIds?.let { ids ->
        UpgradeDialog(saved.filter { it.track.id in ids }, onDismiss = { upgradeIds = null }) {
            upgradeIds = null; selecting = false; selected = emptyList()
        }
    }
    if (deleteItems.isNotEmpty()) {
        com.ketvoice.app.ui.common.AppAlertDialog(onDismissRequest = { if (!deleting) deleteIds = emptyList() },
            modifier = Modifier.testTag("downloads-delete-alert"),
            title = { Text("Supprimer le téléchargement") },
            text = { Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(deleteItems.take(3).joinToString("\n") { it.track.title }, localize = false)
                Text(AppText.t(if (deleteItems.size == 1) "1 titre" else "${deleteItems.size} titres") + " · " + android.text.format.Formatter.formatShortFileSize(context, deleteItems.sumOf { it.bytes }),
                    localize = false)
            } },
            confirmButton = { com.ketvoice.app.ui.common.KetTextButton("Supprimer", enabled = !deleting, primary = true, destructive = true, onClick = {
                deleting = true
                scope.launch {
                    val failed = withContext(Dispatchers.IO) { deleteItems.filterNot { runCatching { Downloader.delete(it) }.getOrDefault(false) } }
                    // Deleted by hand: « Hors ligne intelligent » never brings these back on its own.
                    SmartOffline.noteDeletedByHand(deleteItems.filterNot { it in failed }.map { it.track.id })
                    selected = failed.map { it.track.id }; selecting = failed.isNotEmpty(); deleteError = failed.isNotEmpty()
                    deleteIds = emptyList(); deleting = false
                }
            }) },
            dismissButton = { com.ketvoice.app.ui.common.KetTextButton("Annuler", enabled = !deleting, onClick = { deleteIds = emptyList() }) })
    }
}

/**
 * A saved title, as Apple Music lists a download: its artwork, its name, the download sign beside the artist,
 * what is stored with it (format, Auto, size, lyrics, Canvas, separated voice), and « … » to remove it.
 */
@Composable
private fun SavedDownloadRow(item: Downloader.Item, current: Boolean, auto: Boolean, selecting: Boolean, checked: Boolean,
                             cover: String?, size: String, onMenu: (androidx.compose.ui.geometry.Rect?) -> Unit,
                             onClick: () -> Unit) {
    val theme = LocalTheme.current
    val track = item.track
    val menuAnchor = com.ketvoice.app.ui.common.rememberRowAnchor()
    Column(Modifier.fillMaxWidth().testTag("saved-download")) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .trackRowClick(track, role = if (selecting) Role.Checkbox else Role.Button, onMenu = onMenu, onClick = onClick)
            .padding(start = 4.dp, top = TrackRowLook.padV, bottom = TrackRowLook.padV), verticalAlignment = Alignment.CenterVertically) {
            if (selecting) com.ketvoice.app.ui.common.KetCheckbox(checked, onCheckedChange = null)
            val radius = com.ketvoice.app.theme.Ket27.Radius.thumb
            Cover(track.title, cover, TrackRowLook.cover, radius, Modifier.downloadFill(track.id, radius))
            Column(Modifier.padding(start = TrackRowLook.gap).weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                TrackTitle(track.title, color = if (current) theme.accent else theme.onBackground, selected = current, maxLines = 1)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(KetIcons.Download, "Téléchargé", tint = theme.secondary, modifier = Modifier.padding(end = 4.dp).size(12.dp).testTag("download-badge"))
                    Text(track.artist, localize = false, color = theme.secondary, fontSize = 13.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 2.dp)) {
                    QualityBadge(item.format, item.track.id)
                    if (auto) AutoBadge()
                    Text(size, localize = false, color = theme.secondary, fontSize = 12.sp, maxLines = 1)
                    if (item.hasLyrics) Icon(KetIcons.Lyrics, "Paroles enregistrées", tint = theme.secondary,
                        modifier = Modifier.size(14.dp))
                    if (item.hasCanvas) Icon(KetIcons.Canvas, "Canvas enregistré", tint = theme.secondary,
                        modifier = Modifier.size(14.dp))
                    // 6.0.0: separated by the model, voice and music apart (the voice level of the lyrics works on it).
                    if (separatedWhole(track.id)) Icon(KetIcons.Music, "Voix et musique séparées", tint = theme.secondary,
                        modifier = Modifier.size(14.dp).testTag("download-separated"))
                }
            }
            // 7.4: the same glass menu as a long press (it was a small menu of its own).
            if (!selecting) IconButton(onClick = { onMenu(menuAnchor.bounds()) },
                modifier = Modifier.size(48.dp).then(menuAnchor.modifier).testTag("download-more")) {
                Icon(KetIcons.More, "Options de ${track.title}", tint = theme.secondary, modifier = Modifier.size(20.dp))
            }
        }
        // The hairline starts under the title, past the artwork.
        Box(Modifier.padding(start = (if (selecting) 52.dp else 0.dp) + 4.dp + TrackRowLook.cover + TrackRowLook.gap)
            .fillMaxWidth().height(.5.dp).background(theme.hairline))
    }
}

@Composable
private fun DownloadSectionTitle(title: String, count: Int) {
    val theme = LocalTheme.current
    Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        com.ketvoice.app.ui.common.SectionHeader(title, Modifier.weight(1f))
        Text(count.toString(), localize = false, color = theme.secondary, style = com.ketvoice.app.theme.Ket27.Type.subheadline)
    }
}

/** How much is saved, how much of it is lossless and what room is left: one plain grouped card, as iOS shows storage. */
@Composable
private fun DownloadSummaryCard(summary: DownloadSummary, freeBytes: Long, size: (Long) -> String, modifier: Modifier = Modifier,
                                onCapsule: () -> Unit) {
    val theme = LocalTheme.current
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(theme.card)
        .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 2.dp).testTag("downloads-summary"),
        verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Stockage", color = theme.onBackground, style = com.ketvoice.app.theme.Ket27.Type.headline, modifier = Modifier.weight(1f))
            if (summary.count > 0) Text(size(summary.bytes), localize = false, color = theme.secondary, style = com.ketvoice.app.theme.Ket27.Type.subheadline)
        }
        if (summary.count > 0) {
            // One bar for the saved bytes: the lossless share in the accent colour.
            Row(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(theme.onBackground.copy(alpha = .10f))) {
                if (summary.losslessShare > 0f) Box(Modifier.fillMaxHeight().fillMaxWidth(summary.losslessShare).background(theme.accent))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Legend(theme.accent, AppText.t("Sans perte") + " " + summary.lossless)
                Legend(theme.onBackground.copy(alpha = .28f), AppText.t("Compressé") + " " + (summary.count - summary.lossless))
            }
        }
        if (freeBytes > 0L) Text(AppText.t("Espace libre sur l'appareil") + " : " + size(freeBytes),
            localize = false, color = theme.secondary, fontSize = 12.sp)
        Box(Modifier.fillMaxWidth().height(.5.dp).background(theme.hairline))
        // The offline capsule belongs with storage: one quiet action at the foot of the card.
        Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).clickable(role = Role.Button, onClick = onCapsule),
            verticalAlignment = Alignment.CenterVertically) {
            Text("Préparer une capsule hors ligne", color = theme.accent, style = com.ketvoice.app.theme.Ket27.Type.body,
                modifier = Modifier.weight(1f))
            Icon(KetIcons.ChevronRight, null, tint = theme.secondary, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun Legend(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(color))
        Text(label, localize = false, color = LocalTheme.current.secondary, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp))
    }
}

/** A word in the bar while selecting (« Tout », « Annuler »), sized to it. */
@Composable
private fun SelectionBarButton(label: String, tag: String, onClick: () -> Unit) {
    LiquidGlassButton(onClick, Modifier.widthIn(min = 48.dp).width(IntrinsicSize.Max).height(48.dp).testTag(tag),
        shape = RoundedCornerShape(24.dp)) {
        Text(label, color = LocalTheme.current.onBackground, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 16.dp))
    }
}

/** Titles, albums or artists: one segmented control whose selection is a sliding lens of glass. */
@Composable
internal fun DownloadViewSwitch(view: Int, tag: String = "downloads-view", modifier: Modifier = Modifier, onView: (Int) -> Unit) {
    com.ketvoice.app.ui.common.GlassSegmentedControl(listOf("Titres", "Albums", "Artistes"), view, onView, modifier, tag = tag)
}

@Composable
internal fun DownloadGroupRow(title: String, subtitle: String?, meta: String, cover: String?, round: Boolean,
                             checked: Boolean?, onClick: () -> Unit) {
    val theme = LocalTheme.current
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(20.dp)).background(theme.card)
        .clickable(role = if (checked != null) Role.Checkbox else Role.Button, onClick = onClick).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (checked != null) com.ketvoice.app.ui.common.KetCheckbox(checked, onCheckedChange = null)
        Cover(title, cover, 68.dp, if (round) 34.dp else 14.dp)
        Column(Modifier.weight(1f).padding(start = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, localize = false, color = theme.onBackground, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrBlank()) Text(subtitle, localize = false, color = theme.secondary, fontSize = 13.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(meta, localize = false, color = theme.secondary, fontSize = 12.sp, maxLines = 1)
        }
        if (checked == null) Icon(KetIcons.ChevronRight, null, tint = theme.secondary, modifier = Modifier.size(18.dp))
    }
}

/** The real stored format; lossless files stand out in the accent colour. */
@Composable
private fun QualityBadge(format: String, trackId: String) {
    val theme = LocalTheme.current
    val lossless = isLosslessFormat(format)
    // 7.2: lossless files wear the Lossless mark; Hi-Res Lossless once their header says more than 48 kHz.
    if (lossless) {
        com.ketvoice.app.ui.common.LosslessBadge(com.ketvoice.app.ui.common.rememberSavedGrade(trackId)
            ?: com.ketvoice.app.ui.common.AudioGrade.Lossless, compact = true)
        return
    }
    val tone = if (lossless) theme.accent else theme.secondary
    Text(formatBadge(format), localize = false, color = tone,
        fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(tone.copy(alpha = .14f)).padding(horizontal = 6.dp, vertical = 2.dp))
}

/** Whether [trackId] was separated whole, read off the main thread and again whenever the library separates more. */
@Composable
private fun separatedWhole(trackId: String): Boolean {
    val library by com.ketvoice.app.stems.StemLibrary.progress.collectAsState()
    val separated by androidx.compose.runtime.produceState(false, trackId, library.done, library.running) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { com.ketvoice.app.stems.StemStore.hasWhole(trackId) }.getOrDefault(false)
        }
    }
    return separated
}

/** The grid of Downloads (Ket 27): covers for albums and artists, rows for titles. */
internal object DownloadsLayout {
    /** The narrowest a cover cell gets: two side by side on a phone. */
    const val CELL_DP = 156f

    /** A title row takes the whole line on a phone, half of it on a pane wide enough for four covers. */
    fun rowSpan(maxLineSpan: Int): Int = if (maxLineSpan >= 4) maxLineSpan / 2 else maxLineSpan.coerceAtLeast(1)

    /** The page's side margins and the gap between covers. */
    const val EDGE_DP = 16f
    const val GAP_DP = 18f

    /** Columns of the grid for a pane [paneDp] wide: covers about the same size on every window (two on a phone). */
    fun columns(paneDp: Float): Int = com.ketvoice.app.ui.adaptive.LargeScreen.gridColumns(paneDp)

    /** A title row takes the whole line, half of it once the pane holds two rows side by side (an even grid only). */
    fun rowSpan(maxLineSpan: Int, paneDp: Float): Int =
        if (com.ketvoice.app.ui.adaptive.LargeScreen.listColumns(paneDp) == 2 && maxLineSpan % 2 == 0) maxLineSpan / 2
        else maxLineSpan.coerceAtLeast(1)
}

/**
 * An album or an artist of Downloads as a cover in the grid, its name and what it holds below.
 * While selecting, a tap ticks all of its titles, and the tick sits on the cover.
 */
@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
internal fun DownloadCoverCell(title: String, subtitle: String?, meta: String, cover: String?, round: Boolean,
                               checked: Boolean?, badge: com.ketvoice.app.ui.library.AlbumDownload? = null,
                               onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val theme = LocalTheme.current
    val haptic = com.ketvoice.app.ui.motion.rememberHaptics()
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 14.dp).clip(RoundedCornerShape(12.dp))
        .combinedClickable(role = if (checked != null) Role.Checkbox else Role.Button, onClick = onClick,
            onLongClick = onLongClick?.let { hold -> { haptic(com.ketvoice.app.ui.motion.Haptics.Kind.Tick); hold() } })
        .testTag("download-cover-cell"),
        horizontalAlignment = if (round) Alignment.CenterHorizontally else Alignment.Start) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val side = maxWidth
            Box {
                Cover(title, cover, side, if (round) side / 2 else 10.dp)
                if (checked != null) com.ketvoice.app.ui.common.KetCheckbox(checked, onCheckedChange = null,
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp))
            }
        }
        Text(title, localize = false, color = theme.onBackground, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp, start = 2.dp, end = 2.dp))
        if (!subtitle.isNullOrBlank()) Text(subtitle, localize = false, color = theme.secondary, fontSize = 13.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 2.dp))
        if (badge != null) com.ketvoice.app.ui.library.AlbumDownloadBadge(badge, Modifier.padding(horizontal = 2.dp, vertical = 1.dp))
        Text(meta, localize = false, color = theme.secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp))
    }
}

/**
 * The categories of Downloads as Apple Music lists them under « Téléchargé » (7.0): Titres, Albums,
 * Artistes and Playlists, each with how many it holds; the one shown below is marked.
 */
@Composable
internal fun DownloadCategories(view: Int, counts: List<Int>, modifier: Modifier = Modifier, onView: (Int) -> Unit) {
    val theme = LocalTheme.current
    val rows = listOf("Titres" to KetIcons.Lyrics, "Albums" to KetIcons.Album, "Artistes" to KetIcons.Account, "Playlists" to KetIcons.Music)
    Column(modifier.fillMaxWidth().testTag("downloads-view").selectableGroup()) {
        rows.forEachIndexed { index, (label, icon) ->
            val chosen = view == index
            Row(Modifier.fillMaxWidth().heightIn(min = 50.dp).clip(RoundedCornerShape(12.dp))
                .then(if (chosen) Modifier.background(theme.card) else Modifier)
                .selectable(chosen, role = Role.Tab) { onView(index) }.padding(horizontal = 10.dp)
                .testTag("downloads-category:$index"), verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = theme.accent, modifier = Modifier.size(22.dp))
                Text(label, color = theme.onBackground, style = com.ketvoice.app.theme.Ket27.Type.body, maxLines = 1,
                    modifier = Modifier.padding(start = 14.dp).weight(1f))
                Text(counts.getOrElse(index) { 0 }.toString(), localize = false, color = theme.secondary, fontSize = 15.sp)
                Icon(if (chosen) KetIcons.Check else KetIcons.ChevronRight, null, tint = if (chosen) theme.accent else theme.secondary,
                    modifier = Modifier.padding(start = 8.dp).size(16.dp))
            }
            if (index < rows.lastIndex) Box(Modifier.padding(start = 46.dp).fillMaxWidth().height(.5.dp).background(theme.hairline))
        }
    }
}

/** The bar's « … » of Downloads: select, the order of the titles (when there is more than one), the capsule. */
internal fun downloadsPageMenu(count: Int, order: com.ketvoice.app.data.ListOrder, onSelect: () -> Unit,
                               onSort: (com.ketvoice.app.data.ListOrder) -> Unit,
                               onCapsule: () -> Unit): List<List<com.ketvoice.app.ui.common.KetMenuItem>> = listOf(
    listOf(com.ketvoice.app.ui.common.KetMenuItem("Sélectionner", KetIcons.Check, tag = "downloads-menu-select", onClick = onSelect))) +
    // The same sorts as a playlist and Favoris (7.5), with the size of the files besides.
    (if (count > 1) com.ketvoice.app.ui.common.listSortItems(order, DownloadSorts, "downloads-sort", onSort) else emptyList()) +
    listOf(listOf(com.ketvoice.app.ui.common.KetMenuItem("Préparer une capsule hors ligne", KetIcons.Storage, onClick = onCapsule)))

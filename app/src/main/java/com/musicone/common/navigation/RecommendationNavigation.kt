package com.musicone

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.musicone.sourceintegration.isPendingTrackDetail

internal class RecommendationNavigation(private val selectedPlaylist: MutableState<MusicPlaylist?>, val motion: PageMotion, val cards: PlaylistCardTransition) {
    val playlist: MusicPlaylist?
        get() = selectedPlaylist.value

    private var afterClosed: (() -> Unit)? = null

    init {
        motion.beforeShownHandoff = ::settlePlaylistCoverHandoff
        motion.onHidden = {
            selectedPlaylist.value = null
            cards.restore()
            afterClosed?.also { callback ->
                afterClosed = null
                callback()
            }
        }
    }

    fun open(playlist: MusicPlaylist) {
        if (motion.mounted && selectedPlaylist.value?.id != playlist.id) return
        selectedPlaylist.value = playlist
        motion.coverKey = cards.activeSourceKey ?: playlist.id
        motion.request(true)
    }
    fun update(playlist: MusicPlaylist) {
        if (selectedPlaylist.value?.id == playlist.id) selectedPlaylist.value = playlist
    }
    fun close(onClosed: () -> Unit = {}) {
        afterClosed = onClosed
        motion.request(false)
    }
}

@Composable
internal fun rememberRecommendationNavigation(): RecommendationNavigation {
    val selectedPlaylist = remember { mutableStateOf<MusicPlaylist?>(null) }
    val motion = rememberPageMotion(
        initialOpen = selectedPlaylist.value != null,
        exitAnimation = PlaylistReturnAnimation,
        enterAnimation = PlaylistEnterAnimation,
        dragAnimation = PlaylistGestureSettlementAnimation,
    )
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val context = LocalContext.current
    val sourceContent = remember(context) { com.musicone.sourceintegration.SourceApplicationHost.get(context).contentUi }
    val cards = remember {
        PlaylistCardTransition(scope) {
            // 包内公共卡片先交付歌单请求，再由原宿主 effect 打开，不能提前恢复封面。
            selectedPlaylist.value != null || sourceContent.request != null ||
                sourceContent.pages.active is com.musicone.source.sdk.SourcePageRequest.Collection
        }
    }
    motion.coverKey = cards.activeSourceKey ?: selectedPlaylist.value?.id.orEmpty()
    return remember(selectedPlaylist, motion) { RecommendationNavigation(selectedPlaylist, motion, cards) }
}

@Composable
internal fun RecommendationDestination(
    navigation: RecommendationNavigation,
    state: MusicOneUiState,
    viewModel: MusicPlaybackRuntime,
    bottomInset: Dp,
    loadingPlaylistId: String?,
    loadMessage: String?,
    mainLibrary: MainSourceLibraryUiState,
    accountId: String?,
    onToggleSourceCollection: (MusicPlaylist) -> Unit,
    onReturnFromSourcePlaylist: (MusicPlaylist, Boolean) -> Unit,
    toolbarState: PlaylistToolbarOverlayState,
    floatingToolsState: PlaylistFloatingToolsOverlayState,
) {
    val context = LocalContext.current
    val favorites = LocalMusicFavorites.current
    val libraryPageState = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val catalog: MusicCatalogViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    val savedPlaylistIds by viewModel.playlistLibrary.ids.collectAsStateWithLifecycle()
    ObserveLibraryPlaylist(navigation)
    navigation.playlist?.let { original ->
        val paging = catalog.playlists.entry(original)
        val playlist = paging.displayed ?: original
        // 头部封面与背景取色同源（苹果式，0.4.04）：「我喜欢的音乐」用第一首歌封面，
        // 其他歌单用自己的封面、无封面回退第一首；自定义/全局背景不再进歌单页。
        // 冻结规则沿用原背景逻辑：页面对象会被入口/缓存/详情对象轮流替换，收藏歌单在
        // 资料库链里 artworkUrl 被改写成第一首歌封面，详情壳带来的又是歌单自己的
        // coverImgUrl——不冻结就会在两张图之间换键闪烁。候选封面若是借来的（收藏歌单
        // 且与第一首歌封面同 URL）不作数；渐进第一页半成品在飞、或数据未落定时不冻结，
        // 落定后按规则一次冻死，一次访问内最多在第一页落定时换这一次。
        var frozenHeaderUrl by remember(playlist.id) { mutableStateOf<String?>(null) }
        val ownArtworkUrl = playlist.artworkUrl?.takeIf { url ->
            url.isNotBlank() && (!playlist.isAccountFavorites() ||
                url != playlist.tracks.firstOrNull()?.artworkUrl)
        }
        // 第一页第一首「真歌」的封面：渐进半成品的占位歌不算，无封面的歌跳过；
        // 取的是歌曲自身的 artworkUrl，不经过资料库链对歌单对象 artworkUrl 的改写。
        val firstTrackArtworkUrl = playlist.tracks.firstOrNull { track ->
            !track.isPendingTrackDetail && !track.artworkUrl.isNullOrBlank()
        }?.artworkUrl
        val headerCandidate = if (playlist.isAccountFavorites()) {
            firstTrackArtworkUrl ?: ownArtworkUrl
        } else {
            ownArtworkUrl ?: firstTrackArtworkUrl
        }
        val headerDataSettled = paging.page?.partial == false || (paging.page == null && paging.cached != null)
        if (frozenHeaderUrl == null && headerDataSettled) frozenHeaderUrl = headerCandidate
        // 落定前垫图：非收藏歌单候选即歌单封面、与落定图同图，可直接垫；收藏歌单若拿
        // 歌单封面垫，落定时硬切成第一首歌封面等于闪一下，故落定前传 null 走占位渐变，
        // 落定后正图随图片加载淡入。
        val headerArtworkUrl = frozenHeaderUrl ?: headerCandidate.takeIf {
            headerDataSettled || !playlist.isAccountFavorites()
        }
        val sort = rememberPlaylistSortSelection(playlist, accountId, mainLibrary.createdPlaylists)
        val pageActions = rememberPlaylistPageActions(catalog.playlists, paging, playlist, sort.value, viewModel) {
            navigation.cards.preparePlayback(navigation.motion.coverKey)
        }
        val detailCache = rememberPlaylistDetailCache(
            playlistDetailCacheable(original, mainLibrary.createdPlaylists, mainLibrary.collectedPlaylists))
        androidx.compose.runtime.LaunchedEffect(pageActions) { pageActions.firstWithCache(detailCache, original, accountId) }
        PlaylistDetailCacheSaveEffect(paging, detailCache, accountId)
        androidx.compose.runtime.LaunchedEffect(paging.page) { paging.page?.playlist?.let(navigation::update) }
        androidx.compose.runtime.DisposableEffect(paging) {
            onDispose { catalog.playlists.release(playlist.id, paging) }
        }
        val sorted = remember(playlist, sort.value) {
            playlist.copy(tracks = sortedPlaylistTracks(playlist.tracks, sort.value))
        }
        val contentActivation = rememberPlaylistContentActivation(playlist.id, navigation.motion,
            EntityContentEarlyProgress)
        val dataEntrance = androidx.compose.runtime.key(playlist.id) {
            rememberEntityDataEntrance(paging.page != null || playlist.tracks.isNotEmpty(),
                mounted = contentActivation.mounted)
        }
        val sourceFavorites = com.musicone.sourceintegration.SourcePackageController.get(context)
            .running(playlist.source.id)?.entry?.favorites
        val supportsCollections = sourceFavorites?.supportsCollections == true
        val refreshAfterAnyReturn = (com.musicone.sourceintegration.SourcePackageController.get(context)
            .running(playlist.source.id)?.entry?.collections as? com.musicone.source.sdk.SourceCollectionReturnBehavior)
            ?.refreshLibraryAfterAnyReturn == true
        val showCollection = supportsCollections && playlist.canCollectWith(sourceFavorites, accountId) && !playlist.isManagedLibrary && !playlist.isSourceAlbum &&
            !playlist.isOwned && mainLibrary.createdPlaylists.none { it.source == playlist.source && it.id == playlist.id }
        val deferFavoriteRemovals = playlist.isAccountFavorites()
        androidx.compose.runtime.DisposableEffect(playlist.id, deferFavoriteRemovals) {
            onDispose { if (deferFavoriteRemovals) favorites.flushDeferredRemovals {} }
        }
        val closePlaylist = {
            navigation.close {
                if (shouldSyncSourceLibraryAfterPlaylistReturn(playlist, refreshAfterAnyReturn)) {
                    if (deferFavoriteRemovals || refreshAfterAnyReturn) {
                        val contentChanged = favorites.currentState().deferredRemovalIds.isNotEmpty()
                        favorites.flushDeferredRemovals { onReturnFromSourcePlaylist(playlist, contentChanged) }
                    } else {
                        onReturnFromSourcePlaylist(playlist, false)
                    }
                }
            }
        }
        MainSourcePlaylistSongMenuHost(
            playlist = playlist,
            createdPlaylists = mainLibrary.createdPlaylists,
            bottomInset = bottomInset,
            onRemoved = { removed -> navigation.playlist?.let { current ->
                paging.remove(removed.id)
                navigation.update(current.copy(tracks = current.tracks.filterNot { it.id == removed.id },
                    count = (current.count - 1).coerceAtLeast(0)))
            } },
            onChanged = { changed -> onReturnFromSourcePlaylist(changed, true) },
            onFavorite = if (deferFavoriteRemovals) favorites.toggleDeferredRemoval else favorites.toggle,
        ) {
        PlaylistMotionHost(navigation.motion, playlist, headerArtworkUrl) {
            val entranceProgress = remember(contentActivation) { { contentActivation.entrance.value } }
            androidx.compose.runtime.CompositionLocalProvider(
                LocalPlaylistContentEntrance provides entranceProgress,
                LocalPlaylistLoadedContent provides true,
                LocalPlaylistPagination provides pageActions,
            ) {
                libraryPageState.SaveableStateProvider(playlist.id) {
                RecommendationScreen(
                    playlist = sorted,
                    state = state,
                    bottomInset = bottomInset,
                    // 已经在显示缓存时后台核对不算加载中。
                    loading = (paging.loading && paging.cached == null) || loadingPlaylistId == playlist.id,
                    loadMessage = paging.error ?: loadMessage,
                    onBack = closePlaylist,
                    saved = if (supportsCollections) mainLibrary.collectedPlaylists.any { sameSourceCollection(it, playlist, sourceFavorites, accountId) } else playlist.id in savedPlaylistIds,
                    updatingCollection = playlist.id in mainLibrary.updatingCollections,
                    collectionMessage = mainLibrary.collectionMessage,
                    showCollection = showCollection,
                    sort = sort.value,
                    onSort = sort.select,
                    onToggleSaved = { if (supportsCollections) onToggleSourceCollection(playlist) else viewModel.playlistLibrary.toggle(playlist) },
                    onPlay = { pageActions.play(shuffle = false) },
                    onShuffle = { pageActions.play(shuffle = true) },
                    onTrackClick = { pageActions.play(track = it) },
                    onFavorite = if (deferFavoriteRemovals) favorites.toggleDeferredRemoval else favorites.toggle,
                    toolbarState = toolbarState,
                    floatingToolsState = floatingToolsState,
                    contentMounted = contentActivation.mounted,
                    dataEntrance = { dataEntrance.value },
                    headerArtworkUrl = headerArtworkUrl,
                )
                }
            }
            // 占位的颜色和字只用歌单自己的，并与卡片、歌单页封面一样居中绘制：
            // 借第一首歌的会随排序和加载变化，偏离中心则起飞和落地各跳一下。
            FlyingPlaylistArtwork(
                motion = navigation.motion,
                imageUrl = headerArtworkUrl,
                start = sorted.artworkStart,
                end = sorted.artworkEnd,
                mark = sorted.artworkMark,
                centeredMark = true,
            )
        }
        }
    }
}

internal fun shouldSyncSourceLibraryAfterPlaylistReturn(playlist: MusicPlaylist,
    refreshAfterAnyReturn: Boolean = false): Boolean =
    playlist.source != MusicSource.LOCAL && (refreshAfterAnyReturn || !playlist.isSourceAlbum)

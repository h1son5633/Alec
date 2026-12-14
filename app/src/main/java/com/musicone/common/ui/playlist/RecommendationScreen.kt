package com.musicone

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

internal val PlaylistPageColor: Color
    @Composable get() = androidx.compose.material3.MaterialTheme.colorScheme.background

@Composable
internal fun RecommendationScreen(
    playlist: MusicPlaylist,
    state: MusicOneUiState,
    bottomInset: Dp,
    loading: Boolean,
    loadMessage: String?,
    saved: Boolean,
    updatingCollection: Boolean,
    collectionMessage: String?,
    showCollection: Boolean,
    sort: PlaylistSort,
    onSort: (PlaylistSort) -> Unit,
    onBack: () -> Unit,
    onToggleSaved: () -> Unit,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onTrackClick: (MusicTrack) -> Unit,
    onFavorite: (MusicTrack) -> Unit,
    toolbarState: PlaylistToolbarOverlayState,
    floatingToolsState: PlaylistFloatingToolsOverlayState,
    contentMounted: Boolean = true,
    dataEntrance: () -> Float = { 1f },
    headerArtworkUrl: String? = playlist.playlistHeaderArtworkUrl(),
) {
    val favoriteIds = LocalMusicFavorites.current.state.ids
    val menu = LocalMainSourcePlaylistSongMenu.current
    val selection = LocalPlaylistMultiSelection.current
    val pagination = LocalPlaylistPagination.current
    val selectionTracks = remember(pagination?.entry?.page, playlist.tracks, sort) {
        pagination?.loadedSelectionTracks() ?: playlist.tracks
    }
    SideEffect { selection?.update(selectionTracks) }
    val menuAwareBack = { if (menu?.expanded == true) menu.back() else onBack() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = usesTabletLandscape(maxWidth, maxHeight)
        val tablet = maxWidth >= 600.dp
        val collectionTopInset = playlistCollectionTopInset(tablet, showCollection)
        val density = LocalDensity.current
        // 宿主不一致：主宿主内容全屏、工具栏自己 statusBarsPadding；AI 路由内容已
        // statusBarsPadding 并消费 inset，此处读到的就是 0，不会重复加。
        val statusTopInset = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
        // 苹果式头部（逆向报告 §3.2）：封面左右 guideline 各 72dp（宽=屏宽−144dp），
        // cover_art_top 10dp 位于 AppBar 之下——即悬浮工具栏（48dp 按钮+上下 12dp）底边再下 10dp。
        val phoneCoverTop = statusTopInset + PlaylistToolbarButtonSize +
            PlaylistToolbarVerticalPadding * 2 + 10.dp
        val phoneCoverModifier = Modifier.fillMaxWidth().padding(horizontal = 72.dp).aspectRatio(1f)
        // 搜索滚动估算用手机端封面 item 总高（顶距+封面边长）；平板走实测值，横屏不走此路。
        val coverHeight = phoneCoverTop + (maxWidth - 144.dp).coerceAtLeast(0.dp)
        val coverModifier = Modifier.fillMaxWidth(.64f).aspectRatio(1f)
        val motion = LocalPlaylistMotion.current
        key(playlist.id) {
            val search = rememberPlaylistSearchState(playlist.id)
            val searchCoverScrollOffset = with(density) {
                playlistSearchCoverScrollOffset(
                    if (tablet && search.coverHeightPx > 0) search.coverHeightPx else coverHeight.roundToPx(),
                    56.dp.roundToPx(),
                )
            }
            val informationScroll = rememberLazyListState()
            val tracksScroll = rememberLazyListState()
            // 封面外层挂了 playlistDetailReveal 后，锚点 bounds 随 reveal 位移（+24dp→0）；
            // 打开途中让飞行目标跟随 live 锚点，封面落地即与标题同一进度升起，
            // 不等 beforeShownHandoff 再弹簧补一段。退出不刷新，落点仍是捕获时的原位。
            LaunchedEffect(motion) {
                if (motion == null) return@LaunchedEffect
                snapshotFlow { motion.phase == MotionPhase.MOVING && motion.wantsOpen }
                    .collect { opening ->
                        while (opening && motion.phase == MotionPhase.MOVING && motion.wantsOpen) {
                            withFrameNanos { }
                            motion.refreshCapturedTargets(setOf(motion.coverKey))
                        }
                    }
            }
            ObservePlaylistPagination(if (wide) tracksScroll else informationScroll,
                enabled = contentMounted && LocalEntityActive.current && (motion == null || motion.phase == MotionPhase.SHOWN),
                complete = search.query.isNotBlank() || sort != PlaylistSort.ADDED_DESC)
            val pull = LocalPlaylistPull.current
            val entityPage = LocalEntityFrame.current != null
            val revealShape = remember(motion, pull, entityPage) {
                if (!entityPage && motion != null && pull != null) PlaylistRevealShape(motion, pull) else null
            }
            val gestureModifier = Modifier.playlistPullGesture(
                if (wide) tracksScroll else informationScroll,
                motion.takeIf { menu?.expanded != true && LocalEntityActive.current },
                pull,
                menuAwareBack,
                requireScrollAtTop = !wide,
            )
            val pageMotionModifier = Modifier.fillMaxSize().graphicsLayer {
                // 关联详情已由实体表面统一收拢，不能再叠加普通歌单的整页淡出。
                alpha = if (entityPage) 1f else playlistContentAlpha(motion?.value ?: 1f)
                if (revealShape != null) {
                    shape = revealShape
                    clip = true
                }
            }
                .then(if (wide) Modifier else gestureModifier)
            val scope = rememberCoroutineScope()
            val searchMotionActive = rememberPlaylistSearchMotionActive(search.expanded)
            val visibleTracks = remember(playlist.tracks, search.query) { playlist.tracks.matchingPlaylistQuery(search.query) }
            val visiblePlaylist = remember(playlist, visibleTracks) { playlist.copy(tracks = visibleTracks) }
            val searchResults = rememberPlaylistSearchResults(visibleTracks, searchMotionActive)
            val imeBottomInset = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
            val contentBottomPadding = animateDpAsState(
                playlistSearchResultsBottomPadding(bottomInset, imeBottomInset, search.expanded) + 132.dp,
                musicMotion(240),
                label = "歌单搜索结果安全区",
            ).value
            val hasSearchQuery = playlistSearchHasQuery(search.query)
            var searchReturnPosition by remember { mutableStateOf<Pair<Int, Int>?>(null) }
            LaunchedEffect(hasSearchQuery, search.expanded, wide, searchCoverScrollOffset) {
                if (wide) return@LaunchedEffect
                withFrameNanos { }
                if (hasSearchQuery) {
                    if (searchReturnPosition == null) {
                        searchReturnPosition = informationScroll.firstVisibleItemIndex to
                            informationScroll.firstVisibleItemScrollOffset
                    }
                    informationScroll.animateScrollToItem(0, searchCoverScrollOffset)
                } else {
                    searchReturnPosition?.let { (index, offset) ->
                        val lastIndex = informationScroll.layoutInfo.totalItemsCount - 1
                        if (lastIndex >= 0) informationScroll.animateScrollToItem(index.coerceAtMost(lastIndex), offset)
                    }
                    searchReturnPosition = null
                }
            }
            var closing by remember { mutableStateOf(false) }
            val closeAfterScroll = {
                if (menu?.expanded == true) {
                    menu.back()
                } else if (selection?.active == true) {
                    selection.close()
                } else if (search.expanded) {
                    search.close()
                } else if (!closing) {
                    closing = true
                    scope.launch {
                        if (!wide && motion?.phase != MotionPhase.DRAGGING) {
                            informationScroll.quickScrollToTop()
                            repeat(2) { withFrameNanos { } }
                        }
                        onBack()
                    }
                }
            }
            val canLocate = state.currentTrack?.id?.let { currentId ->
                playlist.tracks.any { it.id == currentId }
            } == true
            val locateCurrentTrack: () -> Unit = locate@{
                val currentId = state.currentTrack?.id ?: return@locate
                val trackIndex = playlist.tracks.indexOfFirst { it.id == currentId }
                if (trackIndex < 0) return@locate
                search.close()
                scope.launch {
                    repeat(2) { withFrameNanos { } }
                    (if (wide) tracksScroll else informationScroll).locatePlaylistTrack(wide, trackIndex,
                        extraHeaderItems = if (tablet && !wide) 2 else 0)
                }
            }
            SideEffect {
                toolbarState.update(
                    playlistId = playlist.id,
                    showCollection = showCollection,
                    saved = saved,
                    updating = updatingCollection,
                    onBack = closeAfterScroll,
                    onToggleSaved = onToggleSaved,
                )
                floatingToolsState.update(
                    playlistId = playlist.id,
                    search = search,
                    canLocate = canLocate,
                    onLocate = locateCurrentTrack,
                )
            }
            DisposableEffect(playlist.id, toolbarState, floatingToolsState) {
                onDispose {
                    toolbarState.clear(playlist.id)
                    floatingToolsState.clear(playlist.id)
                }
            }
            BackHandler(enabled = LocalEntityActive.current && LocalPlayerMotion.current?.mounted != true) {
                if (search.expanded) search.close() else closeAfterScroll()
            }
            val introduction: @Composable () -> Unit = {
                Column {
                    PlaylistIntroduction(
                        playlist, sort, onPlay, onShuffle, onSort,
                        fixedLayout = wide,
                        showPlaybackActions = !tablet,
                        showDescription = !tablet,
                        horizontalPadding = if (tablet) 0.dp else 24.dp,
                        titleMaxLines = if (tablet) 2 else Int.MAX_VALUE,
                    )
                    (collectionMessage ?: LocalMusicFavorites.current.state.message)?.takeUnless { tablet }?.let {
                        androidx.compose.material3.Text(
                            it,
                            Modifier.padding(20.dp).playlistDetailReveal(),
                            color = androidx.compose.material3.MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
            val tabletDescription: @Composable () -> Unit = {
                Column {
                    PlaylistDescription(playlist.description,
                        showInDialog = true, album = playlist.isSourceAlbum, centered = true)
                    (collectionMessage ?: LocalMusicFavorites.current.state.message)?.let {
                        androidx.compose.material3.Text(it, Modifier.padding(20.dp),
                            color = androidx.compose.material3.MaterialTheme.colorScheme.error)
                    }
                }
            }
            if (wide) {
                Box(pageMotionModifier) {
                    Row(Modifier.fillMaxSize()) {
                        if (tablet) TabletPlaylistPane(
                            scroll = informationScroll,
                            bottomInset = bottomInset,
                            contentBottomPadding = bottomInset,
                            wide = true,
                            album = playlist.isSourceAlbum,
                            cover = { PlaylistCover(playlist, it.then(gestureModifier), headerArtworkUrl) },
                            introduction = introduction,
                            actions = { PlaylistPlaybackActions(sort, playlist.tracks.isNotEmpty(), onPlay, onShuffle, onSort, playlist.source) },
                            description = tabletDescription,
                            modifier = Modifier.weight(.43f),
                        ) else Column(
                            modifier = Modifier.weight(.43f).fillMaxHeight().padding(bottom = bottomInset + 24.dp),
                        ) {
                            PlaylistCover(playlist, coverModifier.then(gestureModifier).align(androidx.compose.ui.Alignment.CenterHorizontally), headerArtworkUrl)
                            introduction()
                        }
                        LazyColumn(
                            state = tracksScroll,
                            modifier = Modifier.weight(.57f).fillMaxHeight().padding(top = collectionTopInset),
                            contentPadding = PaddingValues(start = 28.dp, end = 28.dp,
                                top = if (collectionTopInset > 0.dp) 0.dp else 24.dp, bottom = contentBottomPadding),
                        ) {
                            if (contentMounted) {
                                playlistTrackItems(visiblePlaylist, state, favoriteIds, onTrackClick, onFavorite,
                                    loading = loading, dataEntrance = dataEntrance,
                                    loadMessage = if (search.query.isNotBlank() && visibleTracks.isEmpty()) "没有找到相关歌曲" else loadMessage,
                                    searchResults = searchResults)
                            }
                        }
                    }
                }
            } else if (tablet) {
                TabletPlaylistPane(
                    scroll = informationScroll,
                    bottomInset = bottomInset,
                    contentBottomPadding = contentBottomPadding,
                    wide = false,
                    album = playlist.isSourceAlbum,
                    cover = { PlaylistCover(playlist, it.onSizeChanged { size -> search.coverHeightPx = size.height }, headerArtworkUrl) },
                    introduction = introduction,
                    actions = { PlaylistPlaybackActions(sort, playlist.tracks.isNotEmpty(), onPlay, onShuffle, onSort, playlist.source) },
                    description = tabletDescription,
                    modifier = pageMotionModifier.padding(top = collectionTopInset),
                ) {
                    if (contentMounted) playlistTrackItems(visiblePlaylist, state, favoriteIds, onTrackClick, onFavorite,
                        horizontalPadding = 20.dp, loading = loading, dataEntrance = dataEntrance,
                        loadMessage = if (search.query.isNotBlank() && visibleTracks.isEmpty()) "没有找到相关歌曲" else loadMessage,
                        searchResults = searchResults)
                }
            } else {
                Box(pageMotionModifier) {
                    LazyColumn(
                        state = informationScroll,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = contentBottomPadding),
                    ) {
                        item {
                            // 与标题/列表同一 reveal：飞入期间内层锚点 alpha=0 由飞行层绘制，
                            // 不双影；交接后随 entrance 一起上滑淡入，不再直接出现。
                            Box(Modifier.fillMaxWidth().padding(top = phoneCoverTop).playlistDetailReveal(),
                                contentAlignment = androidx.compose.ui.Alignment.TopCenter) {
                                PlaylistCover(playlist, phoneCoverModifier, headerArtworkUrl)
                            }
                        }
                        item { introduction() }
                        if (contentMounted) {
                            playlistTrackItems(visiblePlaylist, state, favoriteIds, onTrackClick, onFavorite,
                                horizontalPadding = 20.dp, loading = loading, dataEntrance = dataEntrance,
                                loadMessage = if (search.query.isNotBlank() && visibleTracks.isEmpty()) "没有找到相关歌曲" else loadMessage,
                                searchResults = searchResults)
                        }
                    }
                }
            }
        }
    }
}

internal fun playlistContentAlpha(progress: Float): Float = progress.coerceIn(.001f, 1f)

private suspend fun LazyListState.quickScrollToTop() {
    if (firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset == 0) return
    // 很长的歌单先跳到首屏附近，再完成短促可见的回顶动画。
    if (firstVisibleItemIndex > 1) scrollToItem(1)
    animateScrollToItem(0)
}

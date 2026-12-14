package com.musicone

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp

/**
 * 歌单页头部封面来源（苹果式，0.4.04）：「我喜欢的音乐」用第一首歌的封面，
 * 其他歌单用歌单自己的封面，无封面时回退第一首。背景取色与此同源。
 */
internal fun MusicPlaylist.playlistHeaderArtworkUrl(): String? {
    val firstTrackUrl = tracks.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl
    val ownUrl = artworkUrl?.takeIf { it.isNotBlank() }
    return if (isAccountFavorites()) firstTrackUrl ?: ownUrl else ownUrl ?: firstTrackUrl
}

@Composable
internal fun PlaylistCover(
    playlist: MusicPlaylist,
    modifier: Modifier = Modifier,
    headerArtworkUrl: String? = playlist.playlistHeaderArtworkUrl(),
) {
    BoxWithConstraints(modifier) {
        val markSize = minOf(120f, maxHeight.value * .38f).sp
        val motion = LocalPlaylistMotion.current
        val artworkModifier = Modifier.fillMaxSize().motionAnchor(motion, motion?.coverKey ?: playlist.id, true, markSize = markSize.value, markX = 0f, markY = 0f, bottomFade = 1f)
        val imageUrl = headerArtworkUrl
        val requestedArtwork by rememberArtworkBitmap(imageUrl)
        val artwork = requestedArtwork ?: LocalPlaylistCardTransition.current?.activeArtwork
        Box(artworkModifier) {
            PlaylistSyncedArtwork(
                artwork,
                imageUrl?.isNotBlank() == true && artwork == null,
                // 第一首歌只借封面图片；占位的颜色和字固定用歌单自己的，各处保持一致。
                playlist.artworkStart,
                playlist.artworkEnd,
                playlist.artworkMark,
                Modifier.fillMaxSize(),
                markSize,
                RoundedCornerShape(12.dp),
                Alignment.Center,
                sourceKey = motion?.coverKey ?: playlist.id, imageUrl = imageUrl,
                animateFirstArtwork = LocalPlaylistLoadedContent.current,
            )
        }
    }
}

/**
 * 苹果式歌单页背景：头部封面取色（3×3 采样平均，复用 ArtworkColorSampler），
 * 顶部封面色向下渐隐到系统背景色。封面未到时用歌单占位色垫底，不闪主题底色。
 */
@Composable
internal fun PlaylistCoverWashBackground(
    playlist: MusicPlaylist,
    headerArtworkUrl: String?,
    modifier: Modifier = Modifier,
) {
    val pageColor = PlaylistPageColor
    val bitmap by rememberArtworkBitmap(headerArtworkUrl)
    val placeholder = remember(playlist.artworkStart, playlist.artworkEnd) {
        lerp(Color(playlist.artworkStart), Color(playlist.artworkEnd), .5f)
    }
    val sampled = remember(bitmap) {
        bitmap?.let { image ->
            val samples = ArtworkColorSampler.sampleBitmap(image)
            if (samples.isEmpty()) null else Color(
                red = samples.sumOf { Color(it).red.toDouble() }.div(samples.size).toFloat(),
                green = samples.sumOf { Color(it).green.toDouble() }.div(samples.size).toFloat(),
                blue = samples.sumOf { Color(it).blue.toDouble() }.div(samples.size).toFloat(),
            )
        }
    }
    val wash by animateColorAsState(sampled ?: placeholder, musicMotion(420), label = "歌单页封面取色")
    Box(
        modifier.background(
            Brush.verticalGradient(
                0f to wash.copy(alpha = .5f),
                .35f to wash.copy(alpha = .22f),
                .65f to pageColor,
                1f to pageColor,
            ),
        ),
    )
}

@Composable
internal fun PlaylistIntroduction(
    playlist: MusicPlaylist,
    sort: PlaylistSort,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onSort: (PlaylistSort) -> Unit,
    fixedLayout: Boolean = false,
    showPlaybackActions: Boolean = true,
    showDescription: Boolean = true,
    horizontalPadding: Dp = 24.dp,
    titleMaxLines: Int = Int.MAX_VALUE,
) {
    val slots = LocalTabletPlaylistTextSlots.current
    Column(
        Modifier.fillMaxWidth().padding(horizontal = horizontalPadding).playlistDetailReveal(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PlaylistLoadedValue(playlist.title) { title ->
            // fillMaxWidth+Center：标题中心线严格等于屏宽中心，与封面（左右 72dp）同轴，
            // 不依赖 AnimatedContent/Column 对 wrap 宽度的居中结果。
            Text(musicOneEditorialAnnotatedString(title), style = MusicOneTextStyles.editorialTitle,
                modifier = (if (slots == null) Modifier else Modifier.height(slots.title).wrapContentHeight(Alignment.Bottom)).fillMaxWidth(),
                textAlign = TextAlign.Center, maxLines = titleMaxLines, overflow = TextOverflow.Ellipsis)
        }
        if (playlist.isSourceAlbum) Text("专辑", fontSize = 20.sp, lineHeight = 26.sp,
            modifier = if (slots == null) Modifier else Modifier.height(slots.album), textAlign = TextAlign.Center)
        PlaylistLoadedValue(playlist.subtitle) { subtitle ->
            Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp,
                modifier = if (slots == null) Modifier else Modifier.height(slots.subtitle),
                lineHeight = if (slots == null) androidx.compose.ui.unit.TextUnit.Unspecified else 18.sp,
                maxLines = if (slots == null) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center)
        }
        // 曲数与播放量一行并排（学 Coda 详情页）；播放量缺失/为 0 的音源只显示曲数，不显示「0 次播放」。
        val trackCount = playlist.count.takeIf { it > 0 } ?: playlist.tracks.size
        if (trackCount > 0) Text(
            if (playlist.playCount > 0) "$trackCount 首歌曲 · ${formatPlayCount(playlist.playCount)} 次播放" else "$trackCount 首歌曲",
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, textAlign = TextAlign.Center,
        )
        if (showPlaybackActions) PlaylistPlaybackActions(sort, playlist.tracks.isNotEmpty() || playlist.count > 0, onPlay, onShuffle, onSort, playlist.source)
        if (showDescription) PlaylistDescription(playlist.description, fixedLayout, playlist.isSourceAlbum)
    }
}

@Composable
internal fun PlaylistPlaybackActions(
    sort: PlaylistSort,
    hasTracks: Boolean,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onSort: (PlaylistSort) -> Unit,
    source: MusicSource,
) {
    val pageActions = LocalPlaylistPagination.current
    val busy = pageActions?.playBusy == true
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    fun confirmHaptic() = haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.Confirm)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            Modifier.widthIn(max = 380.dp).fillMaxWidth().padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilledIconButton(
                onClick = { confirmHaptic(); onShuffle() }, enabled = hasTracks && !busy, modifier = Modifier.size(48.dp), shape = CircleShape,
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface),
            ) { Icon(Icons.Default.Shuffle, contentDescription = "随机播放") }
            Button(
                onClick = { confirmHaptic(); onPlay() }, enabled = hasTracks && !busy, modifier = Modifier.weight(1f).heightIn(min = 48.dp), shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.onSurface, contentColor = MaterialTheme.colorScheme.surface),
            ) {
                if (busy) {
                    CircularProgressIndicator(Modifier.size(20.dp), color = MaterialTheme.colorScheme.surface, strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("加载中", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                } else {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("播放", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            }
            MainSourcePlaylistSortButton(sort, onSort)
        }
        // 播放/补页失败不再静默吞进 entry.error：就近显示在按钮下方。
        pageActions?.entry?.error?.takeIf { it.isNotBlank() }?.let { message ->
            Text(message, color = MaterialTheme.colorScheme.error, fontSize = 12.sp,
                textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 380.dp).fillMaxWidth())
        }
    }
}

/** 播放量按 Coda 的口径折算：不足万显示原数；万级/亿级保留一位小数，尾数 .0 去掉（如 2亿、1万）。 */
internal fun formatPlayCount(playCount: Long): String = when {
    playCount < 10_000L -> playCount.toString()
    playCount < 100_000_000L -> scaledPlayCount(playCount, 10_000L) + "万"
    else -> scaledPlayCount(playCount, 100_000_000L) + "亿"
}

private fun scaledPlayCount(value: Long, divisor: Long): String {
    val tenths = (value * 10 + divisor / 2) / divisor
    val whole = tenths / 10
    val fraction = tenths % 10
    return if (fraction == 0L) whole.toString() else "$whole.$fraction"
}

@Composable
internal fun PlaylistDescription(description: String, showInDialog: Boolean, album: Boolean = false,
    centered: Boolean = false) {
    PlaylistLoadedValue(description) { displayed ->
        PlaylistDescriptionContent(displayed, showInDialog, album, centered)
    }
}

@Composable
private fun PlaylistDescriptionContent(description: String, showInDialog: Boolean, album: Boolean,
    centered: Boolean) {
    var expanded by rememberSaveable(description) { mutableStateOf(false) }
    var overflows by remember(description) { mutableStateOf(false) }
    val slots = LocalTabletPlaylistTextSlots.current
    val reveal = rememberPlaylistDescriptionReveal(expanded && !showInDialog, description)
    // 收起动画期间仍按全文排版，动画结束才切回两行省略。
    val fullLayout = !showInDialog && (expanded || reveal.opened)
    Column(Modifier.fillMaxWidth().padding(bottom = 20.dp)) {
        // 简介内容变化时直接到位，只有点“更多／收起”才把下面的歌曲平滑挤开。
        key(description) {
            Text(
                description, fontSize = 15.sp, lineHeight = 23.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = if (showInDialog) Modifier else Modifier.playlistDescriptionReveal(reveal, fullLayout),
                maxLines = if (fullLayout) Int.MAX_VALUE else 2,
                minLines = if (slots == null) 1 else 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = if (centered) TextAlign.Center else TextAlign.Start,
                // 只在真正两行排版时判断是否超出，收起途中的全文排版不能把“更多”藏掉。
                onTextLayout = { if (!expanded && !fullLayout) overflows = it.hasVisualOverflow },
            )
        }
        Box(Modifier.align(Alignment.End).then(if (slots == null) Modifier else Modifier.height(slots.more))) {
            if (overflows || expanded) {
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "收起" else "更多", color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
    if (showInDialog) {
        GlassReadingWindow(expanded, if (album) "专辑简介" else "歌单简介", description) { expanded = false }
    }
}

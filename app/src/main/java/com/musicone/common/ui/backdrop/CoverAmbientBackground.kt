package com.musicone

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import kotlin.math.abs

/**
 * 全局「背景跟随歌曲封面」：照松果 CoverAmbientGlass 的 coverAmbientPageBackground 构成——
 * 对角三色线性渐变（base→hue→base，base = hue×0.92）叠三团径向光晕，不是纯色填充。
 * hue 由封面取色后按松果 artworkBackgroundColor 归一化为深色氛围色，文字走浅色
 * （与松果一致：氛围页恒深底浅字，不随系统深浅模式翻转）。
 * 切歌颜色过渡用松果 SongMotionDurations.COLOR = 160ms、Optical = LinearEasing。
 * 未开启/无当前歌曲时为 null，各页面回退系统背景。
 */
internal val LocalCoverAmbientHue = compositionLocalOf<Color?> { null }

/** 松果 coverAmbientHue：已够深的色原样用，其余归一化；取色失败回退松果默认深青。 */
internal fun coverAmbientHue(source: Color): Color {
    if (source == Color.Unspecified || !source.red.isFinite() || !source.green.isFinite() ||
        !source.blue.isFinite() || source.alpha < .01f) return Color(0xFF1D4348)
    val peak = maxOf(source.red, source.green, source.blue)
    if (peak < .015f) return Color(0xFF1D4348)
    return if (source.luminance() <= .10f && peak <= .72f) source
    else artworkBackgroundColor(source)
}

/** 松果 StageVisualSupport.artworkBackgroundColor：饱和度×0.82（上限 .72），亮度归一到感知亮度约 .07。 */
internal fun artworkBackgroundColor(source: Color): Color {
    val hsl = artworkHsl(source)
    val saturation = (hsl[1] * .82f).coerceIn(0f, .72f)
    val target = .070f + hsl[2] * .016f
    var low = 0f
    var high = .8f
    repeat(14) {
        val middle = (low + high) / 2f
        if (Color.hsl(hsl[0], saturation, middle).luminance() < target) low = middle else high = middle
    }
    return Color.hsl(hsl[0], saturation, (low + high) / 2f)
}

/** 松果 StageVisualSupport.artworkHsl。 */
internal fun artworkHsl(color: Color): FloatArray {
    val hi = maxOf(color.red, color.green, color.blue)
    val lo = minOf(color.red, color.green, color.blue)
    val delta = hi - lo
    val light = (hi + lo) / 2f
    if (delta < .0001f) return floatArrayOf(0f, 0f, light)
    val saturation = delta / (1f - abs(2f * light - 1f)).coerceAtLeast(.0001f)
    val sector = when (hi) {
        color.red -> (color.green - color.blue) / delta
        color.green -> (color.blue - color.red) / delta + 2f
        else -> (color.red - color.green) / delta + 4f
    }
    return floatArrayOf((sector * 60f + 360f) % 360f, saturation, light)
}

/** 松果 coverAmbientBase。 */
internal fun coverAmbientBase(hue: Color): Color =
    Color(hue.red * .92f, hue.green * .92f, hue.blue * .92f)

/** 松果 coverAmbientPageBackground 的绘制本体，参数原样。 */
internal fun DrawScope.drawCoverAmbient(hue: Color) {
    val base = coverAmbientBase(hue)
    val wash = Brush.linearGradient(listOf(base, hue, base),
        start = Offset.Zero, end = Offset(size.width * .7f, size.height))
    val topLight = Brush.radialGradient(listOf(hue.copy(alpha = .10f), Color.Transparent),
        center = Offset(size.width * .04f, size.height * .08f), radius = size.width * 1.12f)
    val colorPool = Brush.radialGradient(listOf(hue.copy(alpha = .23f), Color.Transparent),
        center = Offset(size.width * 1.07f, size.height * .46f), radius = size.width * 1.0f)
    val lowerLight = Brush.radialGradient(listOf(hue.copy(alpha = .12f), Color.Transparent),
        center = Offset(size.width * .05f, size.height * .86f), radius = size.width * .92f)
    drawRect(wash); drawRect(topLight); drawRect(colorPool); drawRect(lowerLight)
}

internal fun Modifier.coverAmbientPageBackground(hue: Color?): Modifier {
    if (hue == null) return this
    return drawWithCache { onDrawBehind { drawCoverAmbient(hue) } }
}

/**
 * 页面不透明底色的统一入口：全局封面背景开启时画同一套氛围渐变，
 * 否则回退主题背景。所有全屏页面都走这里，避免某一页还是旧底色。
 */
@Composable
internal fun Modifier.pageAmbientBackground(): Modifier {
    val hue = LocalCoverAmbientHue.current
    return if (hue != null) coverAmbientPageBackground(hue)
    else background(MaterialTheme.colorScheme.background)
}

/** 当前歌曲封面取色 → 氛围 hue；开关关或无歌曲返回 null（回退系统背景）。 */
@Composable
internal fun rememberCoverAmbientHue(track: MusicTrack?): Color? {
    val enabled = ExperiencePreferences.options.coverAmbientBackground
    val bitmap by rememberArtworkBitmap(track?.artworkUrl.takeIf { enabled })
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
    // 封面位图未到时先用曲目自带占位色顶上，不让背景先掉回系统底色再跳色。
    val placeholder = track?.let { lerp(Color(it.artworkStart), Color(it.artworkEnd), .5f) }
    val target = if (enabled && track != null) coverAmbientHue(sampled ?: placeholder ?: Color.Unspecified)
        else null
    val animated by animateColorAsState(
        target ?: Color.Unspecified,
        tween(durationMillis = 160, easing = LinearEasing),
        label = "封面氛围背景",
    )
    return if (target == null) null else animated
}

/**
 * 氛围背景开启时全页切浅色字（松果氛围页同款：深底 + 浅 ink），
 * 复用 SourceBackdropForeground 的可读色覆写值；结构恒定，开关切换不重组子树。
 */
@Composable
internal fun CoverAmbientForeground(hue: Color?, content: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val parentContentColor = LocalContentColor.current
    val colors = if (hue == null) scheme else scheme.copy(
        surface = Color(0xFF1D1F23),
        surfaceVariant = Color(0xFF303238),
        surfaceContainer = Color(0xFF1D1F23),
        surfaceContainerHigh = Color(0xFF303238),
        onBackground = Color.White,
        onSurface = Color.White,
        onSurfaceVariant = Color.White.copy(alpha = .78f),
    )
    MaterialTheme(colorScheme = colors) {
        CompositionLocalProvider(
            LocalContentColor provides if (hue == null) parentContentColor else Color.White,
            LocalPreAmbientColorScheme provides scheme,
            LocalPreAmbientContentColor provides parentContentColor,
            content = content,
        )
    }
}

/** 叠在氛围渐变之上的整页 Surface：开启时透明透出同一套渐变（不重画、不接缝），关闭时原主题底色。 */
@Composable
internal fun ambientTransparentOrBackground(): Color =
    if (LocalCoverAmbientHue.current != null) Color.Transparent
    else MaterialTheme.colorScheme.background

/** 氛围覆写前的原始配色，供豁免页面（歌单页）恢复自己的观感。 */
internal val LocalPreAmbientColorScheme = compositionLocalOf<ColorScheme?> { null }
internal val LocalPreAmbientContentColor = compositionLocalOf<Color?> { null }

/**
 * 歌单页豁免全局封面氛围：保持 0.4.04 苹果式自有封面取色背景，
 * 同时恢复氛围覆写前的配色与字色，不被全局浅色字影响。
 */
@Composable
internal fun CoverAmbientExempt(content: @Composable () -> Unit) {
    val scheme = LocalPreAmbientColorScheme.current
    if (scheme == null) { content(); return }
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(
            LocalCoverAmbientHue provides null,
            LocalContentColor provides (LocalPreAmbientContentColor.current ?: scheme.onSurface),
            content = content,
        )
    }
}

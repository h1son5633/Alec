package com.musicone

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.*

/**
 * 首批网络内容与页面挂载各自有入场进度，已显示的内容不因返回而重播。
 * [mounted] 为 false 时数据先到不播淡入、直接置满，挂载后不再多淡一遍；
 * 挂载后才到的数据仍走原 300ms 淡入。默认 true 保持歌手/专辑页原行为。
 */
@Composable
internal fun rememberEntityDataEntrance(ready: Boolean, mounted: Boolean = true):
    Animatable<Float, androidx.compose.animation.core.AnimationVector1D> {
    val progress = remember { Animatable(if (ready) 1f else 0f) }
    LaunchedEffect(ready, mounted) {
        if (ready) {
            if (mounted) progress.animateTo(1f, musicMotion(300)) else progress.snapTo(1f)
        }
    }
    return progress
}

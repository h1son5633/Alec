package com.musicone

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb

internal object ArtworkColorSampler {
    const val GRID_SIDE = 3

    /**
     * 先把封面缩到 48px（双线性缩放本身就是面积平均），再对 3×3 每格做整格平均：
     * 比原来每格只取中心 1 个像素更准（不被噪点/文字笔画带偏），
     * 且像素一次性批量读出，不再逐点 getPixel。缩小图用完即回收。
     */
    fun sampleBitmap(artwork: Bitmap): IntArray {
        val side = 48
        // 硬件位图不能读像素，先拷一份软件位图（与卡片取色同一处理）。
        val readable = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
            artwork.config == Bitmap.Config.HARDWARE) artwork.copy(Bitmap.Config.ARGB_8888, false) ?: artwork
            else artwork
        val scaled = if (readable.width == side && readable.height == side) readable
            else Bitmap.createScaledBitmap(readable, side, side, true)
        try {
            val pixels = IntArray(side * side)
            scaled.getPixels(pixels, 0, side, 0, 0, side, side)
            val cell = side / GRID_SIDE
            return IntArray(GRID_SIDE * GRID_SIDE) { index ->
                val left = index % GRID_SIDE * cell
                val top = index / GRID_SIDE * cell
                var red = 0L; var green = 0L; var blue = 0L; var alpha = 0L
                for (y in top until top + cell) for (x in left until left + cell) {
                    val pixel = pixels[y * side + x]
                    alpha += android.graphics.Color.alpha(pixel)
                    red += android.graphics.Color.red(pixel)
                    green += android.graphics.Color.green(pixel)
                    blue += android.graphics.Color.blue(pixel)
                }
                val count = cell * cell
                android.graphics.Color.argb(
                    (alpha / count).toInt(), (red / count).toInt(),
                    (green / count).toInt(), (blue / count).toInt(),
                )
            }
        } finally {
            if (scaled !== readable) scaled.recycle()
            if (readable !== artwork) readable.recycle()
        }
    }

    fun placeholder(identity: ArtworkIdentity): IntArray = IntArray(GRID_SIDE * GRID_SIDE) { index ->
        val x = index % GRID_SIDE
        val y = index / GRID_SIDE
        lerp(Color(identity.start), Color(identity.end), (x + y).toFloat() / ((GRID_SIDE - 1) * 2)).toArgb()
    }
}

/** 真实封面显示前就缓存 3×3 九个颜色，播放页转场只读取现成采样。 */
internal object ArtworkColorFieldRepository {
    // 每条只是 9 个颜色整数，128 条也占不了多少内存，少算几次重复取色。
    private val cache = object : LruCache<ArtworkIdentity, IntArray>(128) {}

    fun peek(identity: ArtworkIdentity): IntArray? = synchronized(cache) { cache.get(identity) }

    fun prepare(identity: ArtworkIdentity, artwork: Bitmap?): IntArray? {
        artwork ?: return null
        peek(identity)?.let { return it }
        val field = ArtworkColorSampler.sampleBitmap(artwork)
        synchronized(cache) {
            cache.get(identity)?.let { return it }
            cache.put(identity, field)
        }
        return field
    }
}

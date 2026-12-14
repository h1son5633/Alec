package com.musicone

private val LEGACY_ALBUM_ARTWORK_URL = Regex(
    "^https?://(?:y\\.gtimg\\.cn|y\\.qq\\.com)/music/photo_new/T002R\\d+x\\d+M000([A-Za-z0-9]+)\\.jpg(?:\\?.*)?$",
    RegexOption.IGNORE_CASE,
)

/** 兼容历史专辑封面缓存，在同一旧专辑标识的等价地址间重试。 */
internal fun artworkDownloadCandidates(imageUrl: String): List<String> {
    val legacyAlbumId = LEGACY_ALBUM_ARTWORK_URL.matchEntire(imageUrl)?.groupValues?.getOrNull(1)
        ?: return listOf(imageUrl)
    return listOf(
        imageUrl,
        "https://y.qq.com/music/photo_new/T002R500x500M000$legacyAlbumId.jpg",
        "https://y.gtimg.cn/music/photo_new/T002R300x300M000$legacyAlbumId.jpg",
        "https://y.qq.com/music/photo_new/T002R300x300M000$legacyAlbumId.jpg",
    ).distinct()
}

private val QQ_SIZED_ARTWORK_URL = Regex(
    "^(https?://(?:y\\.gtimg\\.cn|y\\.qq\\.com)/music/photo_new/T00\\d)R(\\d+)x\\d+(M000[A-Za-z0-9]+\\.jpg(?:\\?.*)?)$",
    RegexOption.IGNORE_CASE,
)

/**
 * 按显示档位向 CDN 要同尺寸的图，而不是下原图再本地缩小：
 * 网易云 music.126.net 支持 ?param=宽y高 服务端缩略图；QQ 封面地址自带 R<宽>x<高> 尺寸段，
 * 换成不小于需求的最小已知档（300/500/800）。只在能真正变小时才改写，其余返回 null 走原图；
 * 改写后的地址下载失败时，调用方仍会按原地址重试。
 */
internal fun artworkSizedUrl(imageUrl: String, maxSide: Int): String? {
    val uri = runCatching { java.net.URI.create(imageUrl) }.getOrNull() ?: return null
    val host = uri.host?.lowercase() ?: return null
    if (host.endsWith("music.126.net") && maxSide in 1..768) {
        if (uri.rawQuery?.contains("param=") == true) return null
        val separator = if ('?' in imageUrl) "&" else "?"
        return "$imageUrl${separator}param=${maxSide}y$maxSide"
    }
    val match = QQ_SIZED_ARTWORK_URL.matchEntire(imageUrl) ?: return null
    val current = match.groupValues[2].toIntOrNull() ?: return null
    val bucket = when {
        maxSide <= 300 -> 300
        maxSide <= 500 -> 500
        else -> 800
    }
    if (bucket >= current) return null
    return "${match.groupValues[1]}R${bucket}x$bucket${match.groupValues[3]}"
}

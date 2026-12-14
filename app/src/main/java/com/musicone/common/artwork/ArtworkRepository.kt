package com.musicone

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.File
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

internal object ArtworkRepository {
    private const val MAX_ARTWORK_SIDE = 768
    /** 封面分档：列表行小图（52dp）/ 常规行与小卡（62~64dp）/ 中卡（80dp、头像），详情与播放页仍用 768。 */
    const val THUMBNAIL_MAX_SIDE = 192
    const val SMALL_MAX_SIDE = 256
    const val MEDIUM_MAX_SIDE = 384
    private const val LOG_TAG = "MusicOneArtwork"
    // 内存缓存按堆内存定：取 maxMemory 的 1/8，夹在 16~64MB。原固定 16MB 只装得下约 13 张
    // 768 封面（RGB_565 约 1.1MB/张），歌单来回滚就反复淘汰重解码；64MB 上限防低内存机被挤爆，
    // 16MB 下限保证小堆设备不比原来更差。分档后小图一张约 72KB，命中率提升更明显。
    private val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 8 / 1024).toInt().coerceIn(16 * 1024, 64 * 1024),
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }
    private val locks = ConcurrentHashMap<String, Mutex>()
    // 网络并发上限：同一时刻最多 6 张封面在下载，滚动刷出一屏行时不再瞬间打满连接与带宽；
    // 磁盘命中不占名额。预取另有更严的 2 路上限（见 prefetch），不会把可见行挤到后面。
    private val downloadLimit = Semaphore(6)
    private val prefetchLimit = Semaphore(2)
    fun clearMemory() { synchronized(cache) { cache.evictAll() }; ArtistAvatarCache.clear() }

    fun peek(imageUrl: String?, maxSide: Int = MAX_ARTWORK_SIDE): Bitmap? {
        val source = imageUrl.normalizedArtworkUrl() ?: return null
        val key = memoryKey(source, maxSide)
        return synchronized(cache) { cache.get(key) }
    }

    /** 跨尺寸借图：精确尺寸档没有时，借任意已缓存尺寸（取最大的一张）当首帧，精确图随后由 load 换上。 */
    fun peekAnySize(imageUrl: String?): Bitmap? {
        val source = imageUrl.normalizedArtworkUrl() ?: return null
        return synchronized(cache) {
            cache.snapshot().entries
                .filter { it.key.endsWith("|$source") }
                .maxByOrNull { it.value.byteCount }
                ?.value
        }
    }

    /** 首次歌单展示只准备已有缓存，不等待网络，也不强制刷新。 */
    suspend fun cached(imageUrl: String?, context: android.content.Context, maxSide: Int = MAX_ARTWORK_SIDE): Bitmap? {
        val source = imageUrl.normalizedArtworkUrl() ?: return null
        peek(source, maxSide)?.let { return it }
        return withContext(Dispatchers.IO) {
            val disk = MusicDiskCache.get(context)
            val bytes = disk.read(diskKey(source, maxSide)) ?: disk.read("artwork:$source")
            val bitmap = bytes?.let { decodeArtwork(it, maxSide) }
            if (bitmap != null) {
                bitmap.prepareToDraw()
                return@withContext synchronized(cache) {
                    val key = memoryKey(source, maxSide)
                    cache.get(key) ?: bitmap.also { cache.put(key, it) }
                }
            }
            bitmap
        }
    }

    suspend fun load(
        imageUrl: String?,
        forceRefresh: Boolean = false,
        maxSide: Int = MAX_ARTWORK_SIDE,
    ): Bitmap? {
        val source = imageUrl.normalizedArtworkUrl() ?: return null
        val key = memoryKey(source, maxSide)
        if (!forceRefresh) synchronized(cache) { cache.get(key) }?.let { return it }
        val lock = locks.getOrPut(key) { Mutex() }
        return lock.withLock {
            if (!forceRefresh) synchronized(cache) { cache.get(key) }?.let { return@withLock it }
            val bitmap = withContext(Dispatchers.IO) {
                if (source.startsWith("file:")) {
                    loadLocalFile(source, maxSide)
                } else {
                    val disk = MusicDiskCache.available()
                    val stored = if (forceRefresh) null
                        else disk?.read(diskKey(source, maxSide)) ?: disk?.read("artwork:$source")
                    stored?.let { decodeArtwork(it, maxSide) }
                        ?: downloadLimit.withPermit {
                            download(source, maxSide, artworkPlainHttpFallback(imageUrl, source))
                        }
                }
            }
            if (bitmap != null) synchronized(cache) { cache.put(key, bitmap) }
            locks.remove(key, lock)
            bitmap
        }
    }

    private fun loadLocalFile(imageUrl: String, maxSide: Int): Bitmap? = runCatchingCancellable {
        val uri = URI.create(imageUrl)
        decodeArtwork(File(uri).readBytes(), maxSide)
    }.onFailure { error ->
        Log.w(LOG_TAG, "本地背景加载失败", error)
    }.getOrNull()

    private fun download(imageUrl: String, maxSide: Int, plainHttpFallback: String? = null): Bitmap? {
        var lastFailure: Throwable? = null
        (listOfNotNull(artworkSizedUrl(imageUrl, maxSide)) + artworkDownloadCandidates(imageUrl) +
                listOfNotNull(plainHttpFallback)).distinct().forEach { candidate ->
            val bitmap = runCatchingCancellable { downloadCandidate(candidate, maxSide, imageUrl) }
                .onFailure { lastFailure = it }
                .getOrNull()
            if (bitmap != null) return bitmap
            if (lastFailure == null) lastFailure = IOException("图片内容无法解码")
        }
        val uri = runCatching { URI.create(imageUrl) }.getOrNull()
        Log.w(LOG_TAG, "封面加载失败：${uri?.host.orEmpty()}${uri?.path.orEmpty()}", lastFailure)
        return null
    }

    /** 备用地址下载的图片也按原始键写入磁盘缓存，下次直接命中。 */
    private fun downloadCandidate(imageUrl: String, maxSide: Int, cacheUrl: String): Bitmap? {
        val uri = URI.create(imageUrl)
        return uri.toURL().openConnection().apply {
            connectTimeout = 8_000
            readTimeout = 12_000
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) MusicOne/0.1")
            if (uri.host?.endsWith("music.126.net") == true || uri.host?.endsWith("music.163.com") == true) {
                setRequestProperty("Referer", "https://music.163.com/")
            }
            if (uri.host?.endsWith("gtimg.cn") == true ||
                uri.host?.endsWith("y.qq.com") == true && uri.path.startsWith("/music/photo_new/")) {
                setRequestProperty("Referer", "https://y.qq.com/")
            }
        }.getInputStream().use { input ->
            val bytes = input.readBytes()
            decodeArtwork(bytes, maxSide)?.also { MusicDiskCache.available()?.write(diskKey(cacheUrl, maxSide), bytes) }
        }
    }

    private fun decodeArtwork(bytes: ByteArray, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxSide * 2) sample *= 2
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        val largestSide = maxOf(decoded.width, decoded.height)
        if (largestSide <= maxSide) return decoded
        val ratio = maxSide.toFloat() / largestSide
        val scaled = Bitmap.createScaledBitmap(
            decoded,
            (decoded.width * ratio).toInt().coerceAtLeast(1),
            (decoded.height * ratio).toInt().coerceAtLeast(1),
            true,
        )
        if (scaled !== decoded) decoded.recycle()
        return scaled
    }

    /**
     * 预热/邻近预取：只补内存里没有的图，最多 2 路并行且仍受下载总上限约束，
     * 可见行自己的加载永远优先。失败静默，行真正显示时会按原链路重试。
     */
    suspend fun prefetch(imageUrls: List<String?>, maxSide: Int) = coroutineScope {
        imageUrls.mapNotNull { it.normalizedArtworkUrl() }.distinct()
            .filter { peek(it, maxSide) == null }
            .map { url ->
                async(Dispatchers.IO) {
                    prefetchLimit.withPermit {
                        runCatchingCancellable { load(url, maxSide = maxSide)?.prepareToDraw() }
                    }
                }
            }.awaitAll()
        Unit
    }

    // 磁盘键带尺寸档：小图字节不能冒充大图存进同一键，否则播放页会解出糊图。
    // 旧键 artwork:<url> 只读不写，存量缓存继续可用。
    private fun diskKey(source: String, maxSide: Int): String = "artwork:$maxSide:$source"

    private fun memoryKey(source: String, maxSide: Int): String = "$maxSide|$source"
}

@Composable
internal fun rememberArtworkBitmap(
    imageUrl: String?,
    refreshKey: Any? = null,
    maxSide: Int = 768,
): State<Bitmap?> {
    val context = LocalContext.current.applicationContext
    val policy = LocalArtworkEntrancePolicy.current
    return produceState(
        initialValue = ArtworkRepository.peek(imageUrl, maxSide) ?: ArtworkRepository.peekAnySize(imageUrl),
        key1 = imageUrl.normalizedArtworkUrl(),
        key2 = refreshKey to maxSide,
        key3 = policy.loadingAllowed to policy.cacheOnly,
    ) {
        // 已在内存中的图片直接显示；磁盘读取、下载和解码等待局部入场结束。
        if (!policy.loadingAllowed) return@produceState
        if (policy.cacheOnly) {
            value = ArtworkRepository.cached(imageUrl, context, maxSide)
            return@produceState
        }
        // 先准备磁盘缓存，避免冷启动时背景图因初始化竞态重新走网络。
        withContext(Dispatchers.IO) { MusicDiskCache.get(context) }
        value = ArtworkRepository.load(imageUrl, forceRefresh = refreshKey != null, maxSide = maxSide)
    }
}

private fun String?.normalizedArtworkUrl(): String? = this
    ?.trim()
    ?.takeIf(String::isNotBlank)
    ?.let { url -> if (url.keepsPlainHttp()) url else url.replaceFirst(PLAIN_HTTP, "https://") }

private val PLAIN_HTTP = Regex("^http://", RegexOption.IGNORE_CASE)

/**
 * 公网图片统一升级为 https；局域网、本机和自带端口的地址（自建服务器常见）通常只有 http，保持原样。
 */
internal fun String.keepsPlainHttp(): Boolean {
    if (!PLAIN_HTTP.containsMatchIn(this)) return false
    val uri = runCatching { URI.create(this) }.getOrNull() ?: return false
    if (uri.port != -1) return true
    val host = uri.host?.trim('[', ']')?.lowercase() ?: return false
    return host == "localhost" || '.' !in host && ':' !in host ||
        host.endsWith(".local") || host.endsWith(".lan") || host.endsWith(".home.arpa") || host.isPrivateAddress()
}

private fun String.isPrivateAddress(): Boolean {
    if (':' in this) return this == "::1" || startsWith("fc") || startsWith("fd") || startsWith("fe80")
    val parts = split('.').map { it.toIntOrNull() ?: return false }
    if (parts.size != 4) return false
    val (a, b) = parts
    return a == 10 || a == 127 || a == 192 && b == 168 || a == 172 && b in 16..31 ||
        a == 169 && b == 254 || a == 100 && b in 64..127
}

/** 由 http 升级来的公网地址在 https 失败时退回原地址，兼容只开 http 的公网服务器。 */
internal fun artworkPlainHttpFallback(original: String?, normalized: String): String? =
    original?.trim()?.takeIf { PLAIN_HTTP.containsMatchIn(it) && it != normalized }

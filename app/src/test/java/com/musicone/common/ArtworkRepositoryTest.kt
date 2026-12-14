package com.musicone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtworkRepositoryTest {
    @Test
    fun qqAlbumArtworkHasEquivalentCdnFallbacks() {
        val candidates = artworkDownloadCandidates(
            "https://y.gtimg.cn/music/photo_new/T002R500x500M000003kZmTJ2kUUNc.jpg",
        )

        assertEquals(4, candidates.size)
        assertTrue(candidates.all { "003kZmTJ2kUUNc" in it })
        assertTrue(candidates.any { "T002R300x300" in it })
        assertTrue(candidates.any { it.startsWith("https://y.qq.com/") })
    }

    @Test
    fun neteaseArtworkRequestsThumbnailByTier() {
        assertEquals(
            "https://p1.music.126.net/cover.jpg?param=192y192",
            artworkSizedUrl("https://p1.music.126.net/cover.jpg", 192),
        )
        // 已带 param 或要大图（背景 1600）时不改写，走原图。
        assertNull(artworkSizedUrl("https://p1.music.126.net/cover.jpg?param=800y800", 192))
        assertNull(artworkSizedUrl("https://p1.music.126.net/cover.jpg", 1600))
    }

    @Test
    fun qqArtworkShrinksToNearestKnownTierOnly() {
        val url = "https://y.gtimg.cn/music/photo_new/T002R500x500M000003kZmTJ2kUUNc.jpg"
        assertEquals(
            "https://y.gtimg.cn/music/photo_new/T002R300x300M000003kZmTJ2kUUNc.jpg",
            artworkSizedUrl(url, 192),
        )
        // 需求不小于现有尺寸时不放大、不改写。
        assertNull(artworkSizedUrl(url, 500))
        assertNull(artworkSizedUrl(url, 768))
        assertNull(artworkSizedUrl("https://example.com/cover.jpg", 192))
    }

    @Test
    fun unrelatedArtworkKeepsItsOnlyAddress() {
        val url = "https://example.com/cover.jpg"
        assertEquals(listOf(url), artworkDownloadCandidates(url))
    }
}

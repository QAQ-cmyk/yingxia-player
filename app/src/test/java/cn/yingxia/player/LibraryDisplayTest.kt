package cn.yingxia.player

import cn.yingxia.player.core.VideoId
import cn.yingxia.player.core.VideoItem
import cn.yingxia.player.core.matchesLibraryQuery
import cn.yingxia.player.ui.matchesSearch
import cn.yingxia.player.ui.useVideoRows
import org.junit.Assert.*
import org.junit.Test

class LibraryDisplayTest {
    @Test fun normalPhonesKeepGridWhileNarrowWindowsUseRows() {
        assertFalse(useVideoRows(320f, 1f))
        assertFalse(useVideoRows(405f, 1.35f))
        assertTrue(useVideoRows(320f, 1.35f))
        assertTrue(useVideoRows(360f, 1.5f))
        assertTrue(useVideoRows(280f, 1f))
    }

    @Test fun searchAcceptsPastedTextAndFolderInitials() {
        assertTrue(matchesLibraryQuery("日落", "sunset.mp4", "旅行", "　日落 "))
        assertTrue(matchesLibraryQuery("日落", "sunset.mp4", "旅行", " LX "))
        assertFalse(matchesLibraryQuery("日落", "sunset.mp4", "旅行", "不存在"))
        assertFalse(matchesLibraryQuery("日落", "sunset.mp4", "旅行", "!!!"))
    }

    @Test fun searchUsesDisplayedFolderAndOriginalName() {
        val video = VideoItem(VideoId("demo"), "content://demo", "sunset.mp4", "Original", "documents",
            10_000, 1234, source = "document", displayName = "日落")
        fun VideoItem.matches(text: String) = matchesSearch(text, "手动添加", "相册分享")
        assertTrue(video.matches("sdtj"))
        assertTrue(video.matches("Original"))
        assertTrue(video.matches("sunset"))
        assertFalse(video.matches("相册分享"))
        assertTrue(video.copy(source = "share").matches("相册分享"))
    }
}

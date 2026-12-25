package cn.yingxia.player

import cn.yingxia.player.core.*
import cn.yingxia.player.data.BackupTooLargeException
import cn.yingxia.player.data.LibraryBackup
import cn.yingxia.player.data.LocalFileManager
import cn.yingxia.player.data.mediaPermissions
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

class PlaybackRulesTest {
    @Test fun timestampsSupportSecondsAndClockFormatsWithoutOverflow() {
        assertEquals(0L, PlaybackRules.parseTimestamp("0", 5000))
        assertEquals(75000L, PlaybackRules.parseTimestamp(" 75 ", 75000))
        assertEquals(75000L, PlaybackRules.parseTimestamp("1：15", 75000))
        assertEquals(3723000L, PlaybackRules.parseTimestamp("1:02:03", 4000000))
        assertEquals(3660000L, PlaybackRules.parseTimestamp("61:00", 4000000))
        for (bad in listOf("", "-1", "0:60", "1:60:00", "1::2", ":30", "2:", "0:0:0:0", "99", "9999999999999999")) {
            assertNull(bad, PlaybackRules.parseTimestamp(bad, 75000))
        }
        assertNull(PlaybackRules.parseTimestamp("0", 0))
    }

    @Test fun unwatchedRequiresVisibleAndNoRecordedPlay() {
        val clip = VideoItem(VideoId("x"), "", "", "", "", 10000, 1)
        assertTrue(PlaybackRules.unwatched(clip))
        assertFalse(PlaybackRules.unwatched(clip.copy(positionMs = 1000)))
        assertFalse(PlaybackRules.unwatched(clip.copy(lastPlayedAt = 100)))
        assertFalse(PlaybackRules.unwatched(clip.copy(hidden = true)))
        assertFalse(PlaybackRules.unwatched(clip.copy(accessible = false)))
    }

    @Test fun supportedSpeedsAndTemporaryBoostNeverSlowPlayback() {
        assertEquals(listOf(.25f, .5f, .75f, 1f, 1.25f, 1.5f, 2f, 3f), PlaybackRules.speeds)
        assertEquals(listOf(1.5f, 2f, 2.5f, 3f, 4f), PlaybackRules.holdSpeeds)
        for (base in PlaybackRules.speeds) {
            for (hold in PlaybackRules.holdSpeeds) {
                assertTrue(PlaybackRules.temporarySpeed(base, hold) >= base)
            }
        }
        assertEquals(3f, PlaybackRules.temporarySpeed(3f, 2f))
        assertEquals(4f, PlaybackRules.temporarySpeed(3f, 4f))
        assertEquals(2.5f, PlaybackRules.holdSpeed(2.5f))
        assertEquals(2f, PlaybackRules.holdSpeed(Float.NaN))
        assertEquals(1f, PlaybackRules.speed(Float.NaN))
    }

    @Test fun boostSpeedForSlideStepsAcrossHoldSpeedsWithoutSlowingBase() {
        assertEquals(2f, PlaybackRules.boostSpeedForSlide(1f, 2f, 0))
        assertEquals(1.5f, PlaybackRules.boostSpeedForSlide(1f, 2f, -1))
        assertEquals(1.5f, PlaybackRules.boostSpeedForSlide(1f, 2f, -5))
        assertEquals(2.5f, PlaybackRules.boostSpeedForSlide(1f, 2f, 1))
        assertEquals(3f, PlaybackRules.boostSpeedForSlide(1f, 2f, 2))
        assertEquals(4f, PlaybackRules.boostSpeedForSlide(1f, 2f, 3))
        assertEquals(4f, PlaybackRules.boostSpeedForSlide(1f, 2f, 9))
        // Never drops below base speed when base is already fast
        assertEquals(2f, PlaybackRules.boostSpeedForSlide(2f, 1.5f, -2))
        assertEquals(2.5f, PlaybackRules.boostSpeedForSlide(2f, 1.5f, 1))
        assertEquals(3f, PlaybackRules.boostSpeedForSlide(3f, 2f, 0))
        assertEquals(4f, PlaybackRules.boostSpeedForSlide(3f, 2f, 1))
    }
    @Test fun seekAndResumeHandleEmptyCompletedAndOutOfRangeMedia() {
        assertEquals(0L, PlaybackRules.seek(-400, 20_000))
        assertEquals(20_000L, PlaybackRules.seek(Long.MAX_VALUE, 20_000))
        assertEquals(0L, PlaybackRules.seek(1000, -1))
        assertEquals(0L, PlaybackRules.resume(17_000, 20_000))
        assertEquals(10_000L, PlaybackRules.resume(10_000, 20_000))
    }
    @Test fun loopRejectsEqualReversedNegativeAndOutsideEndpoints() {
        assertFalse(PlaybackRules.validLoop(LoopRange(1000, 1000), 20_000))
        assertFalse(PlaybackRules.validLoop(LoopRange(2000, 1000), 20_000))
        assertFalse(PlaybackRules.validLoop(LoopRange(-1, 1000), 20_000))
        assertFalse(PlaybackRules.validLoop(LoopRange(1000, 21_000), 20_000))
        assertFalse(PlaybackRules.validLoop(LoopRange(1000, 1499), 20_000))
        assertTrue(PlaybackRules.validLoop(LoopRange(1000, 1500), 20_000))
    }
    @Test fun queuesStopOrWrapAndHandleRemovedCurrentVideo() {
        val a = VideoId("a"); val b = VideoId("b"); val queue = listOf(a, b)
        assertEquals(b, PlaybackRules.next(queue, a, RepeatMode.SEQUENCE))
        assertNull(PlaybackRules.next(queue, b, RepeatMode.SEQUENCE))
        assertEquals(a, PlaybackRules.next(queue, b, RepeatMode.ALL))
        assertEquals(b, PlaybackRules.next(queue, b, RepeatMode.ONE))
        assertNull(PlaybackRules.next(emptyList(), a, RepeatMode.SEQUENCE))
        assertNull(PlaybackRules.next(queue, VideoId("removed"), RepeatMode.ALL))
    }
    @Test fun portraitVerticalDragCannotBecomeASeekOrVolumeGesture() {
        assertEquals(GestureMode.PENDING, chooseDrag(5f, 100f, 10f, false, true))
        assertEquals(GestureMode.SEEK, chooseDrag(-100f, 5f, 10f, false, true))
        assertEquals(GestureMode.BRIGHTNESS, chooseDrag(5f, -100f, 10f, true, true))
        assertEquals(GestureMode.VOLUME, chooseDrag(5f, 100f, 10f, true, false))
        assertEquals(GestureMode.PENDING, chooseDrag(50f, 50f, 10f, true, false))
    }
    @Test fun sortCoversSizeTimeAndPinyinName() {
        fun clip(name: String, added: Long = 0, played: Long = 0, size: Long = 0) =
            VideoItem(VideoId(name), "content://v", name, "文件夹", "k", 1_000, size, addedAt = added, lastPlayedAt = played)
        val items = listOf(clip("北京", added = 2, played = 1, size = 20), clip("阿里", added = 9, played = 8, size = 5), clip("zebra", added = 3, played = 4, size = 50))
        assertEquals(listOf("阿里", "zebra", "北京"), SortOrder.NEWEST.apply(items).map { it.name })
        assertEquals(listOf("北京", "zebra", "阿里"), SortOrder.OLDEST.apply(items).map { it.name })
        assertEquals(listOf("阿里", "zebra", "北京"), SortOrder.RECENT_PLAY.apply(items).map { it.name })
        assertEquals(listOf("zebra", "北京", "阿里"), SortOrder.SIZE_DESC.apply(items).map { it.name })
        assertEquals(listOf("阿里", "北京", "zebra"), SortOrder.SIZE_ASC.apply(items).map { it.name })
        val ascending = SortOrder.NAME_ASC.apply(items).map { it.name }
        assertEquals(ascending.asReversed(), SortOrder.NAME_DESC.apply(items).map { it.name })
        assertTrue(ascending.indexOf("阿里") < ascending.indexOf("北京"))
    }
    @Test fun searchMatchesSubstringsAndPinyinInitials() {
        assertTrue(matchesLibraryQuery("啤酒花", "beer.mp4", "电影", "酒花"))
        assertTrue(matchesLibraryQuery("啤酒花", "beer.mp4", "电影", "pjh"))
        assertTrue(matchesLibraryQuery("Notes", "readme.mp4", "旅行", "旅行"))
        assertFalse(matchesLibraryQuery("啤酒花", "beer.mp4", "电影", "zzz"))
        assertEquals(270, quarterTurn(-90))
    }
    @Test fun backupRoundTripKeepsFavoritesProgressAndSettingsWithoutVideoBytes() {
        val video = VideoItem(VideoId("ms:1"), "content://media/1", "啤酒花.mp4", "电影", "k", 1_000, 20, favorite = true, positionMs = 4_000, displayName = "花")
        val settings = UserSettings(theme = ThemeMode.DARK, touchGuard = true, sort = SortOrder.NAME_ASC)
        val text = LibraryBackup.export(listOf(video), settings)
        assertFalse(text.contains("ftyp"))
        assertFalse(text.contains("webdav"))
        assertFalse(text.contains("\"rotation\""))
        assertFalse(text.contains("\"mirrored\""))
        val older = """{"kind":"yingxia-backup","version":1,"settings":{"theme":"DARK","speed":1,"holdSpeed":2,"subtitleScale":1.25,"sort":"NAME_ASC","touchGuard":true},"records":[{"id":"ms:1","uri":"content://media/1","name":"啤酒花.mp4","sizeBytes":20,"favorite":true,"positionMs":4000,"lastPlayedAt":0,"displayName":"花","rotation":90,"mirrored":true,"cropBars":true}]}"""
        val parsed = LibraryBackup.parse(older)
        assertEquals(1, parsed.records.size)
        assertTrue(parsed.records.single().cropBars)
        assertTrue(parsed.settings.touchGuard)
        val plan = LibraryBackup.plan(listOf(video), LibraryBackup.parse(text))
        assertEquals(ThemeMode.DARK, plan.settings.theme)
        assertTrue(plan.settings.touchGuard)
        assertEquals(1, plan.matched.size)
        assertEquals(4_000, plan.matched[0].positionMs)
        assertTrue(plan.matched[0].favorite)
        assertEquals(0, plan.skipped)
        assertEquals(1, LibraryBackup.plan(emptyList(), LibraryBackup.parse(text)).skipped)
    }
    @Test fun backupImportRejectsOversizedStreamsWithoutReadingAll() {
        val exact = "映匣".toByteArray(Charsets.UTF_8)
        assertEquals("映匣", LibraryBackup.readBoundedUtf8(ByteArrayInputStream(exact), maxBytes = exact.size))

        var bytesRead = 0
        val endless = object : InputStream() {
            override fun read(): Int { bytesRead++; return 'a'.code }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val n = minOf(len, 4096)
                b.fill('a'.code.toByte(), off, off + n)
                bytesRead += n
                return n
            }
        }
        try {
            LibraryBackup.readBoundedUtf8(endless, maxBytes = 8 * 1024)
            fail("Expected BackupTooLargeException")
        } catch (_: BackupTooLargeException) {
            assertTrue("Should abort right after exceeding limit", bytesRead <= 16 * 1024)
        }
    }
    @Test fun duplicateGroupsNeedTwoCopiesOfTheSameKey() {
        fun clip(name: String, size: Long = 1) = VideoItem(VideoId(name), "content://$name", name, "文件夹", "k", 1, size)
        val a = clip("a", 500); val b = clip("b", 900); val c = clip("c", 500); val d = clip("d", 0)
        val groups = duplicateGroups(listOf(a to "h", b to "other", c to "h"))
        assertEquals(1, groups.size)
        assertEquals(setOf("a", "c"), groups.single().map { it.name }.toSet())
        assertTrue(duplicateGroups(listOf(a to "only")).isEmpty())
        val candidates = duplicateCandidateIds(listOf(a, b, c, d))
        assertEquals(setOf(a.id, c.id, d.id), candidates)
        assertFalse(b.id in candidates)
    }
    @Test fun permissionRequestsMatchAndroid8_13_14_16() {
        assertArrayEquals(arrayOf("android.permission.READ_EXTERNAL_STORAGE"), mediaPermissions(26))
        assertArrayEquals(arrayOf("android.permission.READ_MEDIA_VIDEO"), mediaPermissions(33))
        val selected = arrayOf("android.permission.READ_MEDIA_VIDEO", "android.permission.READ_MEDIA_VISUAL_USER_SELECTED")
        assertArrayEquals(selected, mediaPermissions(34)); assertArrayEquals(selected, mediaPermissions(36))
    }
    @Test fun folderNamesCannotEscapeSelectedDirectory() {
        listOf("学习", "课程 01", "旅行.2026").forEach { assertTrue(LocalFileManager.validFolderName(it)) }
        listOf("", "  ", "..", "../Movies", "a\\b", "a:b", "a\nb", "x".repeat(61)).forEach {
            assertFalse(it, LocalFileManager.validFolderName(it))
        }
    }
}

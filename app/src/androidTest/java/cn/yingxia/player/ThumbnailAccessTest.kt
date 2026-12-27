package cn.yingxia.player

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import cn.yingxia.player.core.VideoId
import cn.yingxia.player.core.VideoItem
import cn.yingxia.player.ui.Thumbnail
import org.junit.Rule
import org.junit.Test
import java.io.File

class ThumbnailAccessTest {
    @get:Rule val ui = createComposeRule()

    @Test fun sameUriLosesCoverWhenAccessChangesAndReloadsAfterGrant() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = instrument.targetContext
        val dir = File(context.filesDir, "test-media").apply { mkdirs() }
        val file = File.createTempFile("cover", ".mp4", dir)
        try {
            instrument.context.assets.open("fixture.mp4").use { input -> file.outputStream().use { input.copyTo(it) } }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fixture-provider", file)
            val item = VideoItem(VideoId("cover"), uri.toString(), file.name, "", "", 10_000, file.length())
            val video = mutableStateOf(item)
            ui.setContent { Thumbnail(video.value, Modifier.size(160.dp, 90.dp)) }
            fun awaitImage() = ui.waitUntil(10_000) {
                ui.onAllNodesWithTag("thumbnail-image").fetchSemanticsNodes().isNotEmpty()
            }
            awaitImage()
            ui.runOnIdle { video.value = item.copy(accessible = false) }
            ui.onNodeWithTag("thumbnail-image").assertDoesNotExist()
            ui.runOnIdle { video.value = item }
            awaitImage()
            ui.runOnIdle { video.value = item.copy(source = "ktor-remote") }
            ui.onNodeWithTag("thumbnail-image").assertDoesNotExist()
        } finally {
            file.delete()
        }
    }
}

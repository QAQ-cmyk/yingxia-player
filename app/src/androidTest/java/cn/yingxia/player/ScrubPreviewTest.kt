package cn.yingxia.player

import android.view.ViewGroup
import android.widget.SeekBar
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.content.FileProvider
import androidx.core.view.descendants
import androidx.test.platform.app.InstrumentationRegistry
import cn.yingxia.player.core.PlayerCommand
import cn.yingxia.player.ui.durationText
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class ScrubPreviewTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun thumb(): Int = ui.runOnIdle {
        (ui.activity.window.decorView as ViewGroup).descendants.filterIsInstance<SeekBar>().single().progress
    }

    @Test fun videoDragPreviewsBeforeReleaseAndOnlyCommitsOnUp() = runBlocking {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = instrument.targetContext
        val graph = (context.applicationContext as YingXiaApplication).graph
        val file = File.createTempFile("scrub", ".mp4", File(context.filesDir, "test-media").apply { mkdirs() })
        instrument.context.assets.open("fixture.mp4").use { input -> file.outputStream().use { input.copyTo(it) } }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fixture-provider", file)
        val video = graph.repository.importVideo(uri.toString())
        val player = graph.player
        val frame = ui.onNodeWithTag("player-frame")
        try {
            player.execute(PlayerCommand.Open(video.id, listOf(video.id), 0, false)).getOrThrow()
            ui.waitUntil(15000) { player.state.value.isPlaying }
            player.execute(PlayerCommand.Pause).getOrThrow()
            player.execute(PlayerCommand.Seek(8000)).getOrThrow()
            ui.waitUntil(5000) { player.state.value.positionMs == 8000L }
            val original = thumb()
            frame.performTouchInput {
                down(center)
                moveTo(center.copy(x = width * .73f))
            }
            val forward = thumb()
            assertTrue("Thumb must advance while the finger is down", forward > original)
            val time = ui.onNodeWithTag("time-button")
            time.assertTextContains(durationText(10000), substring = true)
            assertEquals(8000L, player.state.value.positionMs)
            frame.performTouchInput { moveTo(center.copy(x = width * .27f)) }
            assertTrue("Reversing the drag must also move the thumb back", thumb() < original)
            time.assertTextContains(durationText(5000), substring = true)
            assertEquals(8000L, player.state.value.positionMs)
            frame.performTouchInput { cancel() }
            assertEquals(original, thumb())
            time.assertTextContains(durationText(8000), substring = true)
            assertEquals(8000L, player.state.value.positionMs)
            frame.performTouchInput {
                down(center)
                moveTo(center.copy(x = width * .73f))
                up()
            }
            ui.waitUntil(5000) { player.state.value.positionMs in 10000L..10999L }
            assertEquals(forward, thumb())
            assertFalse(player.state.value.isPlaying)

            player.execute(PlayerCommand.Play).getOrThrow()
            ui.waitUntil(9000) { ui.onAllNodesWithTag("seek-bar").fetchSemanticsNodes().isEmpty() }
            frame.performTouchInput {
                down(center)
                moveTo(center.copy(x = width * .82f))
            }
            ui.onNodeWithTag("seek-bar").assertIsDisplayed()
            val held = thumb()
            kotlinx.coroutines.delay(550)
            assertEquals("Playback ticks must not overwrite the held preview", held, thumb())
            assertTrue(player.state.value.isPlaying)
            frame.performTouchInput { cancel() }
            assertTrue(player.state.value.isPlaying)
        } finally {
            player.execute(PlayerCommand.Close)
            graph.repository.forgetEncryptedSource(video)
            file.delete()
        }
        Unit
    }
}

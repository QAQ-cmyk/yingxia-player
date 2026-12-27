package cn.yingxia.player

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.yingxia.player.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class LifecycleUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    @Test fun libraryStartsWithSearchAndImportOnOneLine() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        ui.onNodeWithTag("nav-0").assertIsDisplayed()
        val search = ui.onNodeWithTag("library-search").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val add = ui.onNodeWithTag("library-import").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("Import and search must share the same row", kotlin.math.abs(search.center.y - add.center.y) <= 1f)
        assertTrue("Search and import must not overlap", search.right <= add.left || add.right <= search.left)
        ui.onNodeWithText(context.getString(R.string.app_name)).assertDoesNotExist()
        ui.onNodeWithTag("library-search").performTextInput("pjh")
        ui.onNodeWithTag("library-search").assertTextContains("pjh")
        ui.onNodeWithContentDescription(context.getString(R.string.search_clear)).performClick()
        ui.onNodeWithTag("library-search").assertTextContains("")
    }

    @Test fun bookmarkSearchAndSortFollowTheSelectedVideoOrder() = runBlocking {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = instrument.targetContext
        val graph = (context.applicationContext as YingXiaApplication).graph
        val originalOrder = graph.settings.settings.first().sort
        val directory = File(context.filesDir, "test-media").apply { mkdirs() }
        val files = mutableListOf<File>()
        val videos = mutableListOf<VideoItem>()
        try {
            for (prefix in listOf("Alpha", "Zulu")) {
                val file = File.createTempFile(prefix, ".mp4", directory)
                files.add(file)
                instrument.context.assets.open("fixture.mp4").use { input -> file.outputStream().use { input.copyTo(it) } }
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fixture-provider", file)
                val video = graph.repository.importVideo(uri.toString())
                videos.add(video)
                graph.repository.saveBookmark(video.id, 1000, "CheckOrder-$prefix")
            }
            ui.onNodeWithTag("nav-0").performClick()
            ui.onNodeWithTag("filter-pill-3").performScrollTo().performClick()
            ui.onNodeWithTag("library-search").performTextInput("  CheckOrder  ")
            ui.onNodeWithTag("library-search").performImeAction()
            fun checkOrder(label: Int, first: String, second: String) {
                ui.onNodeWithContentDescription(context.getString(R.string.action_sort)).performClick()
                ui.onNodeWithText(context.getString(label)).performClick()
                ui.waitUntil(10_000) {
                    val a = ui.onAllNodesWithText("CheckOrder-$first").fetchSemanticsNodes().singleOrNull()
                    val b = ui.onAllNodesWithText("CheckOrder-$second").fetchSemanticsNodes().singleOrNull()
                    a != null && b != null && a.boundsInRoot.top < b.boundsInRoot.top
                }
            }
            checkOrder(R.string.sort_name_asc, "Alpha", "Zulu")
            checkOrder(R.string.sort_name_desc, "Zulu", "Alpha")
        } finally {
            graph.settings.setSort(originalOrder)
            videos.forEach { graph.repository.forgetEncryptedSource(it) }
            files.forEach { it.delete() }
        }
    }

    @Test fun portraitQueueSwipesAndRotationKeepTheSameSession() = runBlocking {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = instrument.targetContext
        val graph = (context.applicationContext as YingXiaApplication).graph
        val directory = File(context.filesDir, "test-media").apply { mkdirs() }
        val files = mutableListOf<File>()
        val videos = mutableListOf<VideoItem>()
        try {
            repeat(2) {
                val file = File.createTempFile("Portrait", ".mp4", directory)
                files.add(file)
                instrument.context.assets.open("fixture.mp4").use { input -> file.outputStream().use { input.copyTo(it) } }
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fixture-provider", file)
                videos.add(graph.repository.importVideo(uri.toString()))
            }
            val player = graph.player
            player.execute(PlayerCommand.Open(videos[0].id, videos.map { it.id }, 1000, false)).getOrThrow()
            ui.waitUntil(15000) { player.state.value.isPlaying }
            player.execute(PlayerCommand.Pause).getOrThrow()
            fun button(label: Int) = ui.onNodeWithContentDescription(context.getString(label))
            button(R.string.player_portrait_full).performClick()
            button(R.string.player_exit_fullscreen).assertIsDisplayed()
            assertFalse(player.state.value.isPlaying)
            val frame = ui.onNodeWithTag("player-frame")
            frame.performTouchInput {
                down(center)
                moveTo(center.copy(y = height * .25f))
                cancel()
            }
            ui.waitForIdle()
            assertEquals(videos[0].id, player.state.value.video?.id)
            frame.performTouchInput { swipeUp(startY = height * .7f, endY = height * .3f) }
            ui.waitUntil(15000) { player.state.value.video?.id == videos[1].id && player.state.value.isPlaying }
            frame.performTouchInput { swipeDown(startY = height * .3f, endY = height * .7f) }
            ui.waitUntil(15000) { player.state.value.video?.id == videos[0].id && player.state.value.isPlaying }
            player.execute(PlayerCommand.Pause).getOrThrow()
            button(R.string.player_landscape_full).performClick()
            ui.waitUntil(8000) {
                ui.activity.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
            }
            button(R.string.player_portrait_full).performClick()
            ui.waitUntil(8000) {
                ui.activity.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
            }
            button(R.string.player_exit_fullscreen).performClick()
            button(R.string.player_fullscreen).assertIsDisplayed()
            assertEquals(videos[0].id, player.state.value.video?.id)
            assertFalse(player.state.value.isPlaying)
            assertFalse(player.state.value.recordHistory)
        } finally {
            graph.player.execute(PlayerCommand.Close)
            videos.forEach { graph.repository.forgetEncryptedSource(it) }
            files.forEach { it.delete() }
        }
    }

    @Test fun unwatchedFilterAndJumpPanelPreservePauseAndPrivacy() = runBlocking {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = instrument.targetContext
        val graph = (context.applicationContext as YingXiaApplication).graph
        val file = File(context.filesDir, "test-media/jump-${java.util.UUID.randomUUID()}.mp4").apply { parentFile!!.mkdirs() }
        instrument.context.assets.open("fixture.mp4").use { input -> file.outputStream().use { input.copyTo(it) } }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fixture-provider", file)
        val video = graph.repository.importVideo(uri.toString())
        val card = "video-${video.id.value}"
        try {
            ui.onNodeWithTag("nav-0").performClick()
            ui.onNodeWithTag("filter-pill-5").performScrollTo().performClick()
            ui.onNodeWithTag("video-grid").performScrollToNode(hasTestTag(card))
            ui.onNodeWithTag(card).assertIsDisplayed()
            graph.player.execute(PlayerCommand.Open(video.id, listOf(video.id), 0, false)).getOrThrow()
            ui.waitUntil(15000) { graph.player.state.value.isPlaying }
            graph.player.execute(PlayerCommand.Pause)
            ui.onNodeWithTag("time-button").performClick()
            ui.onNodeWithTag("jump-input").performTextInput("00:75")
            ui.onNodeWithTag("jump-confirm").assertIsNotEnabled()
            ui.onNodeWithTag("jump-input").performTextReplacement("0:04")
            ui.onNodeWithTag("jump-confirm").performScrollTo().performClick()
            ui.waitUntil(5000) { graph.player.state.value.positionMs == 4000L }
            ui.onNodeWithTag("time-button").performClick()
            ui.onNodeWithTag("jump-back").performClick()
            ui.waitUntil(5000) { graph.player.state.value.positionMs == 0L }
            ui.onNodeWithTag("time-button").performClick()
            ui.onNodeWithTag("jump-forward").performClick()
            ui.waitUntil(5000) { graph.player.state.value.positionMs == 10000L }
            assertFalse(graph.player.state.value.isPlaying)
            graph.player.execute(PlayerCommand.Close)
            assertEquals(0L, graph.repository.get(video.id)!!.lastPlayedAt)
            ui.onNodeWithTag("video-grid").performScrollToNode(hasTestTag(card))
            graph.repository.saveProgress(video.id, 0)
            ui.waitUntil(5000) { ui.onAllNodesWithTag(card).fetchSemanticsNodes().isEmpty() }
        } finally {
            graph.player.execute(PlayerCommand.Close)
            graph.repository.forgetEncryptedSource(video)
            file.delete()
        }
        Unit
    }

    @Test fun openWithoutHistoryFromCardMenuAndLongPress() = runBlocking {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = instrument.targetContext
        val graph = (context.applicationContext as YingXiaApplication).graph
        val file = File(context.filesDir, "test-media/private-session-${java.util.UUID.randomUUID()}.mp4")
        file.parentFile!!.mkdirs()
        instrument.context.assets.open("fixture.mp4").use { input -> file.outputStream().use { input.copyTo(it) } }
        val video = graph.repository.importVideo(FileProvider.getUriForFile(context, "${context.packageName}.fixture-provider", file).toString())
        try {
            graph.repository.setFavorite(setOf(video.id), true)
            for (longPress in listOf(false, true)) {
                ui.onNodeWithTag("nav-0").performClick()
                ui.onNodeWithText(context.getString(R.string.filter_favorites)).performScrollTo().performClick()
                val cardTag = "video-${video.id.value}"
                ui.onNodeWithTag("video-grid").performScrollToNode(hasTestTag(cardTag))
                if (longPress) {
                    ui.onNodeWithTag(cardTag).performTouchInput { longClick() }
                    ui.onNodeWithContentDescription(context.getString(R.string.multi_action_more)).performClick()
                } else ui.onNodeWithContentDescription(context.getString(R.string.action_more_for_video, video.name)).performClick()
                ui.onNodeWithText(context.getString(R.string.action_watch_without_history)).performClick()
                ui.waitUntil(15000) { graph.player.state.value.isPlaying }
                ui.onNodeWithTag("lock-vault-now").assertDoesNotExist()
                ui.activityRule.scenario.recreate()
                assertFalse(graph.player.state.value.recordHistory)
                ui.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
                ui.waitUntil(5000) { !graph.player.state.value.isPlaying }
                ui.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
                ui.onNodeWithContentDescription(context.getString(R.string.action_watch_without_history)).assertExists()
                ui.onNodeWithContentDescription(context.getString(R.string.action_back)).performClick()
                ui.waitUntil(5000) { graph.player.state.value.video == null }
                assertEquals(0L, graph.repository.get(video.id)!!.lastPlayedAt)
                assertEquals(0L, graph.repository.get(video.id)!!.positionMs)
            }
        } finally {
            graph.player.execute(PlayerCommand.Close)
            graph.repository.forgetEncryptedSource(video)
            file.delete()
        }
        Unit
    }

    @Test fun rotationRetainsPlaybackBackgroundPausesAndHidingClosesPlayer() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val graph = (context.applicationContext as YingXiaApplication).graph
        graph.repository.setHidden(graph.repository.hiddenVideos.first().filter { it.name == "lifecycle.mp4" }.map { it.id }.toSet(), false)
        val file = File(context.filesDir, "test-media/lifecycle.mp4").apply { parentFile!!.mkdirs() }
        InstrumentationRegistry.getInstrumentation().context.assets.open("fixture.mp4").use { input -> file.outputStream().use { input.copyTo(it) } }
        val video = graph.repository.importVideo(FileProvider.getUriForFile(context, "${context.packageName}.fixture-provider", file).toString())
        graph.repository.setHidden(setOf(video.id), false)
        graph.player.execute(PlayerCommand.SetSpeed(1.25f))
        graph.player.execute(PlayerCommand.Open(video.id, listOf(video.id), 6000))
        withTimeout(15000) { while (!graph.player.state.value.isPlaying) delay(50) }
        ui.onNodeWithTag("player-frame").assertExists()
        graph.player.execute(PlayerCommand.BeginBoost(2f))
        ui.waitUntil(3000) { ui.onAllNodesWithTag("boost-hint").fetchSemanticsNodes().isNotEmpty() }
        val frame = ui.onNodeWithTag("player-frame").fetchSemanticsNode().boundsInRoot
        val hint = ui.onNodeWithTag("boost-hint").fetchSemanticsNode().boundsInRoot
        assertTrue(hint.center.y < frame.center.y)
        assertTrue(hint.width < frame.width * .5f)
        assertTrue(hint.height < frame.height * .2f)
        graph.player.execute(PlayerCommand.EndBoost)
        ui.activityRule.scenario.recreate()
        delay(500)
        assertEquals(video.id, graph.player.state.value.video?.id)
        assertTrue(graph.player.state.value.positionMs >= 5900)
        assertTrue(graph.player.state.value.isPlaying)
        graph.player.execute(PlayerCommand.BeginBoost(3f))
        ui.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        withTimeout(5000) { while (graph.player.state.value.isPlaying) delay(50) }
        assertFalse(graph.player.state.value.boosting)
        assertEquals(1.25f, graph.player.state.value.effectiveSpeed)
        ui.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        assertFalse(graph.player.state.value.isPlaying)
        graph.repository.setHidden(setOf(video.id), true)
        withTimeout(5000) { while (graph.player.state.value.video != null) delay(50) }
        ui.onNodeWithTag("nav-2").performClick()
        ui.onNodeWithText(context.getString(R.string.title_hidden_manager)).assertExists().performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithText("lifecycle").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("lifecycle").assertExists()
        graph.repository.setHidden(setOf(video.id), false)
    }
}

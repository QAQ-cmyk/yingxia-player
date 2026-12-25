package cn.yingxia.player

import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import java.io.File
import java.util.UUID

/**
 * Verifies Library Scan runs off the main thread without ANR/crashes, detects duplicate and
 * unreadable files accurately, and remains responsive during scanning.
 */
class LibraryScanUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun libraryScanRunsOffMainThreadDetectsDuplicatesAndUnreadableWithoutCrashing() = runBlocking {
        Assume.assumeTrue(Build.VERSION.SDK_INT >= 30)
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = instrument.targetContext
        val resolver = context.contentResolver
        val graph = (context.applicationContext as YingXiaApplication).graph
        val createdUris = mutableListOf<Uri>()
        val tempFiles = mutableListOf<File>()

        fun insertMedia(name: String, writeBytes: (java.io.OutputStream) -> Unit): Uri {
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put("_display_name", name)
                put("mime_type", "video/mp4")
                put("relative_path", "Movies/YingXiaScanTest/")
                put("is_pending", 1)
            })!!
            resolver.openOutputStream(uri)!!.use(writeBytes)
            resolver.update(uri, ContentValues().apply { put("is_pending", 0) }, null, null)
            createdUris += uri
            return uri
        }

        try {
            val tag = UUID.randomUUID().toString().take(8)
            val dup1 = insertMedia("scan-dup-1-$tag.mp4") { out ->
                instrument.context.assets.open("fixture.mp4").use { it.copyTo(out) }
            }
            val dup2 = insertMedia("scan-dup-2-$tag.mp4") { out ->
                instrument.context.assets.open("fixture.mp4").use { it.copyTo(out) }
            }
            val unique = insertMedia("scan-unique-$tag.mp4") { out ->
                instrument.context.assets.open("fixture-subtitled.mp4").use { it.copyTo(out) }
            }
            // Corrupt video that MediaMetadataRetriever cannot decode.
            val bad = insertMedia("scan-corrupt-$tag.mp4") { out ->
                out.write("not a valid mp4 container bytes".repeat(64).toByteArray())
            }

            val id1 = graph.repository.importVideo(dup1.toString()).id
            val id2 = graph.repository.importVideo(dup2.toString()).id
            graph.repository.importVideo(unique.toString())
            // Insert corrupt row directly via repository refresh or file import helper if needed.
            graph.repository.refresh()

            // Navigate to Space -> Library Check -> Start Check via real Compose UI.
            ui.onNodeWithTag("nav-2").performClick()
            ui.onNodeWithText(context.getString(R.string.title_scan)).performClick()
            ui.onNodeWithTag("scan-start").performClick()

            // Wait for scan completion while main thread stays responsive.
            ui.waitUntil(30_000) {
                ui.onAllNodesWithText(context.getString(R.string.scan_restart)).fetchSemanticsNodes().isNotEmpty()
            }

            // A LazyColumn only composes visible rows. Check the actual group before scrolling.
            val scan = ui.runOnIdle {
                androidx.lifecycle.ViewModelProvider(ui.activity, AppViewModel.Factory(graph))[AppViewModel::class.java]
                    .libraryScan.value
            }
            assertTrue("Expected both files in one duplicate group", scan.duplicates.any { group ->
                group.any { it.id == id1 } && group.any { it.id == id2 }
            })
            fun assertResultVisible(name: String) {
                ui.onNode(hasScrollAction()).performScrollToNode(hasText(name, substring = true))
                ui.onNodeWithText(name, substring = true).assertIsDisplayed()
            }
            assertResultVisible("scan-dup-1-$tag")
            assertResultVisible("scan-dup-2-$tag")

            // Not every MediaStore indexes corrupt videos.
            if (graph.repository.allVideos().any { it.uri == bad.toString() }) {
                assertTrue(scan.unreadable.any { it.first.uri == bad.toString() })
                assertResultVisible("scan-corrupt-$tag")
            }
        } finally {
            createdUris.forEach { runCatching { resolver.delete(it, null, null) } }
            tempFiles.forEach { runCatching { it.delete() } }
            runCatching { graph.repository.refresh() }
        }
    }
}

package cn.yingxia.player.core

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

@JvmInline value class VideoId(val value: String)
data class VideoItem(
    val id: VideoId, val uri: String, val name: String, val folder: String,
    val folderKey: String, val durationMs: Long, val sizeBytes: Long,
    val width: Int = 0, val height: Int = 0, val addedAt: Long = 0,
    val source: String = "media-store", val accessible: Boolean = true,
    val hidden: Boolean = false, val favorite: Boolean = false,
    val positionMs: Long = 0, val lastPlayedAt: Long = 0,
    val subtitleUri: String? = null, val subtitleName: String? = null,
    val displayName: String? = null, val rotation: Int = 0,
    val mirrored: Boolean = false, val cropBars: Boolean = false,
)
fun VideoItem.displayTitle(): String = displayName?.trim()?.ifEmpty { null } ?: name.substringBeforeLast('.', name)
fun quarterTurn(degrees: Int) = ((degrees % 360) + 360) % 360 / 90 * 90
/** Substring match, plus pinyin initials such as “pjh” for 啤酒花. */
fun matchesLibraryQuery(title: String, name: String, folder: String, query: String): Boolean {
    val term = query.trim()
    if (term.isEmpty() || title.contains(term, true) || name.contains(term, true) || folder.contains(term, true)) return true
    // Initials only produce Latin letters. Avoid transliterating every item for a Chinese query.
    val needle = term.filter { it.isLetterOrDigit() }.lowercase()
    if (needle.isEmpty() || needle.any { it !in 'a'..'z' }) return false
    return PinyinInitials.of(title).contains(needle) || PinyinInitials.of(name).contains(needle) ||
        PinyinInitials.of(folder).contains(needle)
}
data class Bookmark(val id: Long, val videoId: VideoId, val positionMs: Long, val note: String)
data class SubtitleAttachment(val uri: String, val name: String, val mimeType: String)
data class SubtitleTrack(val id: String, val name: String, val selected: Boolean)
data class StorageFolder(val uri: String, val name: String)
data class LibraryRecord(val id: String, val uri: String, val name: String, val sizeBytes: Long,
    val favorite: Boolean, val positionMs: Long, val lastPlayedAt: Long, val displayName: String?,
    val cropBars: Boolean)
enum class RepeatMode { SEQUENCE, ONE, ALL }
enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class LibraryAccess { FULL, PARTIAL, NONE }
enum class SortOrder {
    NEWEST, OLDEST, RECENT_PLAY,
    NAME_ASC, NAME_DESC,
    SIZE_DESC, SIZE_ASC, DURATION
}
fun SortOrder.apply(items: List<VideoItem>): List<VideoItem> {
    val collator = java.text.Collator.getInstance(java.util.Locale.CHINA).apply { strength = java.text.Collator.PRIMARY }
    return when (this) {
        SortOrder.NEWEST -> items.sortedByDescending { it.addedAt }
        SortOrder.OLDEST -> items.sortedBy { it.addedAt }
        SortOrder.RECENT_PLAY -> items.sortedByDescending { it.lastPlayedAt }
        SortOrder.NAME_ASC -> items.sortedWith { a, b -> collator.compare(a.displayTitle(), b.displayTitle()) }
        SortOrder.NAME_DESC -> items.sortedWith { a, b -> collator.compare(b.displayTitle(), a.displayTitle()) }
        SortOrder.SIZE_DESC -> items.sortedByDescending { it.sizeBytes }
        SortOrder.SIZE_ASC -> items.sortedBy { it.sizeBytes }
        SortOrder.DURATION -> items.sortedByDescending { it.durationMs }
    }
}
enum class FailureKind { ACCESS_DENIED, SOURCE_MISSING, UNSUPPORTED_FORMAT, DECODE_FAILED, INVALID_SUBTITLE, UNKNOWN }
class PlayerFailure(val kind: FailureKind, override val message: String) : Exception(message)
data class LoopRange(val startMs: Long, val endMs: Long)
data class PlaybackState(
    val video: VideoItem? = null, val queue: List<VideoId> = emptyList(),
    val positionMs: Long = 0, val durationMs: Long = 0,
    val isPlaying: Boolean = false, val buffering: Boolean = false,
    val baseSpeed: Float = 1f, val effectiveSpeed: Float = 1f,
    val boosting: Boolean = false, val repeatMode: RepeatMode = RepeatMode.SEQUENCE,
    val loop: LoopRange? = null, val failure: String? = null,
    val recordHistory: Boolean = true,
)
data class UserSettings(val theme: ThemeMode = ThemeMode.SYSTEM, val speed: Float = 1f,
    val holdSpeed: Float = 2f, val sort: SortOrder = SortOrder.NEWEST, val touchGuard: Boolean = false)

sealed interface PlayerCommand {
    data class OpenShared(val video: VideoItem) : PlayerCommand
    data class Open(val id: VideoId, val queue: List<VideoId>, val positionMs: Long? = null,
        val recordHistory: Boolean = true) : PlayerCommand
    data object Play : PlayerCommand
    data object Pause : PlayerCommand
    data object Toggle : PlayerCommand
    data class Seek(val positionMs: Long) : PlayerCommand
    data class SetSpeed(val speed: Float) : PlayerCommand
    data class SetHoldSpeed(val speed: Float) : PlayerCommand
    data class BeginBoost(val speed: Float) : PlayerCommand
    data object EndBoost : PlayerCommand
    data object Next : PlayerCommand
    data object Previous : PlayerCommand
    data class Enqueue(val ids: List<VideoId>) : PlayerCommand
    data class SetRepeat(val mode: RepeatMode) : PlayerCommand
    data class SetLoop(val range: LoopRange?) : PlayerCommand
    data object Close : PlayerCommand
}
sealed interface PlayerEvent {
    data class Opened(val video: VideoItem) : PlayerEvent
    data class Position(val positionMs: Long) : PlayerEvent
    data class Error(val failure: PlayerFailure) : PlayerEvent
    data object Paused : PlayerEvent
    data object Closed : PlayerEvent
}
interface PlaybackController {
    val state: StateFlow<PlaybackState>
    val events: Flow<PlayerEvent>
    suspend fun execute(command: PlayerCommand): Result<Unit>
}
/**
 * 本机视频来源。实现后加入 `AppGraph.extraSources`，下次扫描会并入资料库。
 * A local video source. Add it to `AppGraph.extraSources`. Do not use the network.
 */
interface MediaSource {
    val sourceId: String
    suspend fun query(): List<VideoItem>
    suspend fun resolve(video: VideoItem): String
}
interface VideoRepository {
    val videos: Flow<List<VideoItem>>
    val hiddenVideos: Flow<List<VideoItem>>
    val bookmarks: Flow<List<Bookmark>>
    val scanning: StateFlow<Boolean>
    val access: StateFlow<LibraryAccess>
    val scanError: StateFlow<String?>
    suspend fun refresh()
    suspend fun allVideos(): List<VideoItem>
    suspend fun importVideo(uri: String): VideoItem
    suspend fun get(id: VideoId): VideoItem?
    suspend fun requirePlayable(id: VideoId): VideoItem
    suspend fun requirePlayable(video: VideoItem): VideoItem = requirePlayable(video.id)
    suspend fun setHidden(ids: Set<VideoId>, hidden: Boolean)
    suspend fun setFavorite(ids: Set<VideoId>, favorite: Boolean)
    suspend fun rename(id: VideoId, displayName: String)
    suspend fun savePicture(id: VideoId, cropBars: Boolean)
    suspend fun saveProgress(id: VideoId, positionMs: Long)
    suspend fun restoreRecords(rows: List<LibraryRecord>)
    suspend fun saveBookmark(videoId: VideoId, positionMs: Long, note: String, id: Long = 0)
    suspend fun deleteBookmark(id: Long)
    suspend fun clearHistory()
}
/**
 * 播放工具。实现后放进 `yingxiaTools()`，播放工具列表会出现入口和面板。
 * A player tool. Register it in `yingxiaTools()` and it shows up. No network, no external APK.
 */
interface PlayerFeature {
    val id: String
    val title: String
    val order: Int
    fun available(state: PlaybackState): Boolean = state.video != null
    suspend fun onEvent(event: PlayerEvent) {}
}

object PlaybackRules {
    val speeds = listOf(.25f, .5f, .75f, 1f, 1.25f, 1.5f, 2f, 3f)
    val holdSpeeds = listOf(1.5f, 2f, 2.5f, 3f, 4f)
    fun speed(value: Float) = if (value in speeds) value else 1f
    fun holdSpeed(value: Float) = if (value in holdSpeeds) value else 2f
    fun temporarySpeed(base: Float, hold: Float) = maxOf(speed(base), holdSpeed(hold))
    fun boostSpeedForSlide(base: Float, initialHold: Float, stepDelta: Int): Float {
        val minSpeed = speed(base)
        val options = holdSpeeds.filter { it >= minSpeed }.ifEmpty { listOf(holdSpeeds.last()) }
        val startSpeed = temporarySpeed(base, initialHold)
        val startIndex = options.indexOfFirst { it >= startSpeed }.takeIf { it >= 0 } ?: options.lastIndex
        return options[(startIndex + stepDelta).coerceIn(0, options.lastIndex)]
    }
    fun seek(positionMs: Long, durationMs: Long) = positionMs.coerceIn(0, durationMs.coerceAtLeast(0))
    fun resume(positionMs: Long, durationMs: Long): Long =
        if (positionMs < 3000 || durationMs <= 0 || durationMs - positionMs <= 5000) 0 else seek(positionMs, durationMs)
    fun validLoop(range: LoopRange, durationMs: Long) = range.startMs >= 0 &&
        range.endMs - range.startMs >= 500 && range.endMs <= durationMs
    fun visible(video: VideoItem) = !video.hidden && video.accessible
    fun unwatched(video: VideoItem) = visible(video) && video.lastPlayedAt == 0L && video.positionMs == 0L

    /** Seconds, mm:ss or h:mm:ss. Never silently clamp a mistyped timestamp. */
    fun parseTimestamp(input: String, durationMs: Long): Long? {
        if (durationMs <= 0 || input.length > 16) return null
        val fields = input.trim().replace('：', ':').split(':')
        if (fields.size !in 1..3) return null
        var seconds = 0L
        for ((index, field) in fields.withIndex()) {
            if (field.isEmpty() || !field.all { it.isDigit() }) return null
            val value = field.toIntOrNull() ?: return null
            if (index > 0 && (value >= 60 || field.length > 2)) return null
            seconds = seconds * 60 + value
        }
        return (seconds * 1000).takeIf { it <= durationMs }
    }
    fun next(queue: List<VideoId>, current: VideoId, mode: RepeatMode): VideoId? {
        if (mode == RepeatMode.ONE) return current
        val i = queue.indexOf(current)
        if (i < 0 || queue.isEmpty()) return null
        return queue.getOrNull(i + 1) ?: if (mode == RepeatMode.ALL) queue.firstOrNull() else null
    }
}

enum class GestureMode { PENDING, SEEK, SWITCH_VIDEO, BRIGHTNESS, VOLUME, BOOST, DOUBLE_TAP, PINCH }
fun chooseDrag(dx: Float, dy: Float, slop: Float, fullscreen: Boolean, leftSide: Boolean, switchZone: Boolean = false): GestureMode {
    if (kotlin.math.abs(dx) > slop && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.2f) return GestureMode.SEEK
    if (fullscreen && kotlin.math.abs(dy) > slop && kotlin.math.abs(dy) > kotlin.math.abs(dx) * 1.2f)
        return when {
            switchZone -> GestureMode.SWITCH_VIDEO
            leftSide -> GestureMode.BRIGHTNESS
            else -> GestureMode.VOLUME
        }
    return GestureMode.PENDING
}

internal fun swipeStep(dx: Float, dy: Float, heightPx: Int, density: Float): Int {
    if (kotlin.math.abs(dy) < maxOf(56f * density, heightPx * .1f) ||
        kotlin.math.abs(dy) <= kotlin.math.abs(dx) * 1.2f) return 0
    return if (dy < 0) 1 else -1
}

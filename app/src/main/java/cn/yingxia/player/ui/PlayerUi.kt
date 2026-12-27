@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package cn.yingxia.player.ui

import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Favorite as FilledFavorite
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.yingxia.player.AppViewModel
import cn.yingxia.player.R
import cn.yingxia.player.core.*
import cn.yingxia.player.playback.Media3VideoSurface
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private data class GestureFeedback(val brightness: Boolean, val text: String)

@Composable fun PlayerPageHost(vm: AppViewModel, settings: UserSettings) {
    val state by vm.graph.player.state.collectAsStateWithLifecycle()
    val isShared = state.video?.source == "share"
    key(isShared) {
        PlayerPage(vm, state, settings)
    }
}

@Composable fun PlayerPage(vm: AppViewModel, state: PlaybackState, settings: UserSettings) {
    val session = remember(vm) { PlayerUiSession.ordinary(vm) }
    PlayerPage(session, state, settings)
}

@Composable fun PlayerPage(vm: PlayerUiSession, state: PlaybackState, settings: UserSettings, onLockVault: (() -> Unit)? = null) {
    val activity = LocalActivity.current ?: return
    val context = LocalContext.current
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var immersive by rememberSaveable { mutableStateOf(false) }
    val fullscreen = immersive || landscape
    val ratio by vm.player.aspectRatio.collectAsStateWithLifecycle()
    val portraitVideo = ratio < 1f
    var controls by rememberSaveable { mutableStateOf(true) }
    var locked by rememberSaveable { mutableStateOf(false) }
    var sheet by rememberSaveable(state.video?.id?.value) { mutableStateOf<String?>(null) }
    var activeSegment by rememberSaveable { mutableIntStateOf(0) } // 0 = Queue, 1 = Bookmarks
    var renaming by remember { mutableStateOf(false) }
    var renameText by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<Long?>(null) }
    var feedback by remember { mutableStateOf<GestureFeedback?>(null) }
    var brightness by remember { mutableFloatStateOf(activity.window.attributes.screenBrightness.takeIf { it >= 0 } ?: .5f) }
    val audio = remember { activity.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val maxVolume = remember { audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    var volume by remember { mutableFloatStateOf(audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVolume) }
    var verticalStart by remember { mutableFloatStateOf(0f) }
    val videos by vm.videos.collectAsStateWithLifecycle()
    val allBookmarks by vm.bookmarks.collectAsStateWithLifecycle()
    val video = state.video ?: return
    var zoom by remember(video.id) { mutableFloatStateOf(1f) }
    var panX by remember(video.id) { mutableFloatStateOf(0f) }
    var panY by remember(video.id) { mutableFloatStateOf(0f) }
    var guardDismissed by remember(video.id) { mutableStateOf(false) }
    val shielded = locked || (settings.touchGuard && state.isPlaying && !guardDismissed)
    val shared = video.source == "share"
    // Keep playback order without rescanning the entire library for each queue entry.
    val byId = remember(shared, videos) { if (shared) emptyMap() else videos.associateBy { it.id } }
    val current = byId[video.id] ?: video
    val videoBookmarks = remember(allBookmarks, video.id, shared) {
        if (shared) emptyList() else allBookmarks.filter { it.videoId == video.id }.sortedBy { it.positionMs }
    }
    val remaining by vm.timer.remainingMs.collectAsStateWithLifecycle()
    val untilEnd by vm.timer.untilEnd.collectAsStateWithLifecycle()
    val latestState by rememberUpdatedState(state)
    val close = {
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        vm.command(PlayerCommand.Close)
    }
    val playRelative = { delta: Int ->
        val queue = state.queue
        val index = queue.indexOf(video.id)
        when {
            index < 0 || queue.isEmpty() -> vm.message(context.getString(R.string.player_no_switchable))
            delta < 0 && index == 0 -> vm.message(context.getString(R.string.player_first_item))
            delta > 0 && index == queue.lastIndex && state.repeatMode != RepeatMode.ALL -> vm.message(context.getString(R.string.player_last_item))
            else -> vm.command(if (delta < 0) PlayerCommand.Previous else PlayerCommand.Next)
        }
    }
    val touchExploration = (activity.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager)?.isTouchExplorationEnabled == true
    fun enterFull(portrait: Boolean) {
        immersive = true
        activity.requestedOrientation = if (portrait) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }
    val toggleFull: () -> Unit = {
        if (fullscreen) {
            immersive = false
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else enterFull(portraitVideo)
    }
    val portraitQueue = fullscreen && !landscape && state.queue.size > 1
    val canSwipe = portraitQueue && zoom <= 1.01f
    BackHandler {
        if (fullscreen) { locked = false; toggleFull() } else close()
    }
    val latestSettings by rememberUpdatedState(settings)
    DisposableEffect(activity) {
        val originalBrightness = activity.window.attributes.screenBrightness
        onDispose {
            activity.window.attributes = activity.window.attributes.apply { screenBrightness = originalBrightness }
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            val systemNight = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            val darkTheme = latestSettings.theme == ThemeMode.DARK || (latestSettings.theme == ThemeMode.SYSTEM && systemNight)
            WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
                show(WindowInsetsCompat.Type.systemBars())
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
            vm.command(PlayerCommand.EndBoost)
        }
    }
    val dark = settings.theme == ThemeMode.DARK || (settings.theme == ThemeMode.SYSTEM && isSystemInDarkTheme())
    SideEffect {
        if (state.isPlaying) activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = !dark && !fullscreen
            if (fullscreen) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
        }
    }
    LaunchedEffect(state.video?.id) { preview = null; controls = true; locked = false; activeSegment = 0 }
    LaunchedEffect(controls, state.isPlaying, sheet, preview != null, touchExploration, video.id, fullscreen, landscape) {
        if (controls && state.isPlaying && sheet == null && preview == null && !touchExploration) { delay(4000); controls = false }
    }
    LaunchedEffect(feedback) { if (feedback != null) { delay(1000); feedback = null } }

    Column(Modifier.fillMaxSize().background(if (fullscreen) Color.Black else MaterialTheme.colorScheme.background)) {
        if (!fullscreen) {
            Spacer(Modifier.fillMaxWidth().background(Color.Black).windowInsetsTopHeight(WindowInsets.statusBars))
        }
        Box(Modifier.fillMaxWidth().background(Color.Black).then(if (fullscreen) Modifier.weight(1f) else Modifier.aspectRatio(16f / 9f)).testTag("player-frame")) {
                Media3VideoSurface(vm.player, current.cropBars, zoom, panX, panY, Modifier.fillMaxSize())
                key(video.id) {
                    AndroidView(factory = { PlayerGestureView(it) }, modifier = Modifier.fillMaxSize(), update = { view ->
                        view.snapshot = { latestState }; view.fullscreen = fullscreen; view.locked = shielded; view.holdSpeed = settings.holdSpeed
                        view.swipeToSwitch = canSwipe
                        view.switchVideo = playRelative
                        view.zoom = zoom; view.panX = panX; view.panY = panY
                        view.onTransform = { next, x, y -> zoom = next; panX = x; panY = y }
                        view.command = vm::command; view.tap = { controls = !controls }; view.preview = { preview = it }
                        view.vertical = { mode, delta, starting ->
                            if (starting) {
                                volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVolume
                                verticalStart = if (mode == GestureMode.BRIGHTNESS) brightness else volume
                            } else {
                                val value = (verticalStart + delta * 1.2f).coerceIn(0f, 1f)
                                if (mode == GestureMode.BRIGHTNESS) {
                                    brightness = value.coerceAtLeast(.02f)
                                    activity.window.attributes = activity.window.attributes.apply { screenBrightness = brightness }
                                    feedback = GestureFeedback(true, context.getString(R.string.player_brightness_value, (brightness * 100).roundToInt()))
                                } else {
                                    volume = value
                                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, (volume * maxVolume).roundToInt(), 0)
                                    feedback = GestureFeedback(false, context.getString(R.string.player_volume_value, (volume * 100).roundToInt()))
                                }
                            }
                        }
                    })
                }
                if (state.buffering && state.failure == null) {
                    CircularProgressIndicator(Modifier.align(Alignment.Center).size(30.dp), color = SlateAccentDark, strokeWidth = 2.5.dp)
                }
                if (state.boosting && preview == null && feedback == null) {
                    Surface(
                        Modifier.align(androidx.compose.ui.BiasAlignment(0f, -.76f)).testTag("boost-hint"),
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = .68f),
                    ) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.PlayArrow, null, tint = SlateAccentDark, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.player_boosting, speedText(state.effectiveSpeed)), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
                if (preview != null || feedback != null) {
                    Surface(Modifier.align(Alignment.Center), shape = CircleShape, color = Color.Black.copy(alpha = .72f)) {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            val hint = when {
                                preview != null -> Icons.Outlined.Schedule
                                feedback?.brightness == true -> Icons.Outlined.LightMode
                                else -> Icons.AutoMirrored.Outlined.VolumeUp
                            }
                            Icon(hint, null, tint = SlateAccentDark, modifier = Modifier.padding(end = 8.dp).size(18.dp))
                            Text(
                                if (preview != null) "${durationText(preview!!)} / ${durationText(state.durationMs)}" else feedback?.text.orEmpty(),
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
                val chrome = !shielded && (controls || !state.isPlaying)
                val edge = if (fullscreen) Modifier.windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)) else Modifier
                FrameVisibility(
                    chrome,
                    Modifier.align(Alignment.TopCenter),
                    fadeIn(motionTween(160)) + slideInVertically(tween(200, easing = FastOutSlowInEasing)) { -it / 4 },
                    fadeOut(motionTween(120)) + slideOutVertically(tween(150, easing = FastOutSlowInEasing)) { -it / 4 },
                ) {
                    Row(
                        Modifier.fillMaxWidth()
                            .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .6f), Color.Transparent)))
                            .then(if (fullscreen) Modifier.statusBarsPadding() else Modifier)
                            .then(edge)
                            .padding(start = 4.dp, end = 6.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PlayerIcon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back), { if (fullscreen) toggleFull() else close() }, size = 22)
                        Text(
                            if (fullscreen) current.displayTitle() else "",
                            Modifier.weight(1f).padding(horizontal = 4.dp),
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!state.recordHistory) Icon(Icons.Outlined.VisibilityOff, stringResource(R.string.action_watch_without_history), tint = Color.White, modifier = Modifier.padding(end = 4.dp).size(17.dp))
                        if (landscape && state.queue.size > 1) {
                            PlayerIcon(Icons.Outlined.SkipPrevious, stringResource(R.string.player_previous), { playRelative(-1) }, size = 20)
                            PlayerIcon(Icons.Outlined.SkipNext, stringResource(R.string.player_next), { playRelative(1) }, size = 20)
                        }
                        // Inline fullscreen follows the clip. The adjacent shortcut offers the other orientation.
                        val toPortrait = if (fullscreen) landscape else !portraitVideo
                        PlayerIcon(
                            if (fullscreen) Icons.Outlined.ScreenRotation else if (toPortrait) Icons.Outlined.StayCurrentPortrait else Icons.Outlined.StayCurrentLandscape,
                            stringResource(if (toPortrait) R.string.player_portrait_full else R.string.player_landscape_full),
                            { enterFull(toPortrait) }, modifier = Modifier.testTag("rotate-screen"), size = 21,
                        )
                        Surface(
                            onClick = { sheet = "speed" },
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = .48f),
                            modifier = Modifier.testTag("speed-button").padding(horizontal = 4.dp).heightIn(min = 28.dp),
                        ) {
                            Box(Modifier.heightIn(min = 28.dp).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
                                Text(speedText(state.baseSpeed), color = Color.White, maxLines = 1, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        PlayerIcon(Icons.Outlined.MoreHoriz, stringResource(R.string.player_tools), { sheet = "tools" }, size = 21)
                    }
                }
                if (portraitQueue && chrome) {
                    Row(
                        Modifier.align(Alignment.BottomCenter).padding(bottom = 62.dp)
                            .background(Color.Black.copy(alpha = .52f), CircleShape),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PlayerIcon(Icons.Outlined.SkipPrevious, stringResource(R.string.player_previous), { playRelative(-1) }, size = 21)
                        if (canSwipe) Text(
                            stringResource(R.string.player_swipe_hint), color = Color.White, fontSize = 12.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 192.dp),
                        )
                        PlayerIcon(Icons.Outlined.SkipNext, stringResource(R.string.player_next), { playRelative(1) }, size = 21)
                    }
                }
                // Both the surface gesture and the native bar preview without seeking until UP.
                val displayedPosition = preview ?: state.positionMs
                FrameVisibility(
                    chrome || (!shielded && preview != null),
                    Modifier.align(Alignment.BottomCenter),
                    if (preview != null) androidx.compose.animation.EnterTransition.None
                    else fadeIn(motionTween(160)) + slideInVertically(tween(200, easing = FastOutSlowInEasing)) { it / 5 },
                    fadeOut(motionTween(120)) + slideOutVertically(tween(150, easing = FastOutSlowInEasing)) { it / 5 },
                ) {
                    Row(
                        Modifier.fillMaxWidth()
                            .then(edge)
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .68f))))
                            .padding(start = 4.dp, end = 6.dp, top = 12.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PlayerIcon(if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, stringResource(if (state.isPlaying) R.string.player_pause else R.string.player_play), { vm.command(PlayerCommand.Toggle); controls = true }, size = 24)
                        key(video.id) {
                            AndroidView(factory = { CommitSeekBar(it) }, modifier = Modifier.weight(1f).height(48.dp).testTag("seek-bar"), update = {
                                it.durationMs = state.durationMs
                                if (!it.tracking) it.progress = if (state.durationMs > 0) (displayedPosition * it.max / state.durationMs).toInt() else 0
                                it.commit = { target -> vm.command(PlayerCommand.Seek(target)); controls = true }
                                it.preview = { value -> preview = value }
                            })
                        }
                        Box(
                            Modifier.clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = state.durationMs > 0, onClickLabel = stringResource(R.string.player_jump_time)) { sheet = "jump" }
                                .testTag("time-button").heightIn(min = 48.dp).widthIn(max = 144.dp).padding(horizontal = 5.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                listOf(durationText(displayedPosition), durationText(state.durationMs)).joinToString(" / "),
                                color = Color.White, fontSize = 11.sp, maxLines = 2, textAlign = TextAlign.Center,
                            )
                        }
                        PlayerIcon(if (fullscreen) Icons.Outlined.FullscreenExit else Icons.Outlined.Fullscreen, stringResource(if (fullscreen) R.string.player_exit_fullscreen else R.string.player_fullscreen), toggleFull, size = 21)
                    }
                }
                if (fullscreen || settings.touchGuard || locked) Column(Modifier.align(Alignment.CenterStart).then(edge).padding(start = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    PlayerIcon(
                        if (shielded) Icons.Outlined.Lock else Icons.Outlined.LockOpen,
                        stringResource(if (shielded) R.string.player_unlock_screen else R.string.player_lock_screen),
                        {
                            if (shielded) { locked = false; guardDismissed = true } else { locked = true; guardDismissed = false }
                            controls = true
                        },
                        size = 20,
                        filled = true,
                    )
                    if (shielded) Text(stringResource(if (locked) R.string.player_locked_badge else R.string.player_guard_badge), color = Color.White, fontSize = 10.sp, modifier = Modifier.padding(top = 2.dp))
                }
                state.failure?.let { error ->
                    Column(Modifier.align(Alignment.Center).padding(24.dp).background(Color.Black.copy(alpha = .85f), RoundedCornerShape(16.dp)).padding(horizontal = 20.dp, vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(error, color = Color.White, fontSize = 13.sp, textAlign = TextAlign.Center)
                        Row(Modifier.padding(top = 4.dp)) {
                            TextButton(onClick = { vm.command(if (shared) PlayerCommand.OpenShared(video) else PlayerCommand.Open(video.id, state.queue, state.positionMs, state.recordHistory)) }) {
                                Text(stringResource(R.string.action_retry), color = SlateAccentDark)
                            }
                            TextButton(onClick = close) { Text(stringResource(R.string.player_back_to_list), color = Color.White) }
                        }
                    }
                }
                if (onLockVault != null) {
                    TextButton(
                        onClick = onLockVault,
                        modifier = Modifier.align(Alignment.CenterEnd).then(edge).padding(end = 6.dp).heightIn(min = 48.dp).testTag("lock-vault-now"),
                        colors = ButtonDefaults.textButtonColors(contentColor = Color.White, containerColor = Color.Black.copy(alpha = .6f)),
                    ) {
                        Icon(Icons.Outlined.Lock, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.player_lock_vault_short), fontSize = 12.sp)
                    }
                }
            }

            if (!fullscreen) {
                val queue = remember(shared, video, state.queue, byId) {
                    if (shared) listOf(video) else state.queue.mapNotNull(byId::get)
                }
                val untitledBookmark = stringResource(R.string.bookmark_untitled)

                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f).navigationBarsPadding(),
                ) {
                    item(key = "player-meta-capsules", contentType = "header") {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    current.displayTitle(),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (!shared) {
                                    IconButton(onClick = { renameText = current.displayTitle(); renaming = true }, modifier = Modifier.size(48.dp)) {
                                        Icon(Icons.Outlined.Edit, stringResource(R.string.action_rename), tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(17.dp))
                                    }
                                }
                            }
                            val encryptedLabel = stringResource(R.string.player_encrypted_video_label)
                            val noHistoryLabel = stringResource(R.string.action_watch_without_history)
                            val meta = listOfNotNull(
                                if (vm.privateSession) encryptedLabel else video.folderLabel().takeIf { it.isNotBlank() },
                                noHistoryLabel.takeUnless { state.recordHistory },
                                fileSize(video.sizeBytes),
                                if (video.width > 0 && video.height > 0) "${video.width}×${video.height}" else null,
                            ).joinToString(" · ")
                            Text(meta, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)

                            BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                                val minCell = if (LocalConfiguration.current.locales[0].language == "zh") 60.dp else 80.dp
                                val cell = minCell * LocalDensity.current.fontScale
                                val columns = when {
                                    !shared && maxWidth >= cell * 5 -> 5
                                    maxWidth >= cell * 3 -> 3
                                    else -> 2
                                }
                                val width = maxWidth / columns - 1.dp
                                FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = columns, horizontalArrangement = Arrangement.SpaceEvenly) {
                                    if (!shared) {
                                        QuickAction(
                                            width = width,
                                            icon = if (current.favorite) Icons.Filled.FilledFavorite else Icons.Outlined.FavoriteBorder,
                                            label = stringResource(if (current.favorite) R.string.player_favorited else R.string.action_favorite),
                                            active = current.favorite,
                                            onClick = { vm.favorite(setOf(video.id), !current.favorite) },
                                        )
                                        QuickAction(
                                            width = width,
                                            icon = Icons.Outlined.BookmarkBorder,
                                            label = stringResource(R.string.player_shortcut_bookmark),
                                            active = videoBookmarks.isNotEmpty(),
                                            onClick = { sheet = "bookmarks" },
                                        )
                                    }
                                    QuickAction(
                                        width = width,
                                        icon = Icons.Outlined.Loop,
                                        label = stringResource(if (state.loop != null) R.string.player_loop_chip else R.string.feature_loop_title),
                                        active = state.loop != null,
                                        onClick = { sheet = "loop" },
                                    )
                                    QuickAction(
                                        width = width,
                                        icon = Icons.Outlined.Tune,
                                        label = stringResource(R.string.player_tools),
                                        active = remaining > 0,
                                        onClick = { sheet = "tools" },
                                        modifier = Modifier.testTag("player-capsule-tools"),
                                    )
                                    QuickAction(
                                        width = width,
                                        icon = Icons.Outlined.Replay,
                                        label = stringResource(R.string.player_restart),
                                        active = false,
                                        onClick = { vm.command(PlayerCommand.Seek(0)) },
                                    )
                                }
                            }

                            if (remaining > 0) {
                                AssistChip(
                                    onClick = { sheet = "sleep" },
                                    label = { Text(if (untilEnd) stringResource(R.string.player_sleep_until_end_chip) else stringResource(R.string.player_sleep_remaining_chip, durationText(remaining))) },
                                    shape = CircleShape,
                                )
                            }
                        }
                    }

                    // 2. Inline Bookmark Jump Pills (when current video has bookmarks)
                    if (activeSegment == 0 && videoBookmarks.isNotEmpty()) {
                        item(key = "player-inline-bookmarks", contentType = "bookmarks-strip") {
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                videoBookmarks.forEach { bm ->
                                    Surface(
                                        onClick = { vm.command(PlayerCommand.Seek(bm.positionMs)) },
                                        shape = RoundedCornerShape(8.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                    ) {
                                        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Icon(Icons.Outlined.Bookmark, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(13.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text(
                                                "${durationText(bm.positionMs)} ${bm.note.ifBlank { untitledBookmark }}",
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 3. Divider & Segmented Queue / Bookmarks Header
                    item(key = "player-segment-bar", contentType = "segment-header") {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.8.dp)
                            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                                    Row(Modifier.padding(3.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        SegmentPill(
                                            label = "${stringResource(R.string.player_playlist)} ${state.queue.size}",
                                            selected = activeSegment == 0,
                                            dark = dark,
                                            onClick = { activeSegment = 0 },
                                        )
                                        if (!shared) {
                                            SegmentPill(
                                                label = stringResource(R.string.player_tab_bookmarks, videoBookmarks.size),
                                                selected = activeSegment == 1,
                                                dark = dark,
                                                onClick = { activeSegment = 1 },
                                            )
                                        }
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (state.queue.size > 1) {
                                        IconButton(onClick = { playRelative(-1) }, modifier = Modifier.size(48.dp)) {
                                            Icon(Icons.Outlined.SkipPrevious, stringResource(R.string.player_previous), Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        IconButton(onClick = { playRelative(1) }, modifier = Modifier.size(48.dp)) {
                                            Icon(Icons.Outlined.SkipNext, stringResource(R.string.player_next), Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    TextButton(
                                        onClick = { vm.command(PlayerCommand.SetRepeat(RepeatMode.entries[(state.repeatMode.ordinal + 1) % 3])) },
                                        contentPadding = PaddingValues(horizontal = 8.dp),
                                        modifier = Modifier.heightIn(min = 32.dp),
                                    ) {
                                        Icon(if (state.repeatMode == RepeatMode.ONE) Icons.Outlined.RepeatOne else Icons.Outlined.Repeat, null, Modifier.size(15.dp))
                                        Text(" ${stringResource(repeatLabelRes(state.repeatMode))}", fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }

                    // 4. Queue List or Current Video Bookmarks List
                    if (activeSegment == 0) {
                        items(queue, key = { "q:${it.id.value}" }, contentType = { "queue-item" }) { item ->
                            val playing = item.id == video.id
                            val playingBg = if (dark) Color(0xFF151F33) else MaterialTheme.colorScheme.primaryContainer
                            val playingTitle = if (dark) Color(0xFF93C5FD) else MaterialTheme.colorScheme.primary
                            Surface(
                                onClick = { vm.open(item, queue) },
                                shape = RoundedCornerShape(12.dp),
                                color = if (playing) playingBg else MaterialTheme.colorScheme.surfaceContainerLow,
                            ) {
                                Row(Modifier.fillMaxWidth().heightIn(min = 62.dp).padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.width(84.dp).height(48.dp).clip(RoundedCornerShape(8.dp))) {
                                        if (vm.privateSession) {
                                            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                                                Icon(Icons.Outlined.Lock, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                            }
                                        } else if (!shared) {
                                            Thumbnail(item, Modifier.fillMaxSize())
                                        }
                                        if (playing) {
                                            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .45f)), contentAlignment = Alignment.Center) {
                                                Icon(Icons.Outlined.GraphicEq, stringResource(R.string.player_now_playing), tint = Color.White)
                                            }
                                        }
                                    }
                                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                        Text(
                                            item.displayTitle(),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            color = if (playing) playingTitle else MaterialTheme.colorScheme.onSurface,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (playing) FontWeight.SemiBold else FontWeight.Medium,
                                        )
                                        Text(
                                            "${durationText(item.durationMs)} · ${fileSize(item.sizeBytes)}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(top = 2.dp),
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        if (videoBookmarks.isEmpty()) {
                            item(key = "bm-empty", contentType = "empty") {
                                Text(
                                    stringResource(R.string.bookmarks_panel_empty),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(vertical = 12.dp),
                                )
                            }
                        } else {
                            items(videoBookmarks, key = { "bm:${it.id}" }, contentType = { "bookmark-item" }) { bm ->
                                Surface(
                                    onClick = { vm.command(PlayerCommand.Seek(bm.positionMs)) },
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                ) {
                                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(durationText(bm.positionMs), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                        Text(
                                            bm.note.ifBlank { untitledBookmark },
                                            color = MaterialTheme.colorScheme.onSurface,
                                            style = MaterialTheme.typography.bodyMedium,
                                            modifier = Modifier.weight(1f).padding(start = 12.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

    if (sheet != null) ModalBottomSheet(
        onDismissRequest = { sheet = null },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = if (dark) CinemaDarkSurface else MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
            val closeSheet = { sheet = null }
            if (onLockVault != null) {
                TextButton(onClick = onLockVault, modifier = Modifier.align(Alignment.End).padding(end = 12.dp)) {
                    Icon(Icons.Outlined.Lock, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.player_lock_vault_home))
                }
            }
            Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp).padding(bottom = 28.dp)) {
                when (sheet) {
                    "jump" -> JumpToTimePanel(state) { target ->
                        vm.command(PlayerCommand.Seek(target))
                        sheet = null
                        controls = true
                    }
                    "speed" -> {
                        PanelTitle(stringResource(R.string.player_speed_title), stringResource(R.string.player_speed_desc))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            PlaybackRules.speeds.forEach { speed ->
                                FilterChip(
                                    selected = state.baseSpeed == speed,
                                    onClick = { vm.command(PlayerCommand.SetSpeed(speed)) },
                                    label = { Text(speedText(speed)) },
                                    shape = CircleShape,
                                    modifier = Modifier.heightIn(min = 44.dp).testTag("base-speed-${speedText(speed)}"),
                                )
                            }
                        }
                        HorizontalDivider(Modifier.padding(vertical = 16.dp), thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                        Text(stringResource(R.string.settings_hold_speed), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            PlaybackRules.holdSpeeds.forEach { speed ->
                                FilterChip(
                                    selected = settings.holdSpeed == speed,
                                    onClick = { vm.command(PlayerCommand.SetHoldSpeed(speed)) },
                                    label = { Text(speedText(speed)) },
                                    shape = CircleShape,
                                    modifier = Modifier.heightIn(min = 44.dp).testTag("hold-speed-${speedText(speed)}"),
                                )
                            }
                        }
                        Text(stringResource(R.string.player_hold_speed_hint, speedText(settings.holdSpeed)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp))
                    }
                    "tools" -> {
                        PanelTitle(stringResource(R.string.player_tools), stringResource(R.string.player_tools_desc))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(
                                onClick = { sheet = "jump" },
                                enabled = state.durationMs > 0,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Icon(Icons.Outlined.Schedule, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.player_jump_time))
                            }
                            vm.tools.filter { it.feature.available(state) && (!shared || it.feature.id != "bookmarks") }.forEach { tool ->
                                FilledTonalButton(
                                    onClick = { sheet = tool.feature.id },
                                    shape = CircleShape,
                                    modifier = Modifier.heightIn(min = 44.dp),
                                    colors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.primary),
                                ) {
                                    Icon(tool.icon, null, Modifier.size(18.dp)); Text("  ${localizedFeatureTitle(tool.feature)}")
                                }
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        SectionCard(padding = 16.dp, modifier = Modifier.fillMaxWidth()) {
                            if (zoom > 1.01f) OutlinedButton(onClick = { zoom = 1f; panX = 0f; panY = 0f }, shape = CircleShape, modifier = Modifier.padding(bottom = 8.dp).heightIn(min = 44.dp)) { Text(stringResource(R.string.player_reset_zoom)) }
                            if (!shared) ToolSwitch(stringResource(R.string.player_crop_bars), current.cropBars, stringResource(R.string.player_crop_bars_desc)) {
                                vm.savePicture(video.id, it)
                            }
                            HorizontalDivider(Modifier.padding(vertical = 8.dp), thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                            Text(stringResource(R.string.player_repeat_order), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(bottom = 6.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                RepeatMode.entries.forEach { mode -> FilterChip(state.repeatMode == mode, { vm.command(PlayerCommand.SetRepeat(mode)) }, label = { Text(stringResource(repeatLabelRes(mode))) }, shape = CircleShape) }
                            }
                            HorizontalDivider(Modifier.padding(vertical = 8.dp), thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                            val brightnessPct = (brightness * 100).roundToInt()
                            val brightnessState = stringResource(R.string.player_brightness_value, brightnessPct)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.player_brightness), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                Text("$brightnessPct%", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Slider(
                                brightness,
                                { brightness = it.coerceAtLeast(.02f); activity.window.attributes = activity.window.attributes.apply { screenBrightness = brightness } },
                                valueRange = .02f..1f,
                                modifier = Modifier.semantics { stateDescription = brightnessState },
                            )
                            val volumePct = (volume * 100).roundToInt()
                            val volumeState = stringResource(R.string.player_volume_value, volumePct)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.player_volume), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                Text("$volumePct%", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Slider(
                                volume,
                                { volume = it; audio.setStreamVolume(AudioManager.STREAM_MUSIC, (it * maxVolume).roundToInt(), 0) },
                                modifier = Modifier.semantics { stateDescription = volumeState },
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        if (vm.privateSession) {
                            OutlinedButton(onClick = close, shape = CircleShape, modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)) { Icon(Icons.Outlined.Lock, null, Modifier.size(18.dp)); Text("  ${stringResource(R.string.player_return_to_vault)}") }
                        } else if (!shared) {
                            OutlinedButton(onClick = { sheet = null; vm.hide(setOf(video.id), true) }, shape = CircleShape, modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)) { Icon(Icons.Outlined.VisibilityOff, null, Modifier.size(18.dp)); Text("  ${stringResource(R.string.player_hide_current)}") }
                        }
                    }
                    else -> vm.tools.firstOrNull { it.feature.id == sheet }?.panel?.invoke(vm, state, closeSheet)
                }
            }
        }
        if (renaming) RenameVideoDialog(renameText, { renaming = false }) { name ->
            vm.rename(current.id, name); renaming = false
        }
}

@Composable private fun JumpToTimePanel(state: PlaybackState, jump: (Long) -> Unit) {
    var input by remember(state.video?.id) { mutableStateOf("") }
    val target = PlaybackRules.parseTimestamp(input, state.durationMs)
    val invalid = input.isNotBlank() && target == null
    PanelTitle(stringResource(R.string.player_jump_time), stringResource(R.string.player_jump_help, durationText(state.durationMs)))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(
            onClick = { jump((state.positionMs - 10_000).coerceAtLeast(0)) },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("jump-back"),
            contentPadding = PaddingValues(8.dp),
        ) { Text(stringResource(R.string.player_jump_back)) }
        OutlinedButton(
            onClick = { jump((state.positionMs + 10_000).coerceAtMost(state.durationMs)) },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("jump-forward"),
            contentPadding = PaddingValues(8.dp),
        ) { Text(stringResource(R.string.player_jump_forward)) }
    }
    Spacer(Modifier.height(12.dp))
    OutlinedTextField(
        value = input,
        onValueChange = { input = it },
        modifier = Modifier.fillMaxWidth().testTag("jump-input"),
        label = { Text(stringResource(R.string.player_jump_input)) },
        placeholder = { Text(durationText(state.positionMs)) },
        singleLine = true,
        isError = invalid,
        supportingText = { if (invalid) Text(stringResource(R.string.player_jump_invalid)) },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { target?.let(jump) }),
    )
    Button(
        onClick = { target?.let(jump) }, enabled = target != null,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("jump-confirm"),
    ) { Text(stringResource(R.string.player_jump_confirm)) }
}

@Composable private fun QuickAction(
    width: androidx.compose.ui.unit.Dp,
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier.width(width).heightIn(min = 56.dp).clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick).padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(21.dp))
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = tint, textAlign = TextAlign.Center)
    }
}

@Composable private fun SegmentPill(label: String, selected: Boolean, dark: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = if (selected) (if (dark) Color(0xFF232938) else MaterialTheme.colorScheme.surface) else Color.Transparent,
        shadowElevation = if (selected && !dark) 1.dp else 0.dp,
    ) {
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
        )
    }
}

@Composable private fun ToolSwitch(title: String, checked: Boolean, description: String, onChecked: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onChecked)
    }
}

@Composable private fun BoxScope.FrameVisibility(visible: Boolean, modifier: Modifier, enter: androidx.compose.animation.EnterTransition, exit: androidx.compose.animation.ExitTransition, content: @Composable () -> Unit) {
    AnimatedVisibility(visible, modifier, enter, exit) { content() }
}

@Composable internal fun PanelTitle(title: String, description: String) {
    Text(title, style = MaterialTheme.typography.titleLarge)
    Text(description, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp, bottom = 16.dp))
}

private fun repeatLabelRes(mode: RepeatMode) = when (mode) { RepeatMode.SEQUENCE -> R.string.repeat_sequence; RepeatMode.ONE -> R.string.repeat_one; RepeatMode.ALL -> R.string.repeat_all }

@Composable private fun PlayerIcon(icon: ImageVector, label: String, click: () -> Unit, modifier: Modifier = Modifier, size: Int = 24, filled: Boolean = false) {
    IconButton(
        onClick = click,
        modifier = modifier.size(48.dp),
        colors = if (filled) IconButtonDefaults.iconButtonColors(containerColor = Color.Black.copy(alpha = .45f)) else IconButtonDefaults.iconButtonColors(),
    ) {
        Icon(icon, label, tint = Color.White, modifier = Modifier.size(size.dp))
    }
}

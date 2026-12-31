// Films, and music of the locked folder or with "Open in Files". They stop when the app is left or the screen goes off, so the folder can lock itself after a minute.
package files.app.ui

import files.app.data.Trouble
import files.app.data.LockedPlace
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.AndroidExternalSurface
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import files.app.R
import files.app.data.Item
import files.app.data.Kind
import files.app.data.kindOf
import files.app.data.lengthText
import files.app.data.splitName
import files.app.play.Player
import files.app.play.Players
import java.io.IOException
import kotlinx.coroutines.delay

// items: all films, or all songs
@Composable
fun PlayPage(shell: Shell, items: List<Item>, first: Int, onClose: () -> Unit) {
    var number by remember { mutableIntStateOf(first) }
    var hasBars by remember { mutableStateOf(true) }
    DisposableEffect(Unit) {
        // Dark also in the light theme, as with pictures
        val bars = WindowCompat.getInsetsController(shell.activity.window, shell.activity.window.decorView)
        val before = bars.isAppearanceLightStatusBars to bars.isAppearanceLightNavigationBars
        bars.isAppearanceLightStatusBars = false
        bars.isAppearanceLightNavigationBars = false
        onDispose {
            bars.isAppearanceLightStatusBars = before.first
            bars.isAppearanceLightNavigationBars = before.second
        }
    }
    BackHandler(onBack = onClose)
    AppTheme(light = false) {
        // Each one has a player for itself
        key(number) { OneFilm(shell, items, number, hasBars, { hasBars = it }, { number = it }, onClose) }
    }
}

@Composable
private fun OneFilm(shell: Shell, items: List<Item>, number: Int, hasBars: Boolean, onBars: (Boolean) -> Unit, onNumber: (Int) -> Unit, onClose: () -> Unit) {
    val app = shell.app
    val colors = MaterialTheme.colorScheme
    val item = items[number]
    val isFilm = kindOf(item.name) == Kind.VIDEO
    val player = remember { Players.make(app, item, isFilm) }
    var error by remember { mutableStateOf<IOException?>(null) }
    var time by remember { mutableIntStateOf(0) }
    // Goes up with each touch, so the bars stay a little longer
    var touches by remember { mutableIntStateOf(0) }
    DisposableEffect(Unit) { onDispose { player.close() } }
    WhenLocked(app, item) { player.close() }
    LaunchedEffect(Unit) {
        try {
            player.open()
        } catch (e: IOException) {
            error = e
        }
    }
    // Sound without a picture: another app may know this kind of film
    LaunchedEffect(player.isReady) {
        if (isFilm && player.isReady) {
            delay(2_000)
            if (player.size == IntSize.Zero) {
                player.pause()
                error = Trouble(R.string.cant_play)
            }
        }
    }
    LaunchedEffect(player.isPlaying, player.isReady) {
        while (player.isPlaying) {
            time = player.at
            delay(250)
        }
    }
    LaunchedEffect(player.isEnded) {
        if (player.isEnded) {
            time = player.length
            if (isFilm) onBars(true) else if (number < items.lastIndex) onNumber(number + 1)
        }
    }
    // It may be ready only after the app was left. Then it begins when somebody comes back.
    var isShown by remember { mutableStateOf(false) }
    var hasBegun by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { isShown = true }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        isShown = false
        player.pause()
    }
    LaunchedEffect(player.isReady, isShown) {
        if (player.isReady && isShown && !hasBegun) {
            hasBegun = true
            player.play()
        }
    }
    WhenUnplugged { player.pause() }
    val view = LocalView.current
    DisposableEffect(player.isPlaying) {
        // The screen going off would stop it
        view.keepScreenOn = player.isPlaying
        onDispose { view.keepScreenOn = false }
    }
    val reader = LocalContext.current.getSystemService(AccessibilityManager::class.java)
    LaunchedEffect(hasBars, player.isPlaying, touches) {
        if (isFilm && hasBars && player.isPlaying && !reader.isTouchExplorationEnabled) {
            delay(3_500)
            onBars(false)
        }
    }
    val problem = error ?: player.error
    Box(Modifier.fillMaxSize().background(colors.background)) {
        Box(
            Modifier.fillMaxSize().clickable(null, null, onClickLabel = stringResource(if (hasBars) R.string.hide_buttons else R.string.show_buttons)) { if (isFilm) onBars(!hasBars) },
            Alignment.Center,
        ) {
            when {
                problem != null -> FailedPage(shell.wordsFor(problem), Action(stringResource(R.string.open_with)) { shell.openWith(item, choose = true) })
                isFilm -> Film(player, item.place is LockedPlace)
                else -> Text(splitName(item.name).first, Modifier.widthIn(max = 480.dp).padding(SidePadding), colors.onSurface, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
            }
        }
        val isShown = hasBars || !isFilm || problem != null
        AnimatedVisibility(isShown, enter = fadeIn(), exit = fadeOut()) {
            Column(Modifier.fillMaxWidth().background(colors.background).statusBarsPadding().besideCutout()) {
                TopRow {
                    IconAction(R.drawable.ic_back, stringResource(R.string.back), onClose, Modifier.padding(start = 6.dp))
                    Text(if (isFilm) item.name else stringResource(R.string.music), Modifier.weight(1f).padding(start = 6.dp, end = 12.dp).semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                    if (items.size > 1) Caps(stringResource(R.string.found_of, number + 1, items.size), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    MenuAction(R.drawable.ic_more, stringResource(R.string.menu)) { waysOut(shell, item) }
                }
            }
        }
        AnimatedVisibility(isShown && problem == null, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
            Column(Modifier.fillMaxWidth().background(colors.background).navigationBarsPadding().besideCutout().padding(horizontal = 14.dp, vertical = 8.dp)) {
                val length = if (player.isReady) player.length else 0
                val now = lengthText(time.toLong())
                val all = lengthText(length.toLong())
                SeekLine(if (length > 0) time.toFloat() / length else 0f, {
                    touches++
                    time = (it * length).toInt()
                    player.goTo(time)
                }, stringResource(R.string.position), state = stringResource(R.string.found_of_text, now, all))
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text(now, Modifier.widthIn(min = 56.dp).padding(start = 6.dp), colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    Row {
                        if (items.size > 1) IconAction(R.drawable.ic_previous, stringResource(R.string.previous), { onNumber((number - 1).coerceAtLeast(0)) }, enabled = number > 0)
                        IconAction(if (player.isPlaying) R.drawable.ic_pause else R.drawable.ic_play, stringResource(if (player.isPlaying) R.string.pause else R.string.play), {
                            touches++
                            if (player.isPlaying) player.pause() else player.play()
                        }, enabled = player.isReady)
                        if (items.size > 1) IconAction(R.drawable.ic_next, stringResource(R.string.next), { onNumber((number + 1).coerceAtMost(items.lastIndex)) }, enabled = number < items.lastIndex)
                    }
                    Text(all, Modifier.widthIn(min = 56.dp).padding(end = 6.dp), colors.onSurfaceVariant, textAlign = TextAlign.End, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun Film(player: Player, isSecret: Boolean) = BoxWithConstraints(Modifier.fillMaxSize(), Alignment.Center) {
    val film = player.size
    if (film == IntSize.Zero || film.width < 1 || film.height < 1) return@BoxWithConstraints
    val scale = minOf(constraints.maxWidth.toFloat() / film.width, constraints.maxHeight.toFloat() / film.height)
    with(LocalDensity.current) {
        // isSecure: not in screenshots
        AndroidExternalSurface(Modifier.size((film.width * scale).toDp(), (film.height * scale).toDp()), isSecure = isSecret) {
            onSurface { surface, _, _ ->
                player.showOn(surface)
                surface.onDestroyed { player.showOn(null) }
            }
        }
    }
}

// The headphones are gone: not everybody should hear it now
@Composable
private fun WhenUnplugged(action: () -> Unit) {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = action()
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }
}

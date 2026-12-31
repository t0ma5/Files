// Looking at pictures: those of the locked folder and of archives, so no other app gets them, and all others too. Drawn in another process, see DrawService.
package files.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.semantics.selected
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import files.app.data.PhonePlace
import files.app.data.endingOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import files.app.R
import files.app.data.ArchivePlace
import files.app.data.Item
import files.app.data.NeedsPassword
import files.app.pages.Drawer
import files.app.pages.Drawers
import java.io.IOException
import kotlin.math.roundToInt

// Two fingers zoom, and the page below them stands still meanwhile. One finger is only told, so lists still scroll.
fun Modifier.zoomedBy(onZoom: (Float, Offset, Offset) -> Unit, onMove: (Offset) -> Unit): Modifier = composed {
    val zoom by rememberUpdatedState(onZoom)
    val move by rememberUpdatedState(onMove)
    pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(false, PointerEventPass.Initial)
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.count { it.pressed } > 1) {
                    val at = event.calculateCentroid(false)
                    if (at.isSpecified) zoom(event.calculateZoom(), at, event.calculatePan())
                    event.changes.forEach { it.consume() }
                } else {
                    move(event.calculatePan())
                }
            } while (event.changes.any { it.pressed })
        }
    }
}

@Composable
fun PicturesPage(shell: Shell, page: Page.Pictures, onClose: () -> Unit) {
    val drawer = remember { Drawers.make(shell.app) }
    val viewed = remember { Viewed(page.items, page.at) }
    val pager = rememberPagerState(viewed.number) { viewed.items.size }
    var hasBars by remember { mutableStateOf(true) }
    var isZoomed by remember { mutableStateOf(false) }
    val isOnTop = shell.pages.lastOrNull() === page
    DisposableEffect(Unit) { onDispose { drawer.close() } }
    DarkBars(shell, isOnTop)
    BackHandler(onBack = onClose)
    LaunchedEffect(pager.currentPage) { viewed.number = pager.currentPage }
    LookForDeleted(shell, viewed, { shell.close(page) }) { pager.scrollToPage(viewed.number) }
    AppTheme(light = false) {
        val colors = MaterialTheme.colorScheme
        Box(Modifier.fillMaxSize().background(colors.background)) {
            HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1, userScrollEnabled = !isZoomed, key = { viewed.items.getOrNull(it)?.key ?: it }) { i ->
                viewed.items.getOrNull(i)?.let { item -> OnePicture(shell, drawer, item, pager.currentPage == i, isOnTop, { hasBars = !hasBars }) { isZoomed = it } }
            }
            // One was deleted a moment ago
            val item = viewed.items.getOrNull(pager.currentPage) ?: return@Box
            AnimatedVisibility(hasBars, enter = fadeIn(), exit = fadeOut()) {
                Column(Modifier.fillMaxWidth().background(colors.background).statusBarsPadding().besideCutout()) {
                    TopRow {
                        IconAction(R.drawable.ic_back, stringResource(R.string.back), onClose, Modifier.padding(start = 6.dp))
                        Text(item.name, Modifier.weight(1f).padding(start = 6.dp, end = 12.dp).semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                        if (viewed.items.size > 1) Caps(stringResource(R.string.found_of, pager.currentPage + 1, viewed.items.size), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                        MenuAction(R.drawable.ic_more, stringResource(R.string.menu)) { if (hasActions(item)) waysOut(shell, item).filter { it.text == R.string.open_with } else actionsFor(shell, viewed, item) }
                    }
                }
            }
            if (hasActions(item)) {
                AnimatedVisibility(hasBars, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
                    Row(Modifier.fillMaxWidth().background(colors.background).navigationBarsPadding().besideCutout().height(60.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
                        if (item.place is PhonePlace) {
                            val isFavorite = shell.isFavorite(item)
                            IconAction(if (isFavorite) R.drawable.ic_star_filled else R.drawable.ic_star, stringResource(R.string.favorite), { shell.turnFavorite(item) }, Modifier.semantics { selected = isFavorite })
                        }
                        IconAction(R.drawable.ic_share, stringResource(R.string.share), { shell.share(listOf(item)) })
                        IconAction(R.drawable.ic_info, stringResource(R.string.details), { shell.show(Page.Details(listOf(item))) })
                        if (canDelete(item)) IconAction(R.drawable.ic_delete, stringResource(R.string.delete), { shell.deleteViewed(viewed, item) })
                    }
                }
            }
        }
    }
}

@Composable
private fun OnePicture(shell: Shell, drawer: Drawer, item: Item, isInFront: Boolean, isOnTop: Boolean, onTap: () -> Unit, onZoomed: (Boolean) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize().clipToBounds(), Alignment.Center) {
    val width = constraints.maxWidth
    val height = constraints.maxHeight
    var picture by remember { mutableStateOf<ImageBitmap?>(null) }
    var error by remember { mutableStateOf<Exception?>(null) }

    // What a moving one shows now
    var moment by remember { mutableStateOf<ImageBitmap?>(null) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var middle by remember { mutableStateOf(Offset.Zero) }
    WhenLocked(shell.app, item) {
        drawer.close()
        picture = null
        moment = null
    }
    // Sharper as soon as somebody looks closely
    var isLarge by remember { mutableStateOf(false) }
    LaunchedEffect(item, width, height, isLarge) {
        val now = picture
        // It was smaller than the screen, so there is no more to see
        if (isLarge && now != null && now.width < width - 1 && now.height < height - 1) return@LaunchedEffect
        try {
            val factor = if (isLarge) 4 else 1
            picture = shell.reading(item) { drawer.picture(it, width * factor, height * factor) }.asImageBitmap().takeUnless { isGone(shell.app, item) }
        } catch (e: IOException) {
            // So the next try asks again
            if (e is NeedsPassword) (item.place as? ArchivePlace)?.password = null
            if (picture == null) error = e
        } catch (e: SecurityException) {
            if (picture == null) error = e
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(item, width, height, isInFront && isOnTop) {
        if (!isInFront) moment = null
        if (!isInFront || !isOnTop || endingOf(item.name) !in setOf("gif", "webp")) return@LaunchedEffect
        // First the one that stands still, so there is something to see
        snapshotFlow { picture }.first { it != null }
        // Android may end the process while the app is left, so it begins anew after that
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                val number = shell.reading(item) { drawer.openMoving(it, width, height) }
                while (number != 0) {
                    val now = drawer.moving(number)
                    if (isGone(shell.app, item)) break
                    moment = now.picture.asImageBitmap()
                    if (now.wait == 0) break
                    delay(now.wait.toLong())
                }
            } catch (_: IOException) {
                // Then it stands still
            } catch (_: SecurityException) {
            }
        }
    }
    fun fitted(): IntSize = (moment ?: picture)?.let {
        // Small ones are not blown up
        val scale = minOf(width.toFloat() / it.width, height.toFloat() / it.height, 3f)
        IntSize((it.width * scale).roundToInt(), (it.height * scale).roundToInt())
    } ?: IntSize(width, height)
    fun change(by: Float, at: Offset, move: Offset) {
        val new = (zoom * by).coerceIn(1f, 8f)
        val real = new / zoom
        val from = at - Offset(width / 2f, height / 2f)
        val size = fitted()
        val sideways = ((size.width * new - width) / 2).coerceAtLeast(0f)
        val upwards = ((size.height * new - height) / 2).coerceAtLeast(0f)
        val to = (middle - from) * real + from + move
        middle = Offset(to.x.coerceIn(-sideways, sideways), to.y.coerceIn(-upwards, upwards))
        zoom = new
        if (new > 1.3f) isLarge = true
        onZoomed(new > 1.01f)
    }
    LaunchedEffect(isInFront) {
        if (!isInFront && zoom > 1) {
            zoom = 1f
            middle = Offset.Zero
            isLarge = false
        }
        if (isInFront) onZoomed(zoom > 1.01f)
    }
    val shown = moment ?: picture
    val problem = error
    if (problem != null && shown == null) {
        Text(shell.wordsFor(problem), Modifier.widthIn(max = 320.dp).padding(SidePadding), MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
    }
    Box(
        Modifier.fillMaxSize()
            .zoomedBy(::change) { if (zoom > 1.01f) change(1f, Offset.Zero, it) }
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { change(if (zoom > 1.05f) 1 / zoom else 2.5f, it, Offset.Zero) }) { onTap() } }
            .drawBehind {
                if (shown != null) {
                    val fit = fitted()
                    val now = IntSize((fit.width * zoom).roundToInt(), (fit.height * zoom).roundToInt())
                    drawImage(shown, dstOffset = IntOffset(((size.width - now.width) / 2 + middle.x).roundToInt(), ((size.height - now.height) / 2 + middle.y).roundToInt()), dstSize = now)
                }
            }
            .semantics { if (shown != null) contentDescription = item.name },
    )
}

// Looking at pictures: those of the locked folder and of archives, so no other app gets them, and others with "Open in Files". Drawn in another process, see DrawService.
package files.app.ui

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
import androidx.core.view.WindowCompat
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
fun PicturesPage(shell: Shell, items: List<Item>, at: Int, onClose: () -> Unit) {
    val drawer = remember { Drawers.make(shell.app) }
    val pager = rememberPagerState(at) { items.size }
    var hasBars by remember { mutableStateOf(true) }
    var isZoomed by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        // Dark also in the light theme: the picture decides
        val bars = WindowCompat.getInsetsController(shell.activity.window, shell.activity.window.decorView)
        val before = bars.isAppearanceLightStatusBars to bars.isAppearanceLightNavigationBars
        bars.isAppearanceLightStatusBars = false
        bars.isAppearanceLightNavigationBars = false
        onDispose {
            bars.isAppearanceLightStatusBars = before.first
            bars.isAppearanceLightNavigationBars = before.second
            drawer.close()
        }
    }
    BackHandler(onBack = onClose)
    AppTheme(light = false) {
        val colors = MaterialTheme.colorScheme
        Box(Modifier.fillMaxSize().background(colors.background)) {
            HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1, userScrollEnabled = !isZoomed) { i ->
                OnePicture(shell, drawer, items[i], pager.currentPage == i, { hasBars = !hasBars }) { isZoomed = it }
            }
            AnimatedVisibility(hasBars, enter = fadeIn(), exit = fadeOut()) {
                Column(Modifier.fillMaxWidth().background(colors.background).statusBarsPadding().besideCutout()) {
                    val item = items[pager.currentPage]
                    TopRow {
                        IconAction(R.drawable.ic_back, stringResource(R.string.back), onClose, Modifier.padding(start = 6.dp))
                        Text(item.name, Modifier.weight(1f).padding(start = 6.dp, end = 12.dp).semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                        if (items.size > 1) Caps(stringResource(R.string.found_of, pager.currentPage + 1, items.size), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                        MenuAction(R.drawable.ic_more, stringResource(R.string.menu)) { waysOut(shell, item) }
                    }
                }
            }
        }
    }
}

@Composable
private fun OnePicture(shell: Shell, drawer: Drawer, item: Item, isInFront: Boolean, onTap: () -> Unit, onZoomed: (Boolean) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize().clipToBounds(), Alignment.Center) {
    val width = constraints.maxWidth
    val height = constraints.maxHeight
    var picture by remember { mutableStateOf<ImageBitmap?>(null) }
    var error by remember { mutableStateOf<Exception?>(null) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var middle by remember { mutableStateOf(Offset.Zero) }
    WhenLocked(shell.app, item) {
        drawer.close()
        picture = null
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
    fun fitted(): IntSize = picture?.let {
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
    val shown = picture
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

// What the pages for pictures and for films have in common: going from one file to the next, and what can be done with the open one.
package files.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import files.app.R
import files.app.closed.ClosedPlace
import files.app.data.Item
import files.app.data.LockedPlace
import files.app.data.PhonePlace
import files.app.data.SafPlace
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// The files that such a page goes through. What is deleted there leaves it, and comes back with "Undo". Only from the main thread.
class Viewed(items: List<Item>, at: Int) {
    private val all = items.distinctBy { it.key }
    private var gone by mutableStateOf<Set<String>>(emptySet())
    val items by derivedStateOf { all.filter { it.key !in gone } }
    var number by mutableIntStateOf(all.indexOfFirst { it.key == items.getOrNull(at)?.key }.coerceAtLeast(0))

    // Somebody wanted to delete these. If they are really gone is only known later.
    private val asked = LinkedHashSet<Item>()

    // On its way to the bin. Pressed twice, the second time would only say that it is not there.
    private var isGoing: Item? = null

    // false: it is being deleted already
    fun asksFor(item: Item, isAtOnce: Boolean): Boolean {
        if (isGoing == item) return false
        if (isAtOnce) isGoing = item
        asked += item
        return true
    }

    // true: something is different now
    suspend fun look(): Boolean {
        isGoing = null
        if (asked.isEmpty()) return false
        val wanted = asked.toList()
        val now = withContext(Dispatchers.IO) { wanted.filterNot(::isThere).mapTo(HashSet()) { it.key } }
        if (now == gone) return false
        // What came back is shown again. Otherwise the one that is shown stays, and after a deleted one comes the next.
        val shown = (gone - now).firstOrNull() ?: items.getOrNull(number)?.key
        gone = now
        number = items.indexOfFirst { it.key == shown }.takeIf { it >= 0 } ?: number.coerceIn(0, items.lastIndex.coerceAtLeast(0))
        return true
    }

    private fun isThere(item: Item) = try {
        item.place.item(item.path) != null
    } catch (_: IOException) {
        true
    } catch (_: RuntimeException) {
        // Other apps have many ways to fail
        true
    }
}

// onMoved: another one is shown now. onGone: nothing is left to look at.
@Composable
fun LookForDeleted(shell: Shell, viewed: Viewed, onGone: () -> Unit, onMoved: suspend () -> Unit = {}) = LaunchedEffect(shell.app.version) {
    if (viewed.look()) if (viewed.items.isEmpty()) onGone() else onMoved()
}

// Dark also in the light theme: the picture decides. Not while another page is over it.
@Composable
fun DarkBars(shell: Shell, isInFront: Boolean) = DisposableEffect(isInFront) {
    val bars = WindowCompat.getInsetsController(shell.activity.window, shell.activity.window.decorView)
    val before = bars.isAppearanceLightStatusBars to bars.isAppearanceLightNavigationBars
    if (isInFront) {
        bars.isAppearanceLightStatusBars = false
        bars.isAppearanceLightNavigationBars = false
    }
    onDispose {
        if (isInFront) {
            bars.isAppearanceLightStatusBars = before.first
            bars.isAppearanceLightNavigationBars = before.second
        }
    }
}

// Archives are changed as a whole, and what another app gave is not ours
fun hasActions(item: Item) = item.place is PhonePlace || item.place is SafPlace || item.place is ClosedPlace

fun canDelete(item: Item) = item.place is LockedPlace || hasActions(item) && item.place.canChange(item.path)

fun Shell.isFavorite(item: Item) = item.place is PhonePlace && item.path in app.settings.stars

fun Shell.turnFavorite(item: Item) = if (isFavorite(item)) noFavorite(setOf(item.path)) else favorite(listOf(item))

fun Shell.deleteViewed(viewed: Viewed, item: Item) {
    if (!viewed.asksFor(item, isAtOnce = item.place.hasBin(item.path))) return
    if (item.place is LockedPlace) ask = Ask.DeleteLocked(item) else delete(listOf(item))
}

// All of it as words, where the buttons have no room
fun actionsFor(shell: Shell, viewed: Viewed, item: Item): List<Choice> = listOfNotNull(
    if (item.place is PhonePlace) Choice(R.string.favorite, shell.isFavorite(item)) { shell.turnFavorite(item) } else null,
) + waysOut(shell, item) + listOfNotNull(
    if (hasActions(item)) Choice(R.string.details) { shell.show(Page.Details(listOf(item))) } else null,
    if (canDelete(item)) Choice(R.string.delete, divider = true) { shell.deleteViewed(viewed, item) } else null,
)

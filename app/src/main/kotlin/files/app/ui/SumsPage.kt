// Checksums: of one file in "Details", and of all files in a list such as "SHA256SUMS"
package files.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import files.app.R
import files.app.Running
import files.app.data.Item
import files.app.data.SUM_KINDS
import files.app.data.SumCheck
import files.app.data.SumState
import files.app.data.checkSums
import files.app.data.comparePasted
import files.app.data.sumsOf
import kotlinx.coroutines.CancellationException

@Composable
fun Checksums(shell: Shell, item: Item) {
    val app = shell.app
    var sums by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var working by remember { mutableStateOf<Running?>(null) }
    var other by remember { mutableStateOf("") }
    val clipboard = LocalContext.current.getSystemService(ClipboardManager::class.java)
    // It goes on when the app is left, but nobody sees the result without this page
    DisposableEffect(Unit) { onDispose { working?.cancel() } }
    Group(R.string.checksums)
    if (sums.isEmpty()) {
        val now = working
        if (now != null) {
            JobRow(now.text, (now.part * 1000).toInt(), 1000, stringResource(R.string.cancel), now::cancel)
        } else {
            Press(stringResource(R.string.work_out), stringResource(R.string.checksums_note)) {
                if (working != null) return@Press
                var found = emptyMap<String, String>()
                working = app.jobs.start(R.string.reading, { running ->
                    var bytes = 0L
                    found = sumsOf(item, SUM_KINDS) {
                        bytes += it
                        running.tell(if (item.size > 0) (bytes.toFloat() / item.size).coerceAtMost(1f) else 0f, shell.text(R.string.reading))
                    }
                }, isShort = true) { error ->
                    working = null
                    if (error == null) sums = found else if (error !is CancellationException) app.tell(shell.wordsFor(error))
                }
            }
        }
        return
    }
    for (kind in SUM_KINDS) {
        Box(Modifier.clickable(onClickLabel = stringResource(R.string.copy)) {
            clipboard.setPrimaryClip(ClipData.newPlainText(kind, sums.getValue(kind)))
            app.tell(shell.text(R.string.copied_text))
        }) { Fact(kind, sums.getValue(kind), isCode = true) }
    }
    Column(Modifier.padding(horizontal = SidePadding, vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
        LineField(other, { other = it }, stringResource(R.string.compare))
        if (other.isNotBlank()) {
            val colors = MaterialTheme.colorScheme
            val result = remember(other, sums) { comparePasted(other, sums) }
            Text(
                if (result == null) stringResource(R.string.no_sum) else stringResource(if (result.isSame) R.string.same_sum else R.string.other_sum, result.kind),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                if (result == null) colors.onSurfaceVariant else if (result.isSame) colors.onSurface else colors.error, style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
fun SumsPage(shell: Shell, list: Item) {
    val app = shell.app
    var result by remember { mutableStateOf<SumCheck?>(null) }
    var problem by remember { mutableStateOf<Exception?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    DisposableEffect(tries) {
        var found: SumCheck? = null
        val running = app.jobs.start(R.string.reading, { running -> found = checkSums(list) { done, all, part -> running.tell(part, shell.text(R.string.checking_of, done, all)) } }) { error ->
            if (error == null) result = found else problem = error
        }
        onDispose { running.cancel() }
    }
    ToolScreen(stringResource(R.string.check_files), shell::closePage, {
        MenuAction(R.drawable.ic_more, stringResource(R.string.menu)) { listOf(Choice(R.string.open_as_text) { shell.openAsText(list) }) }
    }) {
        JobRows(app)
        val now = result
        val wrong = problem
        when {
            wrong != null -> FailedPage(if (wrong is CancellationException) stringResource(R.string.stopped) else shell.wordsFor(wrong), Action(stringResource(R.string.try_again)) {
                problem = null
                tries++
            })
            now == null -> Unit
            now.files.isEmpty() -> FailedPage(stringResource(R.string.no_sums_in_it), Action(stringResource(R.string.open_as_text)) { shell.openAsText(list) })
            else -> Checked(shell, now)
        }
    }
}

@Composable
private fun Checked(shell: Shell, result: SumCheck) {
    val colors = MaterialTheme.colorScheme
    val small = MaterialTheme.typography.bodySmall
    fun number(state: SumState) = result.files.count { it.state == state }
    val other = number(SumState.OTHER)
    val unread = number(SumState.UNREAD)
    val good = number(SumState.GOOD)
    val gone = number(SumState.GONE)
    Column(Modifier.page().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }.padding(horizontal = SidePadding).padding(top = 8.dp, bottom = 12.dp), Arrangement.spacedBy(4.dp)) {
        if (other > 0) {
            Text(pluralStringResource(R.plurals.sums_other, other, other), color = colors.error, style = MaterialTheme.typography.bodyMedium)
            // All of them: then it may be the list
            Text(stringResource(if (good == 0) R.string.sums_all_other_note else R.string.sums_other_note), color = colors.onSurfaceVariant, style = small)
        }
        if (unread > 0) Text(pluralStringResource(R.plurals.sums_unread, unread, unread), color = colors.error, style = MaterialTheme.typography.bodyMedium)
        if (good > 0) Text(pluralStringResource(R.plurals.sums_good, good, good), color = colors.onSurface, style = MaterialTheme.typography.bodyMedium)
        if (gone > 0) Text(pluralStringResource(R.plurals.sums_gone, gone, gone), color = colors.onSurfaceVariant, style = small)
        if (result.unread > 0) Text(pluralStringResource(R.plurals.lines_unread, result.unread, result.unread), color = colors.onSurfaceVariant, style = small)
    }
    val rows = remember(result) {
        val words = mapOf(SumState.OTHER to R.string.sum_other, SumState.UNREAD to R.string.unread, SumState.GOOD to R.string.sum_good, SumState.GONE to R.string.sum_gone).mapValues { shell.text(it.value) }
        result.files.map { Shown.One(it.item, it.folder.ifEmpty { null }, words[it.state]) }
    }
    val there = remember(result) { result.files.filter { it.state != SumState.GONE }.mapTo(HashSet()) { it.item.key } }
    FileList(shell.app, rows, rememberLazyListState(), null, {}) { if (it.key in there) shell.show(Page.Details(listOf(it))) }
}

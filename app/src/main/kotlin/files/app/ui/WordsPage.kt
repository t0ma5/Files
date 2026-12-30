// The text of a Word or LibreOffice file, and the values of an Excel file. Not its look: that is for an office app.
package files.app.ui

import files.app.data.isSheets
import files.app.data.sheetsIn
import files.app.data.Trouble
import android.view.inputmethod.EditorInfo
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import files.app.R
import files.app.data.ArchivePlace
import files.app.data.Item
import files.app.data.NeedsPassword
import files.app.data.wordsIn
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun WordsPage(shell: Shell, item: Item, onClose: () -> Unit) {
    var parts by remember(item) { mutableStateOf<List<Part>?>(null) }
    var isWhole by remember(item) { mutableStateOf(true) }
    var error by remember(item) { mutableStateOf<Exception?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    WhenLocked(shell.app, item) { parts = null }
    LaunchedEffect(item, tries) {
        try {
            val (found, whole) = withContext(Dispatchers.IO) {
                try {
                    (if (isSheets(item.name)) sheetsIn { item.place.read(item.path) } else wordsIn(item.place.read(item.path))).let { partsOf(it.blocks) to it.isWhole }
                } catch (e: OutOfMemoryError) {
                    throw Trouble(R.string.no_memory, e)
                }
            }
            if (isGone(shell.app, item)) return@LaunchedEffect
            isWhole = whole
            parts = found
        } catch (e: IOException) {
            // So the next try asks again
            if (e is NeedsPassword) (item.place as? ArchivePlace)?.password = null
            error = e
        } catch (e: SecurityException) {
            error = e
        }
    }
    BackHandler(onBack = onClose)
    Column(Modifier.fillMaxSize().statusBarsPadding().besideCutout()) {
        TopRow {
            IconAction(R.drawable.ic_back, stringResource(R.string.back), onClose, Modifier.padding(start = 6.dp))
            Text(item.name, Modifier.weight(1f).padding(start = 6.dp, end = 12.dp).semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            val choices = waysOut(shell, item)
            if (choices.isNotEmpty()) MenuAction(R.drawable.ic_more, stringResource(R.string.menu)) { choices }
        }
        val problem = error
        val now = parts
        when {
            problem != null -> FailedPage(shell.wordsFor(problem), Action(stringResource(R.string.try_again)) {
                error = null
                tries++
            })
            now == null -> Waiting()
            now.isEmpty() -> Empty(stringResource(R.string.no_text))
            else -> {
                Text(
                    stringResource(if (isWhole) if (isSheets(item.name)) R.string.only_values else R.string.only_words else R.string.only_beginning), Modifier.page().padding(horizontal = SidePadding).padding(bottom = 8.dp),
                    MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                )
                Formatted(now)
            }
        }
    }
}

// The keyboard is another app. It is asked not to learn from what is typed here.
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun NotLearned(content: @Composable () -> Unit) = InterceptPlatformTextInput({ request, next ->
    next.startInputMethod(PlatformTextInputMethodRequest { about ->
        request.createInputConnection(about).also { about.imeOptions = about.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING }
    })
}, content)

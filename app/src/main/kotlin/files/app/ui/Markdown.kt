// Markdown as it is meant to look. Pictures in it are not loaded, and nothing in it runs.
package files.app.ui

import files.app.data.Block
import files.app.data.rowsOf
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TableRow
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.ext.task.list.items.TaskListItemMarker
import org.commonmark.ext.task.list.items.TaskListItemsExtension
import org.commonmark.node.BlockQuote
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.Image
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.LinkReferenceDefinition
import org.commonmark.node.ListBlock
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.ThematicBreak
import org.commonmark.parser.Parser

// indent: how deep in lists. quotes: how deep in quotes. mark: "•" or "1." before it
sealed class Part(val indent: Int, val quotes: Int, val mark: String?) {
    // level: 1 to 6 for a heading, 0 for a normal text
    class Words(val text: AnnotatedString, val level: Int, indent: Int, quotes: Int, mark: String?) : Part(indent, quotes, mark)
    class Fixed(val text: String, indent: Int, quotes: Int, mark: String?) : Part(indent, quotes, mark)
    class Line(indent: Int, quotes: Int) : Part(indent, quotes, null)

    // One row, so a long table doesn't have to be drawn at once. All rows of a table move sideways together.
    class Cells(val cells: List<AnnotatedString>, val isHead: Boolean, val isLast: Boolean, val table: Table, indent: Int, quotes: Int, mark: String?) : Part(indent, quotes, mark)
}

class Table(val widths: List<Int>) {
    val scroll = ScrollState(0)
}

private const val DEEPEST = 40
private const val LINES_AT_ONCE = 40

// A file that is made to break the app has millions of columns, or a text without an end
private const val MOST_COLUMNS = 30
private const val LONGEST_CELL = 500
private const val LONGEST = 1_000
private const val LONGEST_WORDS = 5_000

// onLink: only addresses that a browser or a mail app opens
fun partsOf(text: String, onLink: (String) -> Unit): List<Part> {
    val parser = Parser.builder().extensions(listOf(TablesExtension.create(), StrikethroughExtension.create(), TaskListItemsExtension.create())).maxOpenBlockParsers(DEEPEST).maxInlineNesting(DEEPEST).build()
    return Reader(onLink).apply { read(parser.parse(text), 0, 0, null) }.parts
}

// null: it is no table
fun tableOf(text: String): List<Part>? = rowsOf(text)?.let { rows -> Reader { }.apply { cells(rows.map { row -> row.map(::AnnotatedString) }, 0, 0, null) }.parts }

// Of a Word or LibreOffice file
fun partsOf(blocks: List<Block>): List<Part> = Reader { }.apply {
    for (block in blocks) {
        val rows = block.rows
        when {
            // Tabs have no width here
            rows == null -> say(AnnotatedString(block.text.replace("\t", "    ")), block.level, block.indent, 0, if (block.indent > 0) "•" else null)
            // Many tables are only there to put texts beside each other
            rows.maxOf { it.size } !in 2..MOST_COLUMNS || rows.any { row -> row.any { it.length > LONGEST_CELL } } -> for (cell in rows.flatten()) if (cell.isNotBlank()) say(AnnotatedString(cell), 0, 0, 0, null)
            else -> cells(rows.map { row -> row.map(::AnnotatedString) }, 0, 0, null)
        }
    }
}.parts

private fun Node.inside() = generateSequence(firstChild) { it.next }

private class Reader(private val onLink: (String) -> Unit) {
    val parts = ArrayList<Part>()

    // mark: for the first thing in it only
    fun read(node: Node, indent: Int, quotes: Int, mark: String?) {
        var next = mark
        fun mark() = next.also { next = null }
        for (one in node.inside()) when (one) {
            is Heading -> say(words(one), one.level, indent, quotes, mark())
            is Paragraph -> say(words(one), 0, indent, quotes, mark())
            is BlockQuote -> read(one, indent, quotes + 1, mark())
            is ListBlock -> {
                var number = (one as? OrderedList)?.markerStartNumber ?: 1
                for (item in one.inside()) {
                    val task = item.inside().filterIsInstance<TaskListItemMarker>().firstOrNull()
                    val sign = if (task != null) (if (task.isChecked) "☑" else "☐") else if (one is OrderedList) "$number." else "•"
                    number++
                    if (item.inside().all { it is TaskListItemMarker }) parts += Part.Words(AnnotatedString(""), 0, indent + 1, quotes, sign) else read(item, indent + 1, quotes, sign)
                }
            }
            is FencedCodeBlock -> fixed(one.literal, indent, quotes, mark())
            is IndentedCodeBlock -> fixed(one.literal, indent, quotes, mark())
            is HtmlBlock -> if (!one.literal.trimStart().startsWith("<!--")) fixed(one.literal, indent, quotes, mark())
            is ThematicBreak -> parts += Part.Line(indent, quotes)
            is TableBlock -> table(one, indent, quotes, mark())
            is TaskListItemMarker, is LinkReferenceDefinition -> Unit
            else -> read(one, indent, quotes, mark())
        }
    }

    fun say(text: AnnotatedString, level: Int, indent: Int, quotes: Int, mark: String?) {
        var from = 0
        do {
            var to = minOf(from + LONGEST_WORDS, text.length)
            // Between two words, or at least not in the middle of a sign
            if (to < text.length) to = text.text.lastIndexOf(' ', to).takeIf { it > from } ?: if (text.text[to].isLowSurrogate()) to - 1 else to
            parts += Part.Words(text.subSequence(from, to), level, indent, quotes, mark.takeIf { from == 0 })
            from = to
        } while (from < text.length)
    }

    // Not in the middle of a sign
    private fun pieces(line: String): List<String> {
        if (line.length <= LONGEST) return listOf(line)
        val found = ArrayList<String>()
        var from = 0
        while (from < line.length) {
            var to = minOf(from + LONGEST, line.length)
            if (to < line.length && line[to].isLowSurrogate()) to--
            found += line.substring(from, to)
            from = to
        }
        return found
    }

    private fun fixed(text: String, indent: Int, quotes: Int, mark: String?) {
        text.trimEnd('\n').lines().flatMap(::pieces).chunked(LINES_AT_ONCE).forEachIndexed { i, lines -> parts += Part.Fixed(lines.joinToString("\n"), indent, quotes, mark.takeIf { i == 0 }) }
    }

    private fun table(block: TableBlock, indent: Int, quotes: Int, mark: String?) {
        val rows = block.inside().flatMap { half -> half.inside().filterIsInstance<TableRow>() }.map { row -> row.inside().map(::words).toList() }.toList()
        val columns = rows.maxOfOrNull { it.size } ?: return
        if (columns > MOST_COLUMNS || rows.any { row -> row.any { it.length > LONGEST_CELL } }) {
            fixed(rows.joinToString("\n") { row -> row.joinToString(" | ") { it.text } }, indent, quotes, mark)
            return
        }
        cells(rows, indent, quotes, mark)
    }

    fun cells(rows: List<List<AnnotatedString>>, indent: Int, quotes: Int, mark: String?) {
        val columns = rows.maxOf { it.size }
        val table = Table((0 until columns).map { i -> (rows.maxOf { it.getOrNull(i)?.length ?: 0 } * 9 + 24).coerceIn(56, 260) })
        rows.forEachIndexed { i, row -> parts += Part.Cells(row, i == 0, i == rows.lastIndex, table, indent, quotes, mark.takeIf { i == 0 }) }
    }

    private fun words(node: Node): AnnotatedString = buildAnnotatedString { add(node) }

    private fun AnnotatedString.Builder.add(node: Node) {
        for (one in node.inside()) when (one) {
            is org.commonmark.node.Text -> append(one.literal)
            is SoftLineBreak -> append(" ")
            is HardLineBreak -> append("\n")
            is Code -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(one.literal) }
            is Emphasis -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { add(one) }
            is StrongEmphasis -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { add(one) }
            is Strikethrough -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { add(one) }
            is Image -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                append("[")
                add(one)
                append("]")
            }
            is Link -> {
                val address = one.destination.orEmpty()
                val canOpen = listOf("https://", "http://", "mailto:").any { address.startsWith(it, ignoreCase = true) }
                if (canOpen) withLink(LinkAnnotation.Clickable(address, TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))) { onLink(address) }) { add(one) } else add(one)
            }
            is HtmlInline -> if (one.literal.startsWith("<br", ignoreCase = true)) append("\n")
            else -> add(one)
        }
    }
}

@Composable
fun ColumnScope.Formatted(parts: List<Part>) = SelectionContainer(Modifier.weight(1f)) {
    LazyColumn(Modifier.page().padding(horizontal = SidePadding)) {
        items(parts) { OnePart(it) }
        item { Box(Modifier.navigationBarsPadding().padding(bottom = 24.dp)) }
    }
}

@Composable
private fun OnePart(part: Part) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Row(Modifier.height(IntrinsicSize.Min)) {
        repeat(minOf(part.quotes, 6)) { VerticalDivider(Modifier.fillMaxHeight().padding(end = 12.dp), color = colors.outline) }
        if (part.indent > 0) {
            Text(part.mark.orEmpty(), Modifier.padding(start = 18.dp * minOf(part.indent - 1, 6), top = 5.dp).widthIn(min = 24.dp).padding(end = 8.dp), colors.onSurfaceVariant, style = type.bodyLarge)
        }
        when (part) {
            is Part.Words -> Text(
                part.text,
                Modifier.weight(1f).padding(top = if (part.level > 0) 20.dp else 5.dp, bottom = 5.dp).then(if (part.level > 0) Modifier.semantics { heading() } else Modifier),
                if (part.quotes > 0) colors.onSurfaceVariant else colors.onSurface,
                style = when (part.level) {
                    0 -> type.bodyLarge
                    1 -> type.headlineSmall
                    2 -> type.titleLarge
                    else -> type.titleMedium
                },
            )
            is Part.Fixed -> Box(Modifier.weight(1f).padding(vertical = 5.dp).border(1.dp, colors.outlineVariant).horizontalScroll(androidx.compose.foundation.rememberScrollState()).padding(12.dp)) {
                Text(part.text, color = colors.onSurface, softWrap = false, style = type.bodySmall.copy(fontFamily = FontFamily.Monospace))
            }
            is Part.Line -> HorizontalDivider(Modifier.weight(1f).padding(vertical = 16.dp), color = colors.outlineVariant)
            is Part.Cells -> Row(Modifier.weight(1f).padding(top = if (part.isHead) 10.dp else 0.dp, bottom = if (part.isLast) 10.dp else 0.dp).horizontalScroll(part.table.scroll).height(IntrinsicSize.Min)) {
                part.table.widths.forEachIndexed { i, width ->
                    Text(
                        part.cells.getOrNull(i) ?: AnnotatedString(""), Modifier.width(width.dp).fillMaxHeight().border(0.5.dp, colors.outlineVariant).padding(horizontal = 10.dp, vertical = 8.dp), colors.onSurface,
                        style = if (part.isHead) type.bodyMedium.copy(fontWeight = FontWeight.SemiBold) else type.bodyMedium,
                    )
                }
            }
        }
    }
}

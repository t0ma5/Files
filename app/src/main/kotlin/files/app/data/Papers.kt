// Tables in CSV files, and the text of Word and LibreOffice files. Excel is in Sheets.kt. All of it comes from strangers, so nothing here is without an end.
package files.app.data

import android.util.Xml
import files.app.R
import java.io.InputStream
import java.util.zip.ZipInputStream
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException

fun isTable(name: String) = endingOf(name) in setOf("csv", "tsv")
fun hasWords(name: String) = endingOf(name) in setOf("docx", "docm", "odt") || isSheets(name)

internal const val MOST_COLUMNS = 100
const val LONGEST_IN_TABLE = 500

// null: that is no table. Rows can have different lengths.
fun rowsOf(text: String): List<List<String>>? {
    // Excel may say in the first line what is between the cells
    val told = text.lineSequence().first().trim().trim('"').takeIf { it.length == 5 && it.startsWith("sep=", ignoreCase = true) }?.last()
    val body = if (told != null) text.substringAfter('\n', "") else text
    val between = told ?: betweenOf(body)
    val rows = ArrayList<List<String>>()
    var row = ArrayList<String>()
    val cell = StringBuilder()
    var isQuoted = false
    var isBlank = true
    var i = 0
    fun endCell() {
        row += if (cell.length > LONGEST_IN_TABLE) cell.substring(0, LONGEST_IN_TABLE - 1).dropLastWhile { it.isHighSurrogate() } + "…" else cell.toString()
        cell.setLength(0)
        isBlank = true
    }
    fun endRow() {
        endCell()
        if (row.size > 1 || row[0].isNotEmpty()) rows += row
        row = ArrayList()
    }
    while (i < body.length) {
        val letter = body[i++]
        when {
            isQuoted && letter == '"' -> if (body.getOrNull(i) == '"') {
                cell.append('"')
                i++
            } else {
                isQuoted = false
            }
            isQuoted -> cell.append(letter)
            letter == '"' && isBlank -> {
                cell.setLength(0)
                isBlank = false
                isQuoted = true
            }
            letter == between -> endCell()
            letter == '\n' -> endRow()
            letter != '\r' -> {
                cell.append(letter)
                if (!letter.isWhitespace()) isBlank = false
            }
        }
    }
    // A quote that never ends: then it was not meant as one
    if (isQuoted) return null
    if (cell.isNotEmpty() || row.isNotEmpty()) endRow()
    val most = rows.maxOfOrNull { it.size } ?: return null
    return rows.takeIf { most in 2..MOST_COLUMNS }
}

// The one that is there most often in the first lines, outside of quotes
private fun betweenOf(text: String): Char {
    val counts = HashMap<Char, Int>()
    var isQuoted = false
    for (letter in text.take(4_000)) {
        if (letter == '"') isQuoted = !isQuoted
        if (!isQuoted && letter in ",;\t|") counts.merge(letter, 1, Int::plus)
    }
    return counts.maxByOrNull { it.value }?.key ?: ','
}

// level: 1 to 6 for a heading. indent: how deep in lists, 0 for none. rows: a table, then there is no text.
class Block(val text: String, val level: Int = 0, val indent: Int = 0, val rows: List<List<String>>? = null)

internal const val MOST_LETTERS = 2_000_000
private const val MOST_BLOCKS = 50_000
private const val MOST_BYTES = 60_000_000L

// Pictures and other things that come before the text
internal const val MOST_BEFORE = 400_000_000L

// blocks: in the order of the file. isWhole: false when it was too long
class Words(val blocks: List<Block>, val isWhole: Boolean)

// Only the text, without the look of the page. Closes the stream.
fun wordsIn(input: InputStream): Words = readingPaper {
    ZipInputStream(input).use { zip ->
        val buffer = ByteArray(64 * 1024)
        var before = 0L
        while (true) {
            val entry = zip.nextEntry ?: break
            when (entry.name) {
                "word/document.xml" -> return Reader().word(Limited(zip))
                "content.xml" -> return Reader().office(Limited(zip))
            }
            // What is skipped is unpacked too, and a small file can hold very much
            while (true) {
                val length = zip.read(buffer)
                if (length < 0) break
                before += length
                if (before > MOST_BEFORE) throw Trouble(R.string.cant_show)
            }
        }
    }
    throw Trouble(R.string.cant_show)
}

// A broken file has many ways to fail
internal inline fun <T> readingPaper(block: () -> T): T = try {
    block()
} catch (e: XmlPullParserException) {
    throw Trouble(R.string.cant_show, e)
} catch (e: SecurityException) {
    throw e
} catch (e: RuntimeException) {
    throw Trouble(R.string.cant_show, e)
} catch (e: OutOfMemoryError) {
    throw Trouble(R.string.no_memory, e)
}

internal fun parserOf(input: InputStream): XmlPullParser = Xml.newPullParser().apply {
    setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
    // null: the file itself says how it is written
    setInput(input, null)
}

internal fun XmlPullParser.value(name: String): String? = (0 until attributeCount).firstOrNull { getAttributeName(it) == name }?.let(::getAttributeValue)

// With all that is in it
internal fun XmlPullParser.skip() {
    var depth = 1
    while (depth > 0) when (next()) {
        XmlPullParser.START_TAG -> depth++
        XmlPullParser.END_TAG -> depth--
        XmlPullParser.END_DOCUMENT -> return
    }
}

// A small file can become an endless one
internal class Limited(private val input: InputStream) : InputStream() {
    private var left = MOST_BYTES

    override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 0xFF }
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (left <= 0) throw Trouble(R.string.cant_show)
        return input.read(b, off, minOf(len.toLong(), left).toInt()).also { if (it > 0) left -= it }
    }
}

private class Reader {
    private val blocks = ArrayList<Block>()
    private var letters = 0

    // A text box has paragraphs of its own, in the middle of another one
    private class Open(val text: StringBuilder = StringBuilder(), var level: Int = 0, var indent: Int = 0)
    private val open = ArrayDeque<Open>()

    private var tables = 0
    private var rows = ArrayList<List<String>>()
    private var cells = ArrayList<String>()
    private val cell = StringBuilder()

    private val isFull get() = letters > MOST_LETTERS || blocks.size >= MOST_BLOCKS

    private fun add(text: String) {
        open.lastOrNull()?.text?.append(text)
        letters += text.length
    }

    private fun begin(level: Int = 0, indent: Int = 0) {
        open.addLast(Open(level = level, indent = indent))
    }

    private fun end() {
        val now = open.removeLastOrNull() ?: return
        if (tables > 0) {
            if (cell.isNotEmpty() && now.text.isNotBlank()) cell.append('\n')
            if (now.text.isNotBlank()) cell.append(now.text)
        } else if (now.text.isNotBlank()) {
            blocks += Block(now.text.toString().trimEnd(), now.level, now.indent)
        }
    }

    // A table in a table is a part of its cell
    private fun beginTable() {
        if (tables++ == 0) rows = ArrayList()
    }

    private fun beginRow() {
        if (tables == 1) cells = ArrayList()
    }

    private fun beginCell() {
        if (tables == 1) cell.setLength(0)
    }

    private fun endCell() {
        if (tables == 1 && cells.size < MOST_COLUMNS) cells += cell.toString()
        // Empty ones take memory too
        letters += 10
    }

    private fun endRow() {
        if (tables == 1 && cells.any { it.isNotEmpty() }) rows += cells
    }

    private fun endTable() {
        if (tables > 0 && --tables == 0 && rows.isNotEmpty()) blocks += Block("", rows = rows)
    }

    // Word
    fun word(input: InputStream): Words {
        val file = parserOf(input)
        var isText = false
        while (!isFull) {
            val event = file.next()
            if (event == XmlPullParser.END_DOCUMENT) return Words(blocks, true)
            val space = file.namespace.orEmpty()
            // Formulas have texts of their own
            val isWord = "wordprocessingml" in space
            when (event) {
                XmlPullParser.TEXT -> if (isText) add(file.text.orEmpty())
                XmlPullParser.START_TAG -> when {
                    // The same once more, for old programs
                    file.name == "Fallback" -> file.skip()
                    file.name == "t" && (isWord || space.endsWith("/math")) -> isText = true
                    !isWord -> Unit
                    file.name == "p" -> begin()
                    file.name == "tab" && file.attributeCount == 0 -> add("\t")
                    file.name == "br" || file.name == "cr" -> add("\n")
                    file.name == "pStyle" -> levelOf(file.value("val").orEmpty()).let { if (it > 0) open.lastOrNull()?.level = it }
                    file.name == "numPr" -> open.lastOrNull()?.let { it.indent = maxOf(it.indent, 1) }
                    file.name == "ilvl" -> open.lastOrNull()?.let { it.indent = (file.value("val")?.toIntOrNull() ?: 0).coerceIn(0, 8) + 1 }
                    file.name == "tbl" -> beginTable()
                    file.name == "tr" -> beginRow()
                    file.name == "tc" -> beginCell()
                }
                XmlPullParser.END_TAG -> when {
                    file.name == "t" -> isText = false
                    !isWord -> Unit
                    file.name == "p" -> end()
                    file.name == "tc" -> endCell()
                    file.name == "tr" -> endRow()
                    file.name == "tbl" -> endTable()
                }
            }
        }
        return Words(blocks, false)
    }

    private fun levelOf(style: String): Int = when {
        style.equals("Title", ignoreCase = true) -> 1
        style.startsWith("Heading", ignoreCase = true) -> style.last().digitToIntOrNull()?.coerceIn(1, 6) ?: 0
        else -> 0
    }

    // LibreOffice and others
    fun office(input: InputStream): Words {
        val file = parserOf(input)
        var lists = 0
        while (!isFull) {
            val event = file.next()
            if (event == XmlPullParser.END_DOCUMENT) return Words(blocks, true)
            val space = file.namespace.orEmpty()
            val isText = ":text:" in space
            val isTable = ":table:" in space
            when (event) {
                XmlPullParser.TEXT -> if (open.isNotEmpty()) add(file.text.orEmpty().replace('\n', ' '))
                XmlPullParser.START_TAG -> when {
                    // What was deleted, and what somebody wrote beside the text
                    isText && file.name == "tracked-changes" || file.name == "annotation" -> file.skip()
                    isText && file.name == "p" -> begin(indent = lists.coerceAtMost(9))
                    isText && file.name == "h" -> begin(level = (file.value("outline-level")?.toIntOrNull() ?: 1).coerceIn(1, 6))
                    isText && file.name == "list" -> lists++
                    isText && file.name == "s" -> add(" ".repeat((file.value("c")?.toIntOrNull() ?: 1).coerceIn(1, 100)))
                    isText && file.name == "tab" -> add("\t")
                    isText && file.name == "line-break" -> add("\n")
                    isTable && file.name == "table" -> beginTable()
                    isTable && file.name == "table-row" -> beginRow()
                    isTable && file.name == "table-cell" -> beginCell()
                }
                XmlPullParser.END_TAG -> when {
                    isText && (file.name == "p" || file.name == "h") -> end()
                    isText && file.name == "list" -> lists--
                    isTable && file.name == "table-cell" -> endCell()
                    isTable && file.name == "table-row" -> endRow()
                    isTable && file.name == "table" -> endTable()
                }
            }
        }
        return Words(blocks, false)
    }
}

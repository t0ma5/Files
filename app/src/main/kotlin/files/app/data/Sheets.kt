// The values of an Excel file, as Excel showed them when it was saved. No formulas, colors or charts. The file comes from strangers,
// so nothing here is without an end.
package files.app.data

import files.app.R
import java.io.InputStream
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.ZipInputStream
import kotlin.math.roundToLong
import org.xmlpull.v1.XmlPullParser

fun isSheets(name: String) = endingOf(name) in setOf("xlsx", "xlsm")

private const val MOST_SHEETS = 100
private const val MOST_SHARED = 10_000_000

// open: twice, as the texts and the kinds of numbers can come after the sheets that need them
fun sheetsIn(open: () -> InputStream): Words = readingPaper {
    val book = Book()
    parts(open()) { name, input ->
        when (name) {
            "xl/workbook.xml" -> book.readSheets(input)
            "xl/_rels/workbook.xml.rels" -> book.readPaths(input)
            "xl/sharedstrings.xml" -> book.readShared(input)
            "xl/styles.xml" -> book.readStyles(input)
        }
        true
    }
    val wanted = book.shown()
    if (wanted.isEmpty()) throw Trouble(R.string.cant_show)
    parts(open()) { name, input ->
        if (name in wanted) book.readSheet(name, input)
        !book.isFull
    }
    book.words(wanted)
}

// onPart: false when nothing more is needed. What it doesn't read is skipped.
private fun parts(input: InputStream, onPart: (String, InputStream) -> Boolean) = ZipInputStream(input).use { zip ->
    val buffer = ByteArray(64 * 1024)
    var skipped = 0L
    while (true) {
        val entry = zip.nextEntry ?: break
        if (!onPart(entry.name.lowercase(Locale.ROOT), Limited(zip))) break
        while (true) {
            val length = zip.read(buffer)
            if (length < 0) break
            skipped += length
            if (skipped > MOST_BEFORE) throw Trouble(R.string.cant_show)
        }
    }
}

// How a number is written. decimals: null when the file doesn't say
internal class Look(val hasDay: Boolean = false, val hasTime: Boolean = false, val hasSeconds: Boolean = false, val isLength: Boolean = false, val isPercent: Boolean = false, val decimals: Int? = null)

private val plain = Look()

// The kinds that have a number of their own in every file
private fun lookOf(kind: Int): Look = when (kind) {
    1, 3, 37, 38 -> Look(decimals = 0)
    2, 4, 39, 40 -> Look(decimals = 2)
    9 -> Look(isPercent = true, decimals = 0)
    10 -> Look(isPercent = true, decimals = 2)
    in 14..17, in 27..31, 36, in 50..54, 57, 58 -> Look(hasDay = true)
    18, 20, in 32..35, 55, 56 -> Look(hasTime = true)
    19, 21, 45, 47 -> Look(hasTime = true, hasSeconds = true)
    22 -> Look(hasDay = true, hasTime = true)
    46 -> Look(hasTime = true, hasSeconds = true, isLength = true)
    else -> plain
}

// "dd/mm/yyyy hh:mm", "#,##0.00 \k\r", "[Red]0.0%", "[h]:mm"
internal fun lookOf(code: String): Look {
    val bare = StringBuilder()
    var isLength = false
    var i = 0
    while (i < code.length) {
        when (val letter = code[i]) {
            // Only how numbers above zero are written
            ';' -> break
            '"' -> i = code.indexOf('"', i + 1).let { if (it < 0) code.length else it }
            // The letter after these is written as it is, or is only as wide as it
            '\\', '_', '*' -> i++
            '[' -> {
                val end = code.indexOf(']', i).let { if (it < 0) code.length else it }
                val inside = code.substring(i + 1, end).lowercase(Locale.ROOT)
                if (inside.isNotEmpty() && inside.all { it == inside[0] } && inside[0] in "hms") {
                    isLength = true
                    bare.append(inside)
                }
                i = end
            }
            else -> bare.append(letter.lowercaseChar())
        }
        i++
    }
    val text = bare.toString().replace("general", "")
    val hasHours = 'h' in text || 's' in text
    if (hasHours || 'd' in text || 'y' in text || 'm' in text) {
        val hasDay = !isLength && ('d' in text || 'y' in text || !hasHours)
        return Look(hasDay, hasHours || isLength, 's' in text, isLength)
    }
    val places = text.indexOfFirst { it in "0#?" }
    // Fractions, powers of ten, thousands and millions
    if (places < 0 || '/' in text || 'e' in text || Regex("[0#?],+[^0#?]*$").containsMatchIn(text)) return Look(isPercent = '%' in text)
    val decimals = if ('.' in text) text.substringAfter('.').count { it in "0#?" } else 0
    return Look(isPercent = '%' in text, decimals = decimals.coerceAtMost(15))
}

private val day = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
private val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
private val clockExact = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ENGLISH)

// is1904: how old Macs counted the days
internal fun numberText(raw: String, look: Look, is1904: Boolean): String {
    val number = raw.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return raw
    if ((look.hasDay || look.hasTime) && number >= 0 && number < 2_958_466) {
        val seconds = (number * 86_400).roundToLong()
        if (look.isLength) {
            val rest = "%d:%02d".format(Locale.ROOT, seconds / 3600, seconds / 60 % 60)
            return if (look.hasSeconds) rest + ":%02d".format(Locale.ROOT, seconds % 60) else rest
        }
        // Excel believes that 1900 had a 29 February
        val first = if (is1904) LocalDate.of(1904, 1, 1) else if (number < 60) LocalDate.of(1899, 12, 31) else LocalDate.of(1899, 12, 30)
        val time: LocalDateTime = first.atStartOfDay().plusSeconds(seconds)
        val at = (if (look.hasSeconds) clockExact else clock).format(time)
        return if (!look.hasDay) at else if (look.hasTime) day.format(time) + " · " + at else day.format(time)
    }
    // Huge ones and tiny ones as they are, or a few letters would become a million
    if (number != 0.0 && (kotlin.math.abs(number) >= 1e15 || kotlin.math.abs(number) < 1e-12)) return raw
    // 0.30000000000000004 is 0.3 for everybody
    val exact = BigDecimal(number).round(MathContext(15)).let { if (look.isPercent) it.movePointRight(2) else it }
    val short = if (look.decimals != null) exact.setScale(look.decimals, RoundingMode.HALF_UP) else exact
    val text = if (short.signum() == 0) "0" else (if (look.decimals == 2) short else short.stripTrailingZeros()).toPlainString()
    return if (look.isPercent) "$text%" else text
}

private class Book {
    private class Sheet(val name: String, val id: String)
    private val sheets = ArrayList<Sheet>()
    private val paths = HashMap<String, String>()
    private val shared = ArrayList<String>()
    private var sharedLetters = 0
    private var looks = emptyList<Look>()
    private var is1904 = false
    private var isWhole = true
    private var letters = 0
    private val tables = HashMap<String, List<List<String>>>()
    val isFull get() = letters > MOST_LETTERS

    fun readSheets(input: InputStream) {
        val file = parserOf(input)
        while (true) when (file.next()) {
            XmlPullParser.END_DOCUMENT -> return
            XmlPullParser.START_TAG -> when (file.name) {
                "workbookPr" -> is1904 = file.value("date1904") in setOf("1", "true")
                // Hidden ones hold lists and other things for the formulas
                "sheet" -> if (file.value("state").let { it == null || it == "visible" }) {
                    if (sheets.size < MOST_SHEETS) sheets += Sheet(file.value("name").orEmpty().take(100), file.value("id").orEmpty()) else isWhole = false
                }
            }
        }
    }

    fun readPaths(input: InputStream) {
        val file = parserOf(input)
        while (true) when (file.next()) {
            XmlPullParser.END_DOCUMENT -> return
            XmlPullParser.START_TAG -> if (file.name == "Relationship" && paths.size < 10_000) {
                val to = file.value("Target").orEmpty()
                paths[file.value("Id").orEmpty()] = (if (to.startsWith("/")) to.drop(1) else "xl/$to").lowercase(Locale.ROOT)
            }
        }
    }

    // In the order of the file, and where each one is
    fun shown(): Set<String> = sheets.mapNotNullTo(LinkedHashSet()) { paths[it.id] }

    fun readShared(input: InputStream) {
        val file = parserOf(input)
        val text = StringBuilder()
        var isText = false
        while (true) when (file.next()) {
            XmlPullParser.END_DOCUMENT -> return
            XmlPullParser.START_TAG -> when (file.name) {
                "si" -> text.setLength(0)
                "t" -> isText = true
                // How Japanese names are spoken
                "rPh" -> file.skip()
            }
            XmlPullParser.TEXT -> if (isText) text.append(file.text.orEmpty().take(LONGEST_IN_TABLE + 1 - text.length))
            XmlPullParser.END_TAG -> when (file.name) {
                "t" -> isText = false
                "si" -> {
                    shared += short(text)
                    sharedLetters += text.length + 10
                    if (sharedLetters > MOST_SHARED) {
                        isWhole = false
                        return
                    }
                }
            }
        }
    }

    fun readStyles(input: InputStream) {
        val file = parserOf(input)
        val own = HashMap<Int, Look>()
        val found = ArrayList<Look>()
        var isIn = false
        while (true) when (file.next()) {
            XmlPullParser.END_DOCUMENT -> {
                looks = found
                return
            }
            XmlPullParser.START_TAG -> when (file.name) {
                "numFmt" -> file.value("numFmtId")?.toIntOrNull()?.let { if (own.size < 10_000) own[it] = lookOf(file.value("formatCode").orEmpty().take(500)) }
                "cellXfs" -> isIn = true
                "xf" -> if (isIn && found.size < 100_000) found += (file.value("numFmtId")?.toIntOrNull() ?: 0).let { own[it] ?: lookOf(it) }
            }
            XmlPullParser.END_TAG -> if (file.name == "cellXfs") isIn = false
        }
    }

    private fun short(text: CharSequence) = if (text.length > LONGEST_IN_TABLE) text.substring(0, LONGEST_IN_TABLE - 1).dropLastWhile { it.isHighSurrogate() } + "…" else text.toString()

    fun readSheet(path: String, input: InputStream) {
        val file = parserOf(input)
        val rows = ArrayList<List<String>>()
        tables[path] = rows
        var row = ArrayList<String>()
        val value = StringBuilder()
        var isValue = false
        var kind = ""
        var look = plain
        var column = -1
        while (true) {
            if (isFull) {
                isWhole = false
                return
            }
            when (file.next()) {
                XmlPullParser.END_DOCUMENT -> return
                XmlPullParser.START_TAG -> when (file.name) {
                    "row" -> {
                        row = ArrayList()
                        column = -1
                    }
                    "c" -> {
                        column = file.value("r")?.let(::columnOf) ?: (column + 1)
                        kind = file.value("t").orEmpty()
                        look = file.value("s")?.toIntOrNull()?.let(looks::getOrNull) ?: plain
                        value.setLength(0)
                        letters++
                    }
                    "v", "t" -> isValue = true
                    "rPh" -> file.skip()
                }
                XmlPullParser.TEXT -> if (isValue) value.append(file.text.orEmpty().take(LONGEST_IN_TABLE + 1 - value.length))
                XmlPullParser.END_TAG -> when (file.name) {
                    "v", "t" -> isValue = false
                    "c" -> if (value.isNotEmpty()) {
                        val text = when (kind) {
                            "s" -> value.trim().toString().toIntOrNull()?.let(shared::getOrNull).orEmpty()
                            "b" -> if (value.trim() == "1") "TRUE" else "FALSE"
                            "", "n" -> numberText(value.trim().toString(), look, is1904)
                            else -> short(value)
                        }
                        if (text.isNotEmpty()) {
                            if (column in row.size until MOST_COLUMNS) {
                                while (row.size < column) row += ""
                                row += text
                                letters += text.length + 10 + column
                            } else {
                                isWhole = false
                            }
                        }
                    }
                    "row" -> if (row.isNotEmpty()) rows += row
                }
            }
        }
    }

    // "C5" is 2
    private fun columnOf(cell: String): Int? {
        var column = 0
        for (letter in cell.take(4)) {
            if (letter !in 'A'..'Z') break
            column = column * 26 + (letter - 'A' + 1)
        }
        return if (column > 0) column - 1 else null
    }

    fun words(wanted: Set<String>): Words {
        val blocks = ArrayList<Block>()
        for (sheet in sheets) {
            val path = paths[sheet.id]?.takeIf { it in wanted } ?: continue
            val rows = tables[path].orEmpty()
            if (rows.isEmpty()) continue
            blocks += Block(sheet.name, level = 2)
            blocks += Block("", rows = rows)
        }
        return Words(blocks, isWhole)
    }
}

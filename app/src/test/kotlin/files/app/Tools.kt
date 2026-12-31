package files.app

import androidx.compose.ui.test.performScrollTo
import files.app.pages.Drawers
import files.app.pages.Drawer
import files.app.play.Player
import files.app.play.Players
import androidx.compose.ui.unit.IntSize
import androidx.exifinterface.media.ExifInterface
import files.app.data.Trouble
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import files.app.data.ArchiveKind
import files.app.data.ArchiveReader
import files.app.data.ArchiveTools
import files.app.data.ArchiveWriter
import files.app.data.Entry
import files.app.data.NeedsPassword
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.robolectric.Shadows.shadowOf

// Android asks the user for this access on a page of its own, which a test doesn't have
class TestApp : FilesApp() {
    override fun mayAll() = access

    override fun onCreate() {
        Drawers.make = { TestDrawer() }
        Players.make = { _, item, isFilm -> TestPlayer(item.name, isFilm) }
        super.onCreate()
    }

    // Or it would be a folder in the pictures
    override fun getExternalCacheDir() = File(cacheDir, "outside").apply { mkdirs() }

    companion object {
        var access = true
    }
}

// Tests have no other process, and no real PDF: a file "%PDF 3" and a title has three pages. Pictures are real ones.
class TestDrawer : Drawer {
    private var title: String? = null
    private var pages = 0

    override suspend fun openPdf(file: ParcelFileDescriptor): Int {
        val lines = ParcelFileDescriptor.AutoCloseInputStream(file).use { it.readBytes().decodeToString() }.lines()
        if (!lines[0].startsWith("%PDF ")) throw Trouble(R.string.cant_show)
        pages = lines[0].substringAfter(' ').toInt()
        title = lines.getOrElse(1) { "" }
        return pages
    }

    override suspend fun sizes(from: Int, count: Int) = IntArray(2 * count) { if (it % 2 == 0) 210 else 297 }

    override suspend fun page(page: Int, width: Int, height: Int): Bitmap {
        val picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(picture).apply { drawColor(android.graphics.Color.WHITE) }
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = width / 18f }
        canvas.drawText(if (page == 0) title.orEmpty() else "$title, page ${page + 1}", width * 0.1f, height * 0.12f, paint)
        paint.color = 0xFFB8B8B8.toInt()
        for (line in 0 until 26) {
            if (line % 7 == 6) continue
            val top = height * (0.19f + line * 0.028f)
            canvas.drawRect(width * 0.1f, top, width * (0.9f - (line * 37 % 11) * 0.012f - if (line % 7 == 5) 0.3f else 0f), top + height * 0.009f, paint)
        }
        return picture
    }

    // Red and green in turns, five times
    private var moments = 0
    override suspend fun openMoving(file: ParcelFileDescriptor, width: Int, height: Int): Int =
        if (ParcelFileDescriptor.AutoCloseInputStream(file).use { it.readBytes().decodeToString().startsWith("GIF") }) 1 else 0

    override suspend fun moving(number: Int): files.app.pages.Moment {
        moments++
        shown = moments
        return files.app.pages.Moment(Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888).apply { eraseColor(if (moments % 2 == 0) 0xFF22CC22.toInt() else 0xFFCC2222.toInt()) }, if (moments < 5) 40 else 0)
    }

    override val canFind get() = true

    // The title is on each page, and once more on the second
    override suspend fun find(page: Int, words: String): List<List<android.graphics.RectF>> =
        if (title.orEmpty().contains(words, ignoreCase = true)) List(if (page == 1) 2 else 1) { listOf(android.graphics.RectF(21f, 26f + it * 100, 80f, 38f + it * 100)) } else emptyList()

    override suspend fun text(page: Int) = if (page == 0) title.orEmpty() + "\nWords of the first page" else ""

    override suspend fun picture(file: ParcelFileDescriptor, width: Int, height: Int): Bitmap = ParcelFileDescriptor.AutoCloseInputStream(file).use {
        android.graphics.BitmapFactory.decodeStream(it) ?: throw Trouble(R.string.cant_show)
    }

    override fun close() = Unit

    companion object {
        var shown = 0
    }
}

// Nothing here can play. A file called "broken…" can't be opened.
class TestPlayer(private val name: String, private val isFilm: Boolean) : Player() {
    override val length = 200_000
    override var at = 0

    init {
        last = this
    }

    override suspend fun open() {
        if (name.startsWith("broken")) throw Trouble(R.string.cant_play)
        isReady = true
        if (isFilm) size = IntSize(640, 360)
    }

    override fun play() {
        isPlaying = true
        isEnded = false
    }

    override fun pause() {
        isPlaying = false
    }

    override fun goTo(time: Int, exactly: Boolean) {
        at = time
        if (time >= length) {
            isPlaying = false
            isEnded = true
        }
    }

    override fun showOn(surface: android.view.Surface?) = Unit

    override fun close() {
        closed += name
        isPlaying = false
    }

    companion object {
        lateinit var last: TestPlayer
        val closed = ArrayList<String>()
    }
}

// A photo with a date and a place
fun photo(file: File, taken: String, format: Bitmap.CompressFormat = Bitmap.CompressFormat.JPEG): File {
    file.parentFile!!.mkdirs()
    file.outputStream().use { Bitmap.createBitmap(80, 60, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF336699.toInt()) }.compress(format, 90, it) }
    ExifInterface(file).run {
        setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, taken)
        setAttribute(ExifInterface.TAG_MODEL, "Camera 7")
        setAttribute(ExifInterface.TAG_ORIENTATION, "6")
        setAttribute(ExifInterface.TAG_USER_COMMENT, "secret comment")
        setLatLong(60.1699, 24.9384)
        saveAttributes()
    }
    return file
}

// The real one is native code for phones. These read and write normal ZIP files. A file called "locked…" needs the password "secret".
object ZipTools {
    fun use() {
        ArchiveTools.reader = { file, password -> Reader(file, password) }
        ArchiveTools.writer = { file, _, _ -> Writer(file) }
    }

    private class Reader(file: File, private val password: String?) : ArchiveReader {
        private val isLocked = file.name.startsWith("locked")
        private val zip = ZipInputStream(file.inputStream())

        override fun next(): Entry? = zip.nextEntry?.let { Entry(it.name, it.isDirectory, false, it.size, it.time, isLocked) }

        override fun read(buffer: ByteArray): Int {
            if (isLocked && password != "secret") throw NeedsPassword(password != null)
            return zip.read(buffer)
        }

        override fun close() = zip.close()
    }

    private class Writer(file: File) : ArchiveWriter {
        private val zip = ZipOutputStream(file.outputStream())
        override fun add(entry: Entry) = zip.putNextEntry(ZipEntry(if (entry.isFolder) entry.path + "/" else entry.path).apply { if (entry.changed > 0) time = entry.changed })
        override fun write(buffer: ByteArray, length: Int) = zip.write(buffer, 0, length)
        override fun finish() = zip.finish()
        override fun close() = zip.close()
    }

    fun make(file: File, vararg entries: Pair<String, String>) = ZipOutputStream(file.outputStream()).use { zip ->
        for ((name, text) in entries) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(text.toByteArray())
        }
    }
}

// Only what a Word file must have
fun paper(file: File, xml: String, name: String = "word/document.xml") {
    file.parentFile!!.mkdirs()
    ZipOutputStream(file.outputStream()).use { zip ->
        for ((entry, text) in listOf("mimetype" to "x", name to xml)) {
            zip.putNextEntry(ZipEntry(entry))
            zip.write(text.toByteArray())
        }
    }
}

// The sheets come first, as some programs write them. The third one is hidden.
val COSTS = arrayOf(
    "xl/worksheets/sheet1.xml" to """<?xml version="1.0" encoding="UTF-8"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>
<row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c><c r="C1" t="s"><v>2</v></c><c r="D1" t="s"><v>3</v></c></row>
<row r="2"><c r="A2" t="s"><v>4</v></c><c r="B2" s="1"><v>48.5</v></c><c r="C2" s="2"><v>46217</v></c><c r="D2" t="b"><v>1</v></c></row>
<row r="3"><c r="B3"><v>0.30000000000000004</v></c><c r="C3" s="2"/><c r="D3" s="3"><v>0.125</v></c></row>
<row r="4"/><row r="5"><c r="A5" t="str"><f>"S"&amp;"um"</f><v>Sum</v></c><c r="B5"><f>SUM(B2:B3)</f><v>48.8</v></c><c r="E5" t="e"><v>#N/A</v></c></row>
</sheetData></worksheet>""",
    "xl/worksheets/sheet2.xml" to """<worksheet><sheetData><row><c t="inlineStr"><is><r><t>in </t></r><r><t>the cell</t></r><rPh><t>spoken</t></rPh></is></c></row></sheetData></worksheet>""",
    "xl/worksheets/sheet3.xml" to """<worksheet><sheetData><row><c><v>1</v></c></row></sheetData></worksheet>""",
    "xl/workbook.xml" to """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><workbookPr/><sheets><sheet name="Trip" sheetId="1" r:id="rId1"/><sheet name="Lists" sheetId="3" state="hidden" r:id="rId3"/><sheet name="Second" sheetId="2" r:id="rId2"/></sheets></workbook>""",
    "xl/_rels/workbook.xml.rels" to """<Relationships><Relationship Id="rId1" Target="worksheets/sheet1.xml"/><Relationship Id="rId2" Target="/xl/worksheets/sheet2.xml"/><Relationship Id="rId3" Target="worksheets/sheet3.xml"/></Relationships>""",
    "xl/sharedStrings.xml" to """<sst><si><t>What</t></si><si><t>Euro</t></si><si><t>Day</t></si><si><t>Paid</t></si><si><r><t xml:space="preserve">Ferry </t></r><r><t>&amp; bus</t></r></si></sst>""",
    "xl/styles.xml" to """<styleSheet><numFmts><numFmt numFmtId="164" formatCode="0.0%"/></numFmts><cellStyleXfs><xf numFmtId="14"/></cellStyleXfs><cellXfs><xf numFmtId="0"/><xf numFmtId="4"/><xf numFmtId="14"/><xf numFmtId="164"/></cellXfs></styleSheet>""",
)

const val LETTER = """<?xml version="1.0" encoding="UTF-8"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" xmlns:mc="http://schemas.openxmlformats.org/markup-compatibility/2006"><w:body>
<w:p><w:pPr><w:pStyle w:val="Heading1"/><w:tabs><w:tab w:val="left" w:pos="720"/></w:tabs></w:pPr><w:r><w:t>Our trip</w:t></w:r></w:p>
<w:p><w:r><w:t xml:space="preserve">We leave </w:t></w:r><w:r><w:rPr><w:b/></w:rPr><w:t>on Friday</w:t></w:r><w:r><w:delText>never</w:delText></w:r><w:r><w:tab/><w:t>early &amp; dry</w:t></w:r></w:p>
<w:p><w:pPr><w:numPr><w:ilvl w:val="1"/><w:numId w:val="1"/></w:numPr></w:pPr><w:r><w:t>boots</w:t></w:r></w:p>
<mc:AlternateContent><mc:Choice><w:p><w:r><w:t>once</w:t></w:r></w:p></mc:Choice><mc:Fallback><w:p><w:r><w:t>twice</w:t></w:r></w:p></mc:Fallback></mc:AlternateContent>
<w:tbl><w:tr><w:tc><w:p><w:r><w:t>Day</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>Place</w:t></w:r></w:p></w:tc></w:tr><w:tr><w:tc><w:p><w:r><w:t>1</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>Harbor</w:t></w:r></w:p><w:p><w:r><w:t>Island</w:t></w:r></w:p></w:tc></w:tr></w:tbl>
</w:body></w:document>"""

fun paint(file: File, width: Int, height: Int, color: Int) {
    file.parentFile!!.mkdirs()
    file.outputStream().use { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }.compress(Bitmap.CompressFormat.PNG, 100, it) }
}

fun File.with(name: String, text: String = name, age: Long = 0): File {
    val file = File(this, name)
    file.parentFile!!.mkdirs()
    file.writeText(text)
    if (age > 0) file.setLastModified(System.currentTimeMillis() - age)
    return file
}

// What the tests do with the screen
class Hands(private val rule: AndroidComposeTestRule<*, out ComponentActivity>) {
    // What the app does in the background comes back to the main thread, which is this one: it must get its turn
    fun waitFor(what: String = "", condition: () -> Boolean) {
        try {
            rule.waitUntil(20_000) {
                shadowOf(Looper.getMainLooper()).idle()
                condition()
            }
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Not there: $what. On the screen: ${texts()}", e)
        }
        rule.waitForIdle()
    }

    private fun texts() = rule.onAllNodes(hasText("", substring = true)).fetchSemanticsNodes().joinToString(" | ") { node ->
        node.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }?.joinToString("/").orEmpty()
    }

    fun sees(text: String, part: Boolean = false) = rule.onAllNodes(hasText(text, substring = part)).fetchSemanticsNodes().isNotEmpty()
    fun waitForText(text: String, part: Boolean = false) = waitFor(text) { sees(text, part) }
    fun waitForLabel(label: String) = waitFor(label) { rule.onAllNodes(hasContentDescription(label)).fetchSemanticsNodes().isNotEmpty() }
    fun waitUntilGone(text: String) = waitFor("$text gone") { !sees(text) }

    fun waitUntilLabelGone(label: String) = waitFor("$label gone") { rule.onAllNodes(hasContentDescription(label)).fetchSemanticsNodes().isEmpty() }

    fun press(label: String) {
        waitFor(label) { rule.onAllNodes(hasContentDescription(label) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasContentDescription(label) and hasClickAction()).performClick()
        rule.waitForIdle()
    }

    fun tap(text: String, which: Int = 0) {
        waitFor(text) { rule.onAllNodes(hasText(text) and hasClickAction()).fetchSemanticsNodes().size > which }
        rule.onAllNodes(hasText(text) and hasClickAction())[which].performClick()
        rule.waitForIdle()
    }

    // The entry for people who can't press long
    fun select(name: String) {
        waitForText(name)
        val actions = rule.onNode(hasText(name) and hasClickAction()).fetchSemanticsNode().config.getOrElseNullable(SemanticsActions.CustomActions) { null }
        val select = actions?.find { it.label == "Select" }
        if (select != null) rule.runOnUiThread { select.action() } else tap(name)
        rule.waitForIdle()
    }

    // On a page that is longer than the screen
    fun reach(text: String) {
        waitForText(text)
        rule.onNode(hasText(text) and hasClickAction()).performScrollTo()
        tap(text)
    }

    fun menu(entry: String) {
        press("Menu")
        tap(entry)
    }

    // A field only has its label while it is empty. After that: which one of the page it is.
    fun type(label: String, text: String, which: Int? = null) {
        val field = if (which == null) hasContentDescription(label) and hasSetTextAction() else hasSetTextAction()
        waitFor(label) { rule.onAllNodes(field).fetchSemanticsNodes().size > (which ?: 0) }
        rule.onAllNodes(field)[which ?: 0].performTextReplacement(text)
        rule.waitForIdle()
    }

    // With menus, which are windows of their own
    fun picture(name: String) {
        rule.waitForIdle()
        val file = File(System.getProperty("screenshots")!!, "$name.png").apply { parentFile!!.mkdirs() }
        rule.runOnUiThread {
            val views = WindowInspector.getGlobalWindowViews().filter { it.width > 0 && it.height > 0 }
            val whole = views.first()
            val image = Bitmap.createBitmap(whole.width, whole.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(image)
            for (view in views) {
                val at = IntArray(2)
                view.getLocationOnScreen(at)
                // Boxes: Android puts them in the middle and makes the rest darker, Robolectric doesn't
                if (view !== whole && at[0] == 0 && at[1] == 0 && view.height < whole.height) {
                    at[0] = (whole.width - view.width) / 2
                    at[1] = (whole.height - view.height) / 2
                    canvas.drawColor(0x99000000.toInt())
                }
                canvas.save()
                canvas.translate(at[0].toFloat(), at[1].toFloat())
                view.draw(canvas)
                canvas.restore()
            }
            file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}

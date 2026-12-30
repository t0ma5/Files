package files.app

import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.hasText
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.os.Environment
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// The pictures of the README: the real app with files that nobody owns. They are saved in build/screenshots.
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h740dp-xhdpi", application = TestApp::class)
class ReadmeTest {
    @get:Rule(order = 0)
    val phone = object : ExternalResource() {
        override fun before() {
            TestApp.access = true
            ZipTools.use()
            val main = Environment.getExternalStorageDirectory()
            fun put(name: String, size: Int, days: Int) = main.with(name, "x".repeat(size), age = days * 86_400_000L + 3_600_000L)
            for (name in listOf("Alarms", "Movies", "Music", "Notifications", "Podcasts", "Ringtones")) File(main, name).mkdirs()
            put("Documents/Lease 2026.pdf", 2_410_000, 12)
            put("Documents/Packing list.txt", 640, 1)
            put("Documents/Budget.ods", 48_000, 3)
            put("Documents/Letter to the landlord.odt", 31_000, 30)
            put("Documents/Recipes.md", 5_200, 45)
            put("Documents/Taxes/2025.pdf", 910_000, 200)
            put("Documents/Travel/Tickets.pdf", 380_000, 2)
            put("Documents/Travel/Route.gpx", 122_000, 2)
            put("Documents/House/Boiler manual.pdf", 6_900_000, 400)
            put("Download/Invoice 1042.pdf", 188_000, 0)
            put("Download/Map of the islands.pdf", 7_800_000, 1)
            put("Download/Talk.mp3", 9_400_000, 1)
            put("Download/Invoice 1042 (1).pdf", 188_000, 0)
            ZipTools.make(File(main, "Download/Summer.zip"), "Summer/Harbor.txt" to "1", "Summer/Notes.txt" to "2")
            put("Music/Rain.flac", 14_000_000, 90)
            put("Movies/First snow.mp4", 24_000_000, 60)
            listOf(0xFF3E5C76, 0xFF748CAB, 0xFFB08968, 0xFF7F5539, 0xFF588157, 0xFFA3B18A).forEachIndexed { i, color ->
                val file = File(main, "Pictures/Lapland ${i + 1}.png").apply { parentFile!!.mkdirs() }
                file.outputStream().use { landscape(color.toInt()).compress(Bitmap.CompressFormat.PNG, 100, it) }
                file.setLastModified(System.currentTimeMillis() - 86_400_000L * (i / 3) - 7_200_000)
            }
            // The native part of Robolectric breaks if several threads need it for the first time
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(File(main, "Pictures/Lapland 1.png")))
        }
    }

    // Hills under a sky
    private fun landscape(color: Int): Bitmap {
        val image = Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        canvas.drawColor(color)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = 0x55FFFFFF
        canvas.drawCircle(230f, 90f, 34f, paint)
        paint.color = 0x55000000
        canvas.drawCircle(80f, 360f, 190f, paint)
        canvas.drawCircle(290f, 380f, 180f, paint)
        return image
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<MainActivity>()
    private val hands by lazy { Hands(rule) }
    private val app get() = rule.activity.application as FilesApp

    @Test
    fun folders() = with(hands) {
        rule.runOnUiThread { app.settings.stars = setOf("Documents", "Pictures").mapTo(HashSet()) { File(app.main, it).path } }
        waitForText("Documents")
        waitFor("counts") { sees("8 things") }
        picture("readme-folders")
        tap("Documents")
        waitForText("Budget.ods")
        select("Budget.ods")
        select("Recipes.md")
        picture("readme-selected")
    }

    @Test
    fun recentAndSearch() = with(hands) {
        tap("Recent")
        waitForText("Lapland 1.png")
        // The pictures come a moment later
        Thread.sleep(1_500)
        picture("readme-recent")
        press("Search")
        type("Search", "la")
        waitForText("Lapland 1.png")
        rule.runOnUiThread { app.settings.light = true }
        Thread.sleep(500)
        picture("readme-search-light")
    }

    @Test
    fun space() = with(hands) {
        waitForText("Documents")
        menu("Used space")
        waitForText("Videos")
        picture("readme-space")
    }

    @Test
    fun locked() = with(hands) {
        app.locked.make("correct horse")
        for (name in listOf("Lease 2026.pdf", "Letter to the landlord.odt", "Taxes/2025.pdf", "Travel/Tickets.pdf", "Travel/Route.gpx")) {
            kotlinx.coroutines.runBlocking { app.locked.add(app.phone.item(File(app.main, "Documents/$name").path)!!, name.substringBeforeLast('/', "")) }
        }
        app.locked.refresh()
        rule.runOnUiThread { app.changed() }
        tap("Locked folder")
        waitForText("Travel")
        picture("readme-locked")
    }

    @Test
    fun tabs() = with(hands) {
        tap("Music")
        waitForText("Rain.flac")
        menu("New tab")
        tap("Documents")
        tap("Travel")
        waitForText("Tickets.pdf")
        press("New tab")
        tap("Pictures")
        waitForText("Lapland 1.png")
        picture("readme-tabs")
        menu("Close other tabs")
        press("Back")
        tap("Download")
        tap("Summer.zip")
        press("New")
        picture("readme-zip")
    }

    @Test
    fun fastScroll(): Unit = with(hands) {
        val main = Environment.getExternalStorageDirectory()
        val names = listOf("Invoice", "Ferry ticket", "Receipt", "Contract", "Letter", "Hotel", "Insurance", "Bill")
        for (i in 0 until 160) main.with("Scans/${names[i * 5 % 8]} ${1200 - i * 3}.pdf", "x".repeat(40_000 + i * 7_919 % 900_000), age = i * 3 * 86_400_000L + 3_600_000L)
        rule.runOnUiThread {
            app.settings.sort = files.app.data.Sort.NEWEST.name
            app.lookAgain()
        }
        tap("Scans")
        waitForLabel("Scroll fast")
        val line = rule.onNode(androidx.compose.ui.test.hasContentDescription("Scroll fast"))
        line.performTouchInput {
            down(center)
            moveBy(androidx.compose.ui.geometry.Offset(0f, 40f))
            moveBy(androidx.compose.ui.geometry.Offset(0f, 480f))
        }
        picture("readme-scroll")
        line.performTouchInput { up() }
        Unit
    }

    @Test
    fun compare() = with(hands) {
        val now = System.currentTimeMillis() / 1000 * 1000
        for (name in listOf("Lease 2026.pdf", "Recipes.md", "House/Boiler manual.pdf", "Taxes/2025.pdf")) {
            val from = File(app.main, "Documents/$name")
            from.copyTo(File(app.main, "Backup/$name").apply { parentFile!!.mkdirs() }).setLastModified(from.lastModified())
        }
        File(app.main, "Backup/Budget.ods").apply { writeBytes(ByteArray(46_500)) }.setLastModified(now - 20 * 86_400_000L)
        File(app.main, "Backup/Packing list.txt").apply { writeBytes(ByteArray(590)) }.setLastModified(now - 9 * 86_400_000L)
        rule.runOnUiThread { app.lookAgain() }
        tap("Documents")
        menu("New tab")
        tap("Backup")
        waitForText("Budget.ods")
        menu("Compare folders")
        waitForText("Different 2")
        picture("readme-compare")
    }

    @Test
    fun backup() = with(hands) {
        val now = System.currentTimeMillis() / 1000 * 1000
        for (name in listOf("Lease 2026.pdf", "House/Boiler manual.pdf", "Taxes/2025.pdf")) {
            val from = File(app.main, "Documents/$name")
            from.copyTo(File(app.main, "My backup/$name").apply { parentFile!!.mkdirs() }).setLastModified(from.lastModified())
        }
        File(app.main, "My backup/Budget.ods").apply { writeBytes(ByteArray(46_500)) }.setLastModified(now - 20 * 86_400_000L)
        File(app.main, "My backup/Packing list.txt").apply { writeBytes(ByteArray(590)) }.setLastModified(now - 9 * 86_400_000L)
        rule.runOnUiThread { app.lookAgain() }
        menu("Backup")
        tap("New backup")
        tap("Documents")
        tap("Back up this folder")
        tap("My backup")
        tap("Back up here")
        tap("Encrypted")
        waitForText("Write the password down.", part = true)
        picture("readme-encrypted")
        tap("Normal")
        tap("Continue")
        waitForText("Packing list.txt")
        picture("readme-backup")
    }

    @Test
    fun cleanUpAndSorting() = with(hands) {
        for ((name, size) in listOf("Manual of the old camera.pdf" to 18_200_000, "Ferry timetable 2025.pdf" to 2_100_000, "Setup.zip" to 7_400_000, "Invoice 0871.pdf" to 164_000)) app.main.let(::File).with("Download/$name", "x".repeat(size), age = 140 * 86_400_000L)
        rule.runOnUiThread { app.lookAgain() }
        menu("Used space")
        waitForText("Clean up")
        rule.onNode(hasText("Clean up")).performScrollTo()
        tap("Clean up")
        waitForText("Setup.zip")
        picture("readme-clean-up")
        press("Back")
        press("Back")
        tap("Download")
        waitForText("Talk.mp3")
        menu("Sort by")
        tap("Only this folder")
        tap("Newest first")
        picture("readme-sorting")
    }

    @Test
    fun pdfAndMarkdown() = with(hands) {
        app.main.let(::File).with("Documents/Lease 2026.pdf", "%PDF 14\nLease")
        app.main.let(::File).with(
            "Documents/Recipes.md",
            "# Karelian pasties\n\nThin rye crust, *rice porridge* inside. Makes **16**.\n\n## What you need\n\n- [x] rye flour, 3 dl\n- [x] water, 1 dl\n- [ ] rice porridge, cold\n- [ ] butter and eggs for the top\n\n" +
                "## In the oven\n\n1. Roll the crust as thin as you can\n2. Fill, and fold the edges\n3. Bake\n\n| Oven | Time |\n|---|---|\n| 275 °C | 12 min |\n| 300 °C | 9 min |\n\n> Brush them with butter while they are hot.\n",
        )
        rule.runOnUiThread { app.lookAgain() }
        tap("Documents")
        tap("Lease 2026.pdf")
        waitForLabel("Page 1 of 14")
        picture("readme-pdf")
        press("Back")
        tap("Recipes.md")
        waitForText("Karelian pasties")
        picture("readme-markdown")
    }

    @Test
    fun texts() = with(hands) {
        for ((name, text) in listOf("Documents/Packing list.txt" to "Boots\nWool socks\nTickets for the ferry", "Documents/Recipes.md" to "Bread\nFor the ferry: rye, butter, cheese", "Download/Talk notes.txt" to "10:40 ferry to the islands\n")) File(app.main, name).writeText(text)
        waitForText("Documents")
        press("Search")
        type("Search", "ferry")
        press("Filter")
        tap("Also inside texts")
        waitForText("Tickets for the ferry")
        waitForText("Talk notes.txt")
        picture("readme-texts")
    }

    @Test
    fun failed() = with(hands) {
        assertTrue(File(app.main, "Documents/Budget.ods").setReadable(false))
        select("Documents")
        press("Copy")
        tap("Download")
        tap("Copy here")
        waitForText("Try again")
        picture("readme-failed")
    }

    @Test
    fun changesReminderAndTable() = with(hands) {
        val now = System.currentTimeMillis()
        fun where(name: String) = files.app.data.Where("phone", File(app.main, name).path)
        fun things(vararg all: Pair<String?, String?>) = all.map { (from, to) -> files.app.data.Thing(from?.let(::where), to?.let(::where)) }
        app.changes.add(files.app.data.Did.DELETED, things("Download/Setup.zip" to null, "Download/Old map.pdf" to null))
        app.changes.add(files.app.data.Did.RENAMED, things("Documents/Scan 0012.pdf" to "Documents/Lease 2026.pdf"))
        app.changes.add(files.app.data.Did.MOVED, things("Download/Tickets.pdf" to "Documents/Travel/Tickets.pdf"))
        app.changes.add(files.app.data.Did.COPIED, things("Holiday/IMG_2031.jpg" to "Backup/IMG_2031.jpg", "Holiday/IMG_2032.jpg" to "Backup/IMG_2032.jpg", "Holiday/IMG_2033.jpg" to "Backup/IMG_2033.jpg"))
        menu("Last changes")
        waitForText("Tickets.pdf")
        picture("readme-changes")
        press("Back")
        File(app.main, "Backup").mkdirs()
        rule.runOnUiThread {
            app.settings.saveBackup(files.app.data.BackupPair(where("Documents"), where("Backup"), now - 40 * 86_400_000L, true))
            app.lookAgain()
        }
        waitForText("Last backup 40 days ago")
        picture("readme-reminder")
        File(app.main, "Documents/Costs of the trip.csv").writeText("What;Who;Euro\nFerry;Aino;48,00\nCabin, two nights;Otto;156,00\nRye bread;Aino;3,20\nFirewood;Otto;12,00\nSmoked fish;Aino;17,50\n")
        rule.runOnUiThread { app.lookAgain() }
        tap("Documents")
        tap("Costs of the trip.csv")
        waitForText("156,00")
        picture("readme-table")
        press("Back")
        fun row(vararg cells: String) = "<row>" + cells.joinToString("") { if (it.toDoubleOrNull() != null) "<c s=\"${if (it.toDouble() > 40_000) 1 else 0}\"><v>$it</v></c>" else "<c t=\"str\"><v>$it</v></c>" } + "</row>"
        fun sheet(vararg rows: String) = "<worksheet><sheetData>" + rows.joinToString("") + "</sheetData></worksheet>"
        ZipTools.make(
            File(app.main, "Documents/Summer.xlsx"),
            "xl/workbook.xml" to "<workbook xmlns:r=\"x\"><sheets><sheet name=\"Costs\" r:id=\"a\"/><sheet name=\"Ferries\" r:id=\"b\"/></sheets></workbook>",
            "xl/_rels/workbook.xml.rels" to "<Relationships><Relationship Id=\"a\" Target=\"worksheets/sheet1.xml\"/><Relationship Id=\"b\" Target=\"worksheets/sheet2.xml\"/></Relationships>",
            "xl/styles.xml" to "<styleSheet><cellXfs><xf numFmtId=\"2\"/><xf numFmtId=\"14\"/></cellXfs></styleSheet>",
            "xl/worksheets/sheet1.xml" to sheet(row("What", "Day", "Euro"), row("Ferry", "46217", "48"), row("Cabin", "46217", "156"), row("Rye bread", "46218", "3.2"), row("Firewood", "46218", "12"), row("Sum", "", "219.2")),
            "xl/worksheets/sheet2.xml" to sheet(row("From", "To", "Leaves"), row("Harbor", "Island", "09:15"), row("Island", "Harbor", "17:40")),
        )
        rule.runOnUiThread { app.lookAgain() }
        select("Summer.xlsx")
        menu("Open in Files")
        waitForText("219.20")
        picture("readme-excel")
        press("Back")
        press("Cancel")
        rule.runOnUiThread { app.settings.twoColumns = true }
        rule.waitForIdle()
        picture("readme-columns")
    }

    @Test
    fun byContent() = with(hands) {
        for ((i, taken) in listOf("2026:07:14 09:12:40", "2026:07:14 09:12:58", "2026:07:15 21:47:03").withIndex()) photo(File(app.main, "Holiday/IMG_20${31 + i}.jpg"), taken)
        rule.runOnUiThread { app.lookAgain() }
        tap("Holiday")
        select("IMG_2031.jpg")
        select("IMG_2032.jpg")
        select("IMG_2033.jpg")
        menu("Rename")
        tap("Content")
        waitForText("2026-07-15 21.47.03.jpg")
        picture("readme-names")
    }
}

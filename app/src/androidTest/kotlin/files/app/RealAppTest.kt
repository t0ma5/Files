package files.app

import android.content.Intent
import android.graphics.pdf.PdfDocument
import android.os.Environment
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import files.app.data.Locked
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

// The app on a real Android: its access, its service, its ciphers
class RealAppTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as FilesApp
    // Without a space: the shell of the tests doesn't know quotes
    private val folder = File(Environment.getExternalStorageDirectory(), "Files-test")

    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes().decodeToString() }

    @Before
    fun before() {
        // What a user turns on in Android's settings
        shell("appops set ${app.packageName} MANAGE_EXTERNAL_STORAGE allow")
        folder.deleteRecursively()
        // Right after the start of the phone the storage is not ready yet, or doesn't know of the permission
        val end = System.currentTimeMillis() + 30_000
        while (!folder.mkdirs() && System.currentTimeMillis() < end) Thread.sleep(200)
        assertTrue("No folder for the tests", folder.isDirectory)
    }

    @After
    fun after() {
        folder.deleteRecursively()
    }

    private fun waitFor(what: String, condition: () -> Boolean) = try {
        rule.waitUntil(30_000, condition)
    } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
        throw AssertionError("Not there: $what", e)
    }

    private fun tap(text: String) {
        waitFor(text) { rule.onAllNodes(hasText(text) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodes(hasText(text) and hasClickAction())[0].performClick()
    }

    private fun press(label: String) {
        waitFor(label) { rule.onAllNodes(hasContentDescription(label) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodes(hasContentDescription(label) and hasClickAction())[0].performClick()
    }

    @Test
    fun startsAndShowsFiles() {
        File(folder, "letter.txt").writeText("Dear Anna")
        PdfDocument().run {
            val page = startPage(PdfDocument.PageInfo.Builder(200, 300, 1).create())
            page.canvas.drawColor(android.graphics.Color.WHITE)
            finishPage(page)
            File(folder, "paper.pdf").outputStream().use(::writeTo)
            close()
        }
        val activity = instrumentation.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(EXTRA_FOLDER, folder.path))
        try {
            waitFor("paper.pdf") { rule.onAllNodes(hasText("paper.pdf")).fetchSemanticsNodes().isNotEmpty() }
            tap("letter.txt")
            waitFor("the text") { rule.onAllNodes(hasText("Dear Anna", substring = true)).fetchSemanticsNodes().isNotEmpty() }
            press("Back")
            press("Menu")
            tap("Used space")
            waitFor("the kinds") { rule.onAllNodes(hasText("Duplicates")).fetchSemanticsNodes().isNotEmpty() }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    // Android ends an app whose service doesn't start as it must
    @Test
    fun longWorkKeepsItsService() {
        val activity = instrumentation.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            var ended = false
            instrumentation.runOnMainSync { app.jobs.start(R.string.copying, { kotlinx.coroutines.delay(5_000) }) { ended = true } }
            waitFor("the service") { "WorkService" in shell("dumpsys activity services ${app.packageName}") }
            waitFor("the end") { ended }
            waitFor("no service") { "WorkService" !in shell("dumpsys activity services ${app.packageName}") }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    private fun pdf(vararg colors: Int) = File(folder, "drawn.pdf").also { file ->
        PdfDocument().run {
            for ((i, color) in colors.withIndex()) {
                val page = startPage(PdfDocument.PageInfo.Builder(200, 300, i + 1).create())
                page.canvas.drawColor(color)
                finishPage(page)
            }
            file.outputStream().use(::writeTo)
            close()
        }
    }

    private fun open(file: File) = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)

    private suspend fun assertFails(what: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (_: java.io.IOException) {
            return
        }
        org.junit.Assert.fail(what)
    }

    // In the process without rights
    @Test
    fun drawsPages() = runBlocking {
        val drawer = files.app.pages.Drawers.make(app)
        try {
            assertEquals(2, drawer.openPdf(open(pdf(android.graphics.Color.RED, android.graphics.Color.BLUE))))
            assertEquals(listOf(200, 300, 200, 300), drawer.sizes(0, 2).toList())
            assertEquals(android.graphics.Color.BLUE, drawer.page(1, 1000, 1500).getPixel(500, 700))
            // User ids of isolated processes begin with 90000 or 99000, "u0_i7" for ps
            val lines = shell("ps -A -o USER,NAME").lines().filter { ":pages" in it }
            assertTrue(lines.toString(), lines.isNotEmpty() && lines.all { Regex("u[0-9]+_a?i[0-9]+ .*").matches(it) })
            // Android ends it, and the next page is there anyway
            val pid = shell("pgrep -f ${app.packageName}:pages").lines().first { it.isNotBlank() }
            shell("am crash $pid")
            Thread.sleep(2_000)
            assertEquals(android.graphics.Color.RED, runCatching { drawer.page(0, 200, 300) }.getOrElse { drawer.page(0, 200, 300) }.getPixel(100, 100))
            assertFails("no such page") { drawer.page(5, 200, 300) }
            assertFails("too large") { drawer.page(0, 20_000, 20_000) }
            val bad = File(folder, "bad.pdf").apply { writeText("%PDF-1.7 nothing") }
            assertFails("broken") { drawer.openPdf(open(bad)) }
            assertFails("no picture") { drawer.picture(open(bad), 100, 100) }
        } finally {
            drawer.close()
        }
    }

    // Real text in a real PDF, looked for in the process without rights
    @Test
    fun findsWordsInPdfs() = runBlocking {
        val file = File(folder, "words.pdf")
        PdfDocument().run {
            for (i in 1..2) {
                val page = startPage(PdfDocument.PageInfo.Builder(400, 600, i).create())
                val paint = android.graphics.Paint().apply { textSize = 20f }
                page.canvas.drawText("Harbor and island", 50f, 100f, paint)
                if (i == 2) page.canvas.drawText("The harbor again", 50f, 500f, paint)
                finishPage(page)
            }
            file.outputStream().use(::writeTo)
            close()
        }
        val drawer = files.app.pages.Drawers.make(app)
        try {
            assertTrue(drawer.canFind)
            drawer.openPdf(open(file))
            assertEquals(1, drawer.find(0, "harbor").size)
            val found = drawer.find(1, "harbor")
            assertEquals(2, found.size)
            // Measured from the top left, as the marks are drawn
            val (first, second) = found.map { it.single() }
            assertTrue("$first", first.left in 45f..55f && first.right in 90f..130f && first.top in 75f..95f && first.bottom in 98f..110f)
            assertTrue("$second", second.top in 475f..495f && second.bottom in 498f..510f)
            assertTrue(drawer.find(0, "nothing").isEmpty())
            assertEquals("Harbor and island", drawer.text(0))
            assertEquals(listOf("Harbor and island", "The harbor again"), drawer.text(1).lines().filter { it.isNotBlank() })
            assertFails("no such page") { drawer.text(9) }
            assertFails("no such page") { drawer.find(9, "harbor") }
        } finally {
            drawer.close()
        }
    }

    // A real FAT drive, made by .github/drive.sh before the tests begin: the size limit is known before copying
    @Test
    fun fatDriveSaysNoAtOnce() = runBlocking {
        val name = shell("sm list-volumes public").lines().firstOrNull { " mounted " in it }?.trim()?.substringAfterLast(' ') ?: throw AssertionError("No drive: " + shell("sm list-volumes all"))
        val drive = "/storage/$name"
        instrumentation.runOnMainSync { app.lookAgain() }
        for (i in 1..60) if (app.storages.none { it.path == drive }) Thread.sleep(250)
        assertTrue(app.storages.joinToString { it.path }, app.storages.any { it.path == drive })
        File(drive).listFiles()?.forEach { if (it.name == "backup" || it.name == "note.txt") it.deleteRecursively() }
        assertEquals(shell("cat /proc/mounts").lines().filter { name in it }.joinToString("\n"), 4_294_967_295L, app.phone.largest("$drive/any"))
        assertEquals(Long.MAX_VALUE, app.phone.largest(folder.path))
        fun names() = File(drive).list()!!.filter { !it.startsWith(".") }.toSet()
        val before = names()
        // Only a name and a size, without anything in it
        val large = File(folder, "film.mkv").apply { java.io.RandomAccessFile(this, "rw").use { it.setLength(5_000_000_000L) } }
        val small = File(folder, "note.txt").apply { writeText("small") }
        val work = files.app.data.Transfer(app.bin, false, { throw AssertionError() }, check = true)
        val start = System.nanoTime()
        work.run(listOf(large, small).map { app.phone.item(it.path)!! }, app.phone, drive)
        work.checkAll()
        work.close()
        assertTrue((System.nanoTime() - start) / 1_000_000_000 < 20)
        assertEquals(R.string.too_large, (work.failed.single().why as files.app.data.Trouble).text)
        assertEquals("small", File(drive, "note.txt").readText())
        // Android made some folders there itself
        assertEquals(before + "note.txt", names())
        // The bin works there too
        val thing = app.bin.put(app.phone.item("$drive/note.txt")!!)
        assertFalse(File(drive, "note.txt").exists())
        app.bin.restore(thing)
        assertEquals("small", File(drive, "note.txt").readText())
        // A backup on it, checked twice, and damaged in between
        val from = File(folder, "from").apply { mkdirs() }
        File(from, "a.txt").writeText("abc")
        val to = File(drive, "backup").apply { mkdirs() }
        files.app.data.Transfer(app.bin, false, { throw AssertionError() }).run(app.phone.list(from.path), app.phone, to.path)
        val book = HashMap<String, files.app.data.Sum>()
        suspend fun check() = files.app.data.checkUp(app.phone, from.path, app.phone, to.path, book)
        assertEquals(1, check().new)
        assertEquals(1, check().good)
        val date = File(to, "a.txt").lastModified()
        File(to, "a.txt").run {
            writeText("abX")
            setLastModified(date)
        }
        assertEquals(File(from, "a.txt").path, check().harmed.single().original?.path)

        // An encrypted one beside it
        val safe = File(drive, "backup/safe").apply { mkdirs() }
        File(from, "large.bin").writeBytes(ByteArray(3_000_000) { (it * 7).toByte() })
        val place = app.seals.make(app.phone, safe.path, "correct horse")
        assertTrue(place.largest(safe.path) in 4_290_000_000L..4_294_000_000L)
        val copy = files.app.data.Transfer(app.bin, false, { throw AssertionError() }, check = true)
        copy.run(app.phone.list(from.path), place, safe.path)
        copy.checkAll()
        copy.close()
        assertTrue(copy.failed.isEmpty())
        assertEquals(setOf("a.txt.age", "large.bin.age", "files-backup-key.age", "files-backup-key-copy.age"), safe.list()!!.filter { !it.startsWith(".") }.toSet())
        assertTrue(files.app.data.planOf(files.app.data.compare(app.phone, from.path, place, safe.path)).isDone)
        place.changePassword("battery staple", app.seals)
        val other = files.app.data.Seals(File(app.cacheDir, "other seals")).open(app.phone, safe.path, "battery staple")
        val back = File(folder, "back").apply { mkdirs() }
        files.app.data.Transfer(app.bin, false, { throw AssertionError() }).run(other.list(safe.path), app.phone, back.path)
        assertEquals("abc", File(back, "a.txt").readText())
        assertTrue(File(from, "large.bin").readBytes().contentEquals(File(back, "large.bin").readBytes()))
        File(app.cacheDir, "other seals").deleteRecursively()
        Unit
    }

    // A text as Android's print page gets it, on two kinds of paper
    @Test
    fun printsTexts() = runBlocking {
        val text = (1..200).joinToString("\n") { "Line $it of the list" }
        val drawer = files.app.pages.Drawers.make(app)
        try {
            for ((paper, pages) in listOf(android.print.PrintAttributes.MediaSize.ISO_A4 to 3..5, android.print.PrintAttributes.MediaSize.ISO_A6 to 7..12)) {
                val about = android.print.PrintAttributes.Builder().setMediaSize(paper).setMinMargins(android.print.PrintAttributes.Margins.NO_MARGINS).setResolution(android.print.PrintAttributes.Resolution("x", "x", 300, 300)).build()
                val printed = files.app.ui.TextPages(app, text, false, about)
                assertTrue("${printed.count}", printed.count in pages)
                val file = File(folder, "printed.pdf")
                file.outputStream().use { printed.write({ true }, { false }, it) }
                assertEquals(printed.count, drawer.openPdf(open(file)))
                // Each line once, none is cut in two or lost between two pages. Narrow spaces get lost on the way back from the PDF.
                fun bare(line: String) = line.replace(" ", "")
                val lines = (0 until printed.count).flatMap { drawer.text(it).lines() }.map { it.trim() }.filter { it.isNotEmpty() }
                assertEquals(text.lines().map(::bare), lines.map(::bare))
            }
        } finally {
            drawer.close()
        }
    }

    // Two names that are the same for the storage of a phone
    @Test
    fun onlyCapitalsChange() {
        val file = File(folder, "Roadmap.md").apply { writeText("plan") }
        app.phone.rename(file.path, File(folder, "ROADMAP.md").path)
        assertEquals(listOf("ROADMAP.md"), folder.list()!!.toList())
        assertEquals("plan", File(folder, "ROADMAP.md").readText())
    }

    // Android's own reader of XML is another one than in the tests without a phone
    @Test
    fun readsWordFiles() {
        val file = File(folder, "letter.docx")
        val xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body><w:p><w:pPr><w:pStyle w:val=\"Heading2\"/></w:pPr><w:r><w:t>Käse &amp; Brot</w:t></w:r></w:p></w:body></w:document>"
        java.util.zip.ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("word/document.xml"))
            zip.write(xml.toByteArray())
        }
        val block = files.app.data.wordsIn(file.inputStream()).blocks.single()
        assertEquals("Käse & Brot" to 2, block.text to block.level)
        val sheets = File(folder, "costs.xlsx")
        java.util.zip.ZipOutputStream(sheets.outputStream()).use { zip ->
            for ((name, inside) in listOf(
                "xl/workbook.xml" to "<workbook xmlns:r=\"x\"><sheets><sheet name=\"Costs\" r:id=\"a\"/></sheets></workbook>",
                "xl/_rels/workbook.xml.rels" to "<Relationships><Relationship Id=\"a\" Target=\"worksheets/sheet1.xml\"/></Relationships>",
                "xl/worksheets/sheet1.xml" to "<worksheet><sheetData><row><c t=\"s\"><v>0</v></c><c s=\"0\"><v>46217</v></c></row></sheetData></worksheet>",
                "xl/sharedStrings.xml" to "<sst><si><t>Fähre &amp; Bus</t></si></sst>",
                "xl/styles.xml" to "<styleSheet><cellXfs><xf numFmtId=\"14\"/></cellXfs></styleSheet>",
            )) {
                zip.putNextEntry(java.util.zip.ZipEntry(name))
                zip.write(inside.toByteArray())
            }
        }
        assertEquals(listOf(listOf("Fähre & Bus", "14 Jul 2026")), files.app.data.sheetsIn { sheets.inputStream() }.blocks.last().rows)
    }

    // Out of the locked folder nothing is written anywhere on the way
    @Test
    fun drawsLockedFiles() = runBlocking {
        val drawer = files.app.pages.Drawers.make(app)
        val locked = app.locked
        val made = !locked.exists()
        try {
            if (made) locked.make("correct horse") else locked.open("correct horse")
            val picture = File(folder, "red.png")
            picture.outputStream().use { android.graphics.Bitmap.createBitmap(3000, 1000, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.RED) }.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            locked.add(app.phone.item(picture.path)!!)
            locked.add(app.phone.item(pdf(android.graphics.Color.GREEN).path)!!)
            locked.refresh()
            suspend fun file(name: String) = OpenFiles.openLocked(app, locked.files.first { it.name == name }.id, isOurs = true)
            val drawn = drawer.picture(file("red.png"), 600, 600)
            assertEquals(600 to 200, drawn.width to drawn.height)
            assertEquals(android.graphics.Color.RED, drawn.getPixel(300, 100))
            assertEquals(1, drawer.openPdf(file("drawn.pdf")))
            assertEquals(android.graphics.Color.GREEN, drawer.page(0, 200, 300).getPixel(100, 100))
            // Or it would keep the folder open
            assertEquals(0, locked.reading.get())
            // Small pictures for the list
            val small = files.app.data.LockedPlace(locked).list("")
            for ((name, color) in listOf("red.png" to android.graphics.Color.RED, "drawn.pdf" to android.graphics.Color.GREEN)) {
                val item = small.first { it.name == name }
                assertEquals(name, color, app.thumbs.load(item)!!.getPixel(40, 40))
                assertTrue(app.thumbs.ready(item) != null)
            }
            // Locked: what is open can't be read any more either
            val open = file("red.png")
            var isTold = false
            val end = locked.whenClosed { isTold = true }
            instrumentation.runOnMainSync { app.lock() }
            end()
            assertTrue(isTold)
            assertTrue(small.all { app.thumbs.ready(it) == null })
            assertFails("locked") { ParcelFileDescriptor.AutoCloseInputStream(open).use { it.read() } }
            locked.open("correct horse")
        } finally {
            drawer.close()
            locked.files.filter { it.name in setOf("red.png", "drawn.pdf") }.forEach(locked::remove)
            instrumentation.runOnMainSync { app.lock() }
        }
    }

    // Android reads these with programs that can't be reached from the process without rights
    @Test
    fun drawsHeic() = runBlocking {
        val file = File(folder, "photo.heic")
        file.outputStream().use { output -> instrumentation.context.assets.open("photo.heic").use { it.copyTo(output) } }
        val drawer = files.app.pages.Drawers.make(app)
        try {
            val drawn = drawer.picture(open(file), 100, 100)
            assertEquals(100, maxOf(drawn.width, drawn.height))
            assertTrue(android.graphics.Color.red(drawn.getPixel(50, 25)) > 180)
        } finally {
            drawer.close()
        }
    }

    @Test
    fun lockedAndBack() = runBlocking {
        val phone = app.phone
        val locked = Locked(app, phone) { folder.path }
        val text = "secret".repeat(100_000)
        val file = File(folder, "diary.txt").apply { writeText(text) }
        locked.make("correct horse")
        locked.add(phone.item(file.path)!!, "Travel/Day 1")
        locked.close()
        locked.open("correct horse")
        assertEquals("Travel/Day 1", locked.files.single().folder)
        val back = locked.takeOut(locked.files.single(), folder.path)
        assertEquals(text, File(back).readText())
        assertFalse(back == file.path)
    }

    // Three seconds of a tone
    private fun sound(name: String) = File(folder, name).also { file ->
        val rate = 8_000
        val data = java.nio.ByteBuffer.allocate(44 + rate * 3 * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        data.put("RIFF".toByteArray()).putInt(36 + rate * 3 * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        data.put("data".toByteArray()).putInt(rate * 3 * 2)
        for (i in 0 until rate * 3) data.putShort((Math.sin(i * 0.3) * 3_000).toInt().toShort())
        file.writeBytes(data.array())
    }

    // Android's own player reads the encrypted file piece by piece
    @Test
    fun playsLockedFiles() = runBlocking {
        val locked = app.locked
        shell("screenrecord --time-limit 3 --size 480x800 ${folder.path}/film.mp4")
        val film = File(folder, "film.mp4")
        assertTrue("no film", film.length() > 0)
        val made = !locked.exists()
        var player: files.app.play.Player? = null
        suspend fun open(name: String, isFilm: Boolean) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
            files.app.play.Players.make(app, files.app.data.LockedPlace(locked).list("").first { it.name == name }, isFilm).also {
                player = it
                it.open()
            }
        }
        try {
            if (made) locked.make("correct horse") else locked.open("correct horse")
            locked.add(app.phone.item(sound("tone.wav").path)!!)
            locked.add(app.phone.item(film.path)!!)
            locked.refresh()
            val tone = open("tone.wav", false)
            waitFor("the tone ${tone.error}") { tone.isReady }
            assertFalse(tone.isPlaying)
            instrumentation.runOnMainSync { tone.play() }
            var length = 0
            instrumentation.runOnMainSync { length = tone.length }
            assertTrue("$length", length in 2_900..3_100)
            waitFor("playing") {
                var at = 0
                instrumentation.runOnMainSync { at = tone.at }
                at > 500
            }
            waitFor("the end") { tone.isEnded }
            instrumentation.runOnMainSync { tone.close() }
            val moving = open("film.mp4", true)
            waitFor("the film ${moving.error}") { moving.isReady && moving.size.width > 0 }
            assertEquals(480 to 800, moving.size.width to moving.size.height)
            assertTrue("a frame", app.thumbs.load(files.app.data.LockedPlace(locked).list("").first { it.name == "film.mp4" }) != null)
        } finally {
            instrumentation.runOnMainSync { player?.close() }
            locked.files.filter { it.name in setOf("tone.wav", "film.mp4") }.forEach(locked::remove)
            instrumentation.runOnMainSync { app.lock() }
        }
    }

    // Android takes the location out of photos that belong to another app, unless a file manager reads them
    @Test
    fun photosKeepTheirLocation() = runBlocking {
        val photo = instrumentation.context.assets.open("photo.jpg").use { it.readBytes() }
        File(folder, "own.jpg").writeBytes(photo)
        // By the shell, so it is not this app's own photo
        shell("cp ${folder.path}/own.jpg ${folder.path}/foreign.jpg")
        shell("content call --uri content://media --method scan_volume --arg external_primary")
        val foreign = File(folder, "foreign.jpg")
        org.junit.Assert.assertArrayEquals(photo, foreign.readBytes())
        val item = app.phone.item(foreign.path)!!
        val facts = files.app.data.insideOf(app, item).associate { it.name to it.value }
        assertEquals("60.16990, 24.93840", facts[R.string.location])
        assertEquals("14 Jul 2026 · 15:30", facts[R.string.taken])
        assertEquals("2026-07-14 15.30.12", files.app.data.nameInside(item))
        val to = File(folder, "to").apply { mkdirs() }
        files.app.data.Transfer(app.bin, false, { throw AssertionError() }).run(listOf(item), app.phone, to.path)
        org.junit.Assert.assertArrayEquals(photo, File(to, "foreign.jpg").readBytes())
        // As another app gets it
        val uri = androidx.core.content.FileProvider.getUriForFile(app, app.packageName + ".files", foreign)
        org.junit.Assert.assertArrayEquals(photo, app.contentResolver.openInputStream(uri)!!.use { it.readBytes() })
        val clean = File(folder, "clean.jpg")
        files.app.data.copyWithoutLocation(item, clean)
        assertEquals(null, androidx.exifinterface.media.ExifInterface(clean).latLong)
    }

    // Material Files, issue 1664: "Save as" to the place where the file already is deleted it. Here with Android's own address of the file.
    @Test
    fun savedOverItself() = runBlocking {
        val file = File(folder, "letter.txt")
        shell("cp /system/etc/hosts ${file.path}")
        shell("content call --uri content://media --method scan_volume --arg external_primary")
        val text = file.readText()
        assertTrue(text.isNotEmpty())
        val table = android.provider.MediaStore.Files.getContentUri("external")
        val id = app.contentResolver.query(table, arrayOf("_id"), "_data=?", arrayOf(file.path), null)!!.use {
            assertTrue("Android's index doesn't know it", it.moveToFirst())
            it.getLong(0)
        }
        val given = files.app.ui.GivenPlace(app.contentResolver, listOf(android.content.ContentUris.withAppendedId(table, id)))
        assertEquals("letter.txt", given.items().single().name)
        val work = files.app.data.Transfer(app.bin, false, { files.app.data.Answer(files.app.data.Clash.REPLACE, false) }, check = true)
        work.run(given.items(), app.phone, folder.path)
        work.checkAll()
        work.close()
        assertTrue(work.failed.isEmpty())
        assertEquals(text, file.readText())
        assertEquals(0, files.app.data.undo(work.steps, app.bin))
        assertEquals(text, file.readText())
    }

    @Test
    fun knowsAnApp() {
        val file = File(folder, "own.apk")
        File(app.packageCodePath).copyTo(file)
        val facts = files.app.data.insideOf(app, app.phone.item(file.path)!!).associate { it.name to it.value }
        assertEquals(app.packageName, facts[R.string.app_id])
        assertEquals(app.getString(R.string.installed_same), facts[R.string.installed])
        assertEquals(app.getString(R.string.maker_same), facts[R.string.maker])
        assertTrue(facts.toString(), Regex("([0-9A-F]{2}:){31}[0-9A-F]{2}").matches(facts[R.string.fingerprint_of_app].orEmpty()))
        assertTrue(facts[R.string.may_ask_for].orEmpty().isNotEmpty())
    }

    // As a browser saves a download. The date of the folder is what this app sees of it.
    @Test
    fun openFolderSeesDownloads() {
        val name = "Files-test-downloads"
        val downloads = File(Environment.getExternalStorageDirectory(), "Download/$name").apply { mkdirs() }
        File(downloads, "old.txt").writeText("old")
        val activity = instrumentation.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(EXTRA_FOLDER, downloads.path))
        try {
            waitFor("old.txt") { rule.onAllNodes(hasText("old.txt")).fetchSemanticsNodes().isNotEmpty() }
            Thread.sleep(1_500)
            val about = android.content.ContentValues().apply {
                put("_display_name", "saved.txt")
                put("mime_type", "text/plain")
                put("relative_path", "Download/$name")
                put("is_pending", 1)
            }
            val uri = app.contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, about)!!
            app.contentResolver.openOutputStream(uri)!!.use { it.write("saved".toByteArray()) }
            app.contentResolver.update(uri, android.content.ContentValues().apply { put("is_pending", 0) }, null, null)
            waitFor("saved.txt") { rule.onAllNodes(hasText("saved.txt")).fetchSemanticsNodes().isNotEmpty() }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            downloads.deleteRecursively()
        }
    }

    @Test
    fun openFolderSeesNewFiles() {
        File(folder, "old.txt").writeText("old")
        val activity = instrumentation.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(EXTRA_FOLDER, folder.path))
        try {
            waitFor("old.txt") { rule.onAllNodes(hasText("old.txt")).fetchSemanticsNodes().isNotEmpty() }
            Thread.sleep(1_000)
            shell("cp /system/etc/hosts ${folder.path}/downloaded.txt")
            waitFor("downloaded.txt") { rule.onAllNodes(hasText("downloaded.txt")).fetchSemanticsNodes().isNotEmpty() }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }
}

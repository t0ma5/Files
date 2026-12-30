package files.app

import files.app.data.Bin
import files.app.data.ZipChange
import files.app.data.change
import files.app.data.planToAdd
import androidx.test.platform.app.InstrumentationRegistry
import files.app.data.ArchiveKind
import files.app.data.ArchivePlace
import files.app.data.NeedsPassword
import files.app.data.PhonePlace
import files.app.data.Trouble
import files.app.data.compress
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

// The native library itself. The tests without a phone have only an imitation of it.
class RealArchiveTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val inside = File(instrumentation.targetContext.cacheDir, "archives")
    private val phone = PhonePlace { listOf(inside.path) }

    @Before
    fun before() {
        inside.deleteRecursively()
        inside.mkdirs()
    }

    @After
    fun after() {
        inside.deleteRecursively()
    }

    // Made by .github/samples.py
    private fun sample(name: String) = File(inside, name).apply { instrumentation.context.assets.open(name).use { input -> outputStream().use(input::copyTo) } }

    private fun tree(folder: File) = folder.walkTopDown().filter { it != folder }.map { it.relativeTo(folder).path + if (it.isFile) "=" + it.readBytes().contentHashCode() else "" }.sorted().toList()

    private fun make(kind: ArchiveKind, password: String? = null): ArchivePlace = runBlocking {
        val from = File(inside, "Äiti 母").apply { mkdirs() }
        File(from, "empty").mkdirs()
        File(from, "none.txt").writeText("")
        File(from, "deep/er").mkdirs()
        File(from, "deep/er/two.txt").writeText("two\n")
        // More than one block, and nothing that gets smaller
        File(from, "large.bin").writeBytes(kotlin.random.Random(7).nextBytes(3_000_001))
        val path = compress(listOf(phone.item(from.path)!!), kind, password, phone, inside.path, "a" + kind.ending) {}
        ArchivePlace(File(path), "a", null)
    }

    private fun takeOut(archive: ArchivePlace): File = runBlocking {
        val to = File(inside, "to").apply {
            deleteRecursively()
            mkdirs()
        }
        archive.extract(archive.list("").map { it.path }, "", phone, to.path) {}
        to
    }

    @Test
    fun everyKindAndBack() {
        for (kind in ArchiveKind.entries) {
            val archive = make(kind)
            runBlocking { archive.open() }
            assertEquals(kind.name, listOf("Äiti 母"), archive.list("").map { it.name })
            assertEquals("two\n", archive.read("Äiti 母/deep/er/two.txt").use { it.readBytes().decodeToString() })
            assertEquals(kind.name, tree(File(inside, "Äiti 母")), tree(File(takeOut(archive), "Äiti 母")))
        }
    }

    @Test
    fun zipWithPassword() {
        val archive = make(ArchiveKind.ZIP, "correct horse ä")
        runBlocking { archive.open() }
        assertTrue(archive.hasEncrypted)
        for (password in listOf(null, "wrong")) {
            archive.password = password
            try {
                takeOut(archive)
                fail("Opened with $password")
            } catch (e: NeedsPassword) {
                assertEquals(password != null, e.isWrong)
            }
        }
        archive.password = "correct horse ä"
        assertEquals(tree(File(inside, "Äiti 母")), tree(File(takeOut(archive), "Äiti 母")))
    }

    private val bin = Bin(phone, { listOf(inside.path) })
    private fun ArchivePlace.change(what: ZipChange) = runBlocking { change(what, phone, bin) {} }

    // Java reads it in its own way
    private fun insideOf(file: File) = java.util.zip.ZipFile(file).use { zip -> zip.entries().asSequence().associate { it.name to zip.getInputStream(it).readBytes().decodeToString() } }

    @Test
    fun zipIsChanged() {
        val archive = make(ArchiveKind.ZIP)
        val from = File(inside, "Äiti 母")
        val more = File(inside, "more").apply { mkdirs() }
        File(more, "four.txt").writeText("four")
        File(from, "none.txt").delete()
        runBlocking {
            archive.open()
            archive.change(ZipChange(remove = setOf("Äiti 母/none.txt")))
            archive.change(ZipChange(rename = "Äiti 母/deep" to "very deep"))
            archive.change(archive.planToAdd(listOf(phone.item(more.path)!!), "Äiti 母") { throw AssertionError() }, phone, bin) {}
            archive.renew()
        }
        File(from, "deep").renameTo(File(from, "very deep"))
        more.renameTo(File(from, "more"))
        assertEquals(tree(from), tree(File(takeOut(archive), "Äiti 母")))
        assertEquals("four", insideOf(archive.file)["Äiti 母/more/four.txt"])
        // Down to nothing, and up again
        archive.change(ZipChange(remove = setOf("Äiti 母")))
        runBlocking { archive.renew() }
        assertEquals(0, archive.list("").size)
        archive.change(ZipChange(add = mapOf("one.txt" to phone.item(File(from, "more/four.txt").path))))
        assertEquals(mapOf("one.txt" to "four"), insideOf(archive.file))
    }

    @Test
    fun zipWithPasswordIsChanged() {
        val archive = make(ArchiveKind.ZIP, "correct horse")
        val from = File(inside, "Äiti 母")
        runBlocking { archive.open() }
        // These two don't need it
        archive.change(ZipChange(remove = setOf("Äiti 母/none.txt")))
        archive.change(ZipChange(rename = "Äiti 母/large.bin" to "larger.bin"))
        File(from, "none.txt").delete()
        File(from, "large.bin").renameTo(File(from, "larger.bin"))
        for (password in listOf(null, "wrong")) {
            archive.password = password
            try {
                runBlocking { archive.checkPassword() }
                fail("Took $password")
            } catch (e: NeedsPassword) {
                assertEquals(password != null, e.isWrong)
            }
        }
        archive.password = "correct horse"
        val more = File(from, "more.txt").apply { writeText("more") }
        runBlocking {
            archive.checkPassword()
            archive.change(archive.planToAdd(listOf(phone.item(more.path)!!), "Äiti 母") { throw AssertionError() }, phone, bin) {}
            archive.renew()
        }
        assertEquals(tree(from), tree(File(takeOut(archive), "Äiti 母")))
        // What came in is locked too
        archive.password = null
        try {
            archive.read("Äiti 母/more.txt").use { it.readBytes() }
            fail("Not locked")
        } catch (_: NeedsPassword) {
        }
    }

    // Names from the time before Unicode, as Windows still writes them
    @Test
    fun oldNamesAreChanged() {
        val file = File(inside, "old.zip")
        java.util.zip.ZipOutputStream(file.outputStream(), java.nio.charset.Charset.forName("IBM437")).use { zip ->
            for (name in listOf("Hyvää/yö.txt", "Hyvää/päivä.txt")) {
                zip.putNextEntry(java.util.zip.ZipEntry(name))
                zip.write(name.toByteArray())
            }
        }
        val archive = ArchivePlace(file, "old.zip", null)
        runBlocking { archive.open() }
        assertEquals(setOf("Hyvää/yö.txt", "Hyvää/päivä.txt"), archive.files().keys)
        archive.change(ZipChange(rename = "Hyvää/yö.txt" to "ilta 母.txt"))
        runBlocking { archive.renew() }
        assertEquals(setOf("Hyvää/ilta 母.txt", "Hyvää/päivä.txt"), archive.files().keys)
        archive.change(ZipChange(rename = "Hyvää" to "Näkemiin"))
        assertEquals(mapOf("Näkemiin/ilta 母.txt" to "Hyvää/yö.txt", "Näkemiin/päivä.txt" to "Hyvää/päivä.txt"), insideOf(file))
    }

    @Test
    fun rar() {
        val old = ArchivePlace(sample("old.rar"), "old.rar", null)
        runBlocking { old.open() }
        assertEquals("test text document\r\n", old.read("test.txt").use { it.readBytes().decodeToString() })
        assertTrue(File(takeOut(old), "testdir/test.txt").isFile)
        val new = ArchivePlace(sample("new.rar"), "new.rar", null)
        runBlocking { new.open() }
        assertEquals(1200L, File(takeOut(new), "test.bin").length())
    }

    @Test
    fun otherTars() {
        for (name in listOf("a.tar.xz", "a.tar.bz2")) {
            val archive = ArchivePlace(sample(name), name, null)
            runBlocking { archive.open() }
            assertEquals(name, 1, archive.leftOut)
            assertEquals("1", File(takeOut(archive), "Äiti/one.txt").readText())
            assertFalse(File(inside, "evil.txt").exists())
        }
    }

    // The library can't open these. The app must say so, and leave nothing half done that looks whole.
    @Test
    fun encryptedOnesAreRefusedInPlainWords() {
        for (name in listOf("encrypted-old.rar", "encrypted-new.rar", "encrypted.7z")) {
            val archive = ArchivePlace(sample(name), name, "password")
            try {
                runBlocking { archive.open() }
                takeOut(archive)
                fail("$name was opened")
            } catch (e: Trouble) {
                assertEquals(name, R.string.archive_encrypted, e.text)
            }
        }
    }

    @Test
    fun brokenOnesAreRefused() {
        val whole = make(ArchiveKind.TAR).file
        val half = File(inside, "half.tar.gz").apply { writeBytes(whole.readBytes().copyOf((whole.length() / 2).toInt())) }
        val none = File(inside, "none.zip").apply { writeText("This is no archive") }
        for (file in listOf(half, none)) {
            try {
                ArchivePlace(file, file.name, null).also { runBlocking { it.open() } }.let(::takeOut)
                fail(file.name)
            } catch (e: IOException) {
                assertTrue(e.toString(), e is Trouble && e.text == R.string.archive_broken)
            }
        }
    }
}

package files.app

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

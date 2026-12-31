package files.app

import files.app.data.ZipChange
import files.app.data.change
import files.app.data.planToAdd
import files.app.data.without
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import files.app.data.Answer
import files.app.data.ArchiveKind
import files.app.data.ArchivePlace
import files.app.data.Bin
import files.app.data.Clash
import files.app.data.Clashing
import files.app.data.Item
import files.app.data.BackupPair
import files.app.data.Difference
import files.app.data.Different
import files.app.data.Where
import files.app.data.backupsIn
import files.app.data.leftoversIn
import files.app.data.planOf
import files.app.data.Found
import files.app.data.Kind
import files.app.data.Place
import files.app.data.isPart
import files.app.data.partName
import files.app.data.waitingName
import files.app.data.Locked
import files.app.data.NeedsPassword
import files.app.data.NewNames
import files.app.data.PhonePlace
import files.app.data.SearchFor
import files.app.data.Settings
import files.app.data.Sort
import files.app.data.Transfer
import files.app.data.Trouble
import files.app.data.bytesOf
import files.app.data.compare
import files.app.data.compareNames
import files.app.data.compress
import files.app.data.findDuplicates
import files.app.data.freeName
import files.app.data.hashOf
import files.app.data.identitiesIn
import files.app.data.kindOf
import files.app.data.newNames
import files.app.data.passwordIdentity
import files.app.data.passwordRecipient
import files.app.data.problemWith
import files.app.data.problemWithAll
import files.app.data.recipientsIn
import files.app.data.safePath
import files.app.data.scan
import files.app.data.simple
import files.app.data.seal
import files.app.data.search
import files.app.data.sizeText
import files.app.data.sorted
import files.app.data.splitName
import files.app.data.textOf
import files.app.data.undo
import files.app.data.unseal
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import android.graphics.Bitmap
import androidx.exifinterface.media.ExifInterface

private const val DAY = 24 * 3600_000L

// What must never lose a file, with real files in a temporary folder
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class EngineTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private lateinit var inside: File
    private lateinit var card: File
    private lateinit var phone: PhonePlace
    private lateinit var bin: Bin
    private var now = System.currentTimeMillis()

    @Before
    fun before() {
        inside = temporary.newFolder("phone")
        card = temporary.newFolder("card")
        val storages = { listOf(inside.path, card.path) }
        phone = PhonePlace(storages)
        bin = Bin(phone, storages) { now }
        ZipTools.use()
    }

    private fun item(file: File): Item = phone.item(file.path)!!
    private fun answer(clash: Clash, forAll: Boolean = false): suspend (Clashing) -> Answer = { Answer(clash, forAll) }
    private val never: suspend (Clashing) -> Answer = { throw AssertionError("Asked about ${it.item.path}") }

    private fun transfer(isMove: Boolean, items: List<File>, to: File, ask: suspend (Clashing) -> Answer = never) = runBlocking {
        Transfer(bin, isMove, ask).apply { run(items.map(::item), phone, to.path) }
    }

    // Everything below a folder, without the bin
    private fun tree(folder: File) = folder.walkTopDown().onEnter { it.name != ".files-bin" }.filter { it != folder }.map { it.relativeTo(folder).path.replace('\\', '/') + if (it.isFile) "=" + it.readText() else "" }.sorted().toList()

    // Copying and moving

    @Test
    fun copyKeepsEverything() {
        val old = inside.with("a/b/one.txt", "1", age = 5 * DAY)
        inside.with("a/two.txt", "2")
        val to = File(inside, "to").apply { mkdir() }
        val done = transfer(false, listOf(File(inside, "a")), to)
        assertEquals(emptyList<Any>(), done.failed)
        assertEquals(listOf("a", "a/b", "a/b/one.txt=1", "a/two.txt=2"), tree(to))
        assertEquals(old.lastModified() / 1000, File(to, "a/b/one.txt").lastModified() / 1000)
        assertEquals(0, undo(done.steps, bin))
        assertEquals(emptyList<String>(), tree(to))
        assertTrue(old.exists())
    }

    @Test
    fun copyBesideItselfGetsAnotherName() {
        val file = inside.with("one.txt")
        transfer(false, listOf(file), inside)
        assertEquals(2, inside.list()!!.size)
        // Moving to where it is does nothing
        transfer(true, listOf(file), inside)
        assertEquals(2, inside.list()!!.size)
    }

    @Test
    fun moveInsideOneStorageCanBeUndone() {
        inside.with("a/one.txt")
        val to = File(inside, "to").apply { mkdir() }
        val done = transfer(true, listOf(File(inside, "a")), to)
        assertTrue(done.canUndo)
        assertEquals(listOf("a", "a/one.txt=a/one.txt"), tree(to))
        assertEquals(0, undo(done.steps, bin))
        assertTrue(File(inside, "a/one.txt").exists())
    }

    @Test
    fun moveToTheCard() {
        inside.with("a/b/one.txt", "1")
        inside.with("a/.hidden", "h")
        transfer(true, listOf(File(inside, "a")), card)
        assertFalse(File(inside, "a").exists())
        assertEquals(listOf("a", "a/.hidden=h", "a/b", "a/b/one.txt=1"), tree(card))
    }

    @Test
    fun replacedGoesToTheBinAndComesBack() {
        val new = inside.with("a/one.txt", "new")
        val old = inside.with("to/one.txt", "old")
        for (isMove in listOf(false, true)) {
            // Undoing a copy puts it into the bin as well
            now += 1_000
            val done = transfer(isMove, listOf(new), old.parentFile!!, answer(Clash.REPLACE))
            assertEquals("new", old.readText())
            assertEquals("old", File(bin.list().first().item.path).readText())
            assertEquals(0, undo(done.steps, bin))
            assertEquals("old", old.readText())
            assertEquals("new", new.readText())
        }
    }

    @Test
    fun keepBothAndSkip() {
        val new = inside.with("a/one.txt", "new")
        val old = inside.with("to/one.txt", "old")
        transfer(true, listOf(new), old.parentFile!!, answer(Clash.SKIP))
        assertEquals("new", new.readText())
        transfer(true, listOf(new), old.parentFile!!, answer(Clash.KEEP_BOTH))
        assertFalse(new.exists())
        assertEquals("old", old.readText())
        assertEquals(2, old.parentFile!!.list()!!.size)
    }

    @Test
    fun foldersAreJoined() {
        inside.with("a/x/one.txt", "new")
        inside.with("a/x/two.txt", "new")
        inside.with("to/x/one.txt", "old")
        inside.with("to/x/three.txt", "old")
        var asked = 0
        transfer(true, listOf(File(inside, "a/x")), File(inside, "to")) {
            asked++
            Answer(Clash.SKIP, false)
        }
        assertEquals(1, asked)
        assertEquals(listOf("x", "x/one.txt=old", "x/three.txt=old", "x/two.txt=new"), tree(File(inside, "to")))
        // What was skipped is still in the old place
        assertEquals(listOf("x", "x/one.txt=new"), tree(File(inside, "a")))
    }

    @Test
    fun oneAnswerForAll() {
        for (name in listOf("1", "2", "3")) {
            inside.with("a/$name", "new")
            inside.with("to/$name", "old")
        }
        var asked = 0
        transfer(false, File(inside, "a").listFiles()!!.toList(), File(inside, "to")) {
            asked++
            Answer(Clash.REPLACE, true)
        }
        assertEquals(1, asked)
        assertTrue(File(inside, "to").listFiles()!!.all { it.readText() == "new" })
    }

    @Test
    fun notIntoItself() {
        inside.with("a/b/one.txt")
        val done = transfer(true, listOf(File(inside, "a")), File(inside, "a/b"))
        assertEquals(1, done.failed.size)
        assertTrue(File(inside, "a/b/one.txt").exists())
        // Replacing the folder that holds it would delete both
        inside.with("c/c")
        val inner = transfer(true, listOf(File(inside, "c/c")), inside, answer(Clash.REPLACE))
        assertEquals(0, inner.steps.size)
        assertTrue(File(inside, "c/c").isFile)
    }

    @Test
    fun stoppedMoveLosesNothing() {
        repeat(5) { inside.with("a/$it.txt", "x".repeat(300_000)) }
        runBlocking {
            var reports = 0
            val transfer = Transfer(bin, true, never) { if (++reports == 6) throw CancellationException("stopped") }
            try {
                transfer.run(listOf(item(File(inside, "a"))), phone, card.path)
                fail("Not stopped")
            } catch (_: CancellationException) {
            }
        }
        val all = (inside.walk() + card.walk()).filter { it.isFile }.toList()
        assertEquals((0 until 5).map { "$it.txt" }, all.map { it.name }.sorted())
        assertTrue(all.all { it.length() == 300_000L })
    }

    @Test
    fun linksAreNotFollowed() {
        val outside = temporary.newFolder("outside").with("keep.txt")
        val folder = File(inside, "a").apply { mkdir() }
        Files.createSymbolicLink(File(folder, "link").toPath(), outside.parentFile!!.toPath())
        val done = transfer(false, listOf(folder), card)
        assertEquals(1, done.failed.size)
        val thing = bin.put(item(folder))
        bin.deleteForGood(thing)
        assertTrue(outside.exists())
    }

    @Test
    fun replaceWithoutBinKeepsTheOldOneUntilTheNewIsThere() = runBlocking {
        // Without a bin, and it breaks while the new one gets its name
        class Weak : Place by phone {
            override val id = "weak"
            override fun hasBin(path: String) = false
            override fun item(path: String) = phone.item(path)?.copy(place = this)
            override fun rename(from: String, to: String) = if (isPart(File(from).name)) throw IOException("broken") else phone.rename(from, to)
        }
        val new = inside.with("a/one.txt", "new")
        val old = card.with("one.txt", "old")
        val done = Transfer(bin, true, answer(Clash.REPLACE)).apply { run(listOf(item(new)), Weak(), card.path) }
        assertEquals(1, done.failed.size)
        assertEquals("old", old.readText())
        assertEquals("new", new.readText())
        assertEquals(listOf("one.txt"), card.list()!!.toList())
    }

    @Test
    fun nothingIsDeletedByLooking() {
        val left = inside.with(".files-part-1000-5", "maybe the only copy")
        inside.with(partName(), "being written")
        assertEquals(listOf(left.name), phone.list(inside.path).map { it.name })
        assertTrue(left.exists())
        // While names are changed the files can be seen
        assertFalse(isPart(waitingName("photo.jpg")))
        assertTrue(waitingName("photo.jpg").endsWith("photo.jpg"))
    }

    // The bin

    @Test
    fun binGivesBack() {
        val file = inside.with("a/one.txt")
        val thing = bin.put(item(file))
        assertFalse(file.exists())
        assertEquals(listOf("one.txt"), bin.list().map { it.item.name })
        // The folder is gone, and is made again
        File(inside, "a").delete()
        assertEquals(file.path, bin.restore(thing))
        assertTrue(bin.list().isEmpty())
        // Somebody took the name meanwhile
        val again = bin.put(item(file))
        inside.with("a/one.txt", "other")
        assertFalse(file.path == bin.restore(again))
        assertEquals("other", file.readText())
    }

    @Test
    fun binForgetsAfterThirtyDays() {
        bin.put(item(inside.with("old.txt")))
        now += 20 * DAY
        bin.put(item(card.with("new.txt")))
        assertEquals(listOf(30, 10), bin.list().map { it.daysLeft(now) })
        now += 11 * DAY
        bin.removeOld()
        assertEquals(listOf("new.txt"), bin.list().map { it.item.name })
    }

    @Test
    fun binRefusesTheMainFolders() {
        for (file in listOf(inside, File(inside, "Android").apply { mkdir() })) {
            try {
                bin.put(item(file))
                fail(file.path)
            } catch (_: Trouble) {
            }
            assertTrue(file.exists())
        }
        // Its own folder is not shown
        inside.with("x").let { bin.put(item(it)) }
        assertEquals(listOf("Android"), phone.list(inside.path).map { it.name })
    }

    // Names

    @Test
    fun names() {
        assertNotNull(problemWith(""))
        assertNotNull(problemWith("a/b"))
        assertNotNull(problemWith(".."))
        assertNotNull(problemWith("ä".repeat(128)))
        assertNull(problemWith("ä".repeat(127)))
        assertEquals("backup" to ".tar.gz", splitName("backup.tar.gz"))
        assertEquals(".nomedia" to "", splitName(".nomedia"))
        val taken = hashSetOf("a.txt")
        val free = freeName("a.txt", false) { it in taken }
        assertTrue(free, free != "a.txt" && free.endsWith(".txt"))
        assertTrue(freeName("ä".repeat(125) + ".txt", false) { it.length > 120 && it == "ä".repeat(125) + ".txt" }.toByteArray().size <= 255)
    }

    @Test
    fun manyNamesAtOnce() {
        val items = (1..10).map { item(inside.with("IMG_$it.jpg")) }
        val names = newNames(items, NewNames.Numbered("Lapland", 1))
        assertEquals("Lapland 01.jpg", names.first())
        assertEquals("Lapland 10.jpg", names.last())
        assertNull(problemWithAll(names, listOf("other.jpg")))
        assertNotNull(problemWithAll(names, listOf("lapland 03.jpg")))
        assertEquals("photo_1.jpg", newNames(items, NewNames.Replaced("img", "photo")).first())
        assertNotNull(problemWithAll(listOf("a", "A"), emptyList()))
    }

    @Test
    fun orders() {
        assertEquals(listOf("a1", "a2", "a10", "B"), listOf("a10", "B", "a2", "a1").sortedWith { a, b -> compareNames(simple(a), simple(b)) })
        inside.with("z/x")
        inside.with("a.txt", "12345", age = DAY)
        inside.with("b.jpg", "1")
        val items = phone.list(inside.path)
        assertEquals(listOf("z", "a.txt", "b.jpg"), sorted(items, Sort.NAME, true).map { it.name })
        assertEquals(listOf("a.txt", "b.jpg", "z"), sorted(items, Sort.NAME, false).map { it.name })
        assertEquals(listOf("z", "b.jpg", "a.txt"), sorted(items, Sort.NEWEST, true).map { it.name })
        assertEquals(listOf("z", "a.txt", "b.jpg"), sorted(items, Sort.LARGEST, true).map { it.name })
        assertEquals("5 kB", sizeText(5_000))
        assertEquals("393.0 MB", sizeText(393_000_000))
    }

    // Looking for things

    @Test
    fun searching() = runBlocking {
        inside.with("Documents/Äiti letter.txt")
        inside.with("Documents/deep/aiti.jpg")
        inside.with(".hidden/aiti.txt")
        var found = emptyList<Found>()
        search(phone, listOf(inside.path), SearchFor("aiti"), false) { found = it }
        assertEquals(setOf("Äiti letter.txt", "aiti.jpg"), found.map { it.item.name }.toSet())
        search(phone, listOf(inside.path), SearchFor("aiti", Kind.PICTURE), true) { found = it }
        assertEquals(listOf("aiti.jpg"), found.map { it.item.name })
        search(phone, listOf(inside.path), SearchFor("aiti"), true) { found = it }
        assertEquals(3, found.size)
    }

    @Test
    fun searchingInTexts() = runBlocking {
        inside.with("one.txt", "first line\n  the Key is under the mat\nlast")
        inside.with("key.txt", "nothing")
        inside.with("two.txt", "mat\nand far away a key")
        inside.with("long.md", "x".repeat(500) + " mat key " + "y".repeat(500))
        inside.with("photo.jpg", "key mat")
        inside.with("no.txt", "key mat" + 0.toChar())
        inside.with("huge.log", "key mat" + " ".repeat(2_000_001))
        var found = emptyList<Found>()
        search(phone, listOf(inside.path), SearchFor("key mat"), false) { found = it }
        assertTrue(found.isEmpty())
        search(phone, listOf(inside.path), SearchFor("key mat", inTexts = true), false) { found = it }
        assertEquals(setOf("one.txt", "two.txt", "long.md"), found.map { it.item.name }.toSet())
        assertEquals("the Key is under the mat", found.first { it.item.name == "one.txt" }.line)
        assertEquals("and far away a key", found.first { it.item.name == "two.txt" }.line)
        val long = found.first { it.item.name == "long.md" }.line!!
        assertTrue(long, long.length < 130 && "key" in long)
        // The name is enough, and then no line is shown
        search(phone, listOf(inside.path), SearchFor("key", inTexts = true), false) { found = it }
        assertNull(found.first { it.item.name == "key.txt" }.line)
    }

    @Test
    fun comparing() = runBlocking {
        val time = now - 5 * DAY
        fun both(name: String, one: String, other: String, later: Long = 0) {
            inside.with(name, one).setLastModified(time)
            card.with(name, other).setLastModified(time + later)
        }
        both("same.txt", "1", "1")
        both("deep/same date.txt", "aa", "bb")
        both("deep/other date.txt", "aa", "aa", DAY)
        both("deep/changed.txt", "aa", "bb", DAY)
        both("deep/longer.txt", "aa", "aaa")
        inside.with("deep/new.txt")
        inside.with("only here/a.txt")
        inside.with("only here/b.txt")
        card.with("gone.txt")
        inside.with("kind")
        card.with("kind/x.txt")
        val result = compare(phone, inside.path, phone, card.path)
        fun of(kind: Difference) = result.found.filter { it.kind == kind }.map { listOf(it.folder, (it.first ?: it.second)!!.name).joinToString("/") }.toSet()
        assertEquals(setOf("deep/new.txt", "/only here"), of(Difference.ONLY_FIRST))
        assertEquals(setOf("/gone.txt"), of(Difference.ONLY_SECOND))
        assertEquals(setOf("deep/changed.txt", "deep/longer.txt", "/kind"), of(Difference.OTHER))
        assertTrue(of(Difference.UNREAD).isEmpty())
        // Same size and date count as the same
        assertEquals(3, result.same)
    }

    @Test
    fun aFolderThatCantBeReadIsNotMissing() = runBlocking {
        inside.with("deep/one.txt")
        card.with("deep/one.txt")
        val broken = object : Place by phone {
            override fun list(path: String) = if (path.endsWith("deep")) throw IOException("broken") else phone.list(path)
        }
        val result = compare(phone, inside.path, broken, card.path)
        assertEquals(listOf(Difference.UNREAD), result.found.map { it.kind })
    }

    @Test
    fun onlyOwnPartsAreHidden() {
        inside.with(".files-part-abc")
        inside.with(partName())
        assertEquals(listOf(".files-part-abc"), phone.list(inside.path).map { it.name })
    }

    // A drive that says it kept a file, but didn't
    @Test
    fun copiesAreReadAgain() = runBlocking {
        val good = inside.with("a/good.txt", "good")
        inside.with("a/bad.txt", "bad file")
        val lying = object : Place by phone {
            override fun item(path: String) = phone.item(path)?.copy(place = this)
            override fun read(path: String) = if (path.endsWith("bad.txt")) "bad fila".byteInputStream() else phone.read(path)
        }
        val work = Transfer(bin, false, never, check = true)
        work.run(listOf(item(File(inside, "a"))), lying, card.path)
        assertTrue(work.failed.isEmpty())
        work.checkAll()
        assertEquals(listOf("bad.txt"), work.failed.map { it.item.name })
        assertEquals(R.string.read_back_wrong, (work.failed[0].why as Trouble).text)
        // Or the next backup would take it for a good one
        assertEquals(listOf("a", "a/good.txt=good"), tree(card))
        assertTrue(good.exists())
        assertEquals(1, work.files)
    }

    // The one that was there comes back, with a bin and without
    @Test
    fun wrongCopyBringsTheOldOneBack() = runBlocking {
        for (withBin in listOf(true, false)) {
            val file = inside.with("new/bad.txt", "new text")
            card.with("bad.txt", "old")
            val drive = if (withBin) phone else object : Place by phone {
                override fun hasBin(path: String) = false
                override fun item(path: String) = phone.item(path)?.copy(place = this)
            }
            val work = Transfer(bin, false, answer(Clash.REPLACE), check = true)
            work.run(listOf(item(file)), drive, card.path)
            val copy = File(card, "bad.txt")
            assertEquals("new text", copy.readText())
            // The drive kept something else, with the same size and date
            val time = copy.lastModified()
            copy.writeText("new tex_")
            copy.setLastModified(time)
            work.checkAll()
            work.close()
            assertEquals(R.string.read_back_wrong, (work.failed.single().why as Trouble).text)
            assertEquals(listOf("bad.txt=old"), tree(card))
            assertEquals(0, undo(work.steps, bin))
            assertEquals(listOf("bad.txt=old"), tree(card))
        }
    }

    // Two files with one name, the second copy is wrong: what was there before both comes back
    @Test
    fun wrongCopyAfterTwo() = runBlocking {
        for (withBin in listOf(true, false)) {
            val files = listOf(inside.with("a/x.txt", "first"), inside.with("b/x.txt", "second"))
            card.with("x.txt", "old")
            val drive = if (withBin) phone else object : Place by phone {
                override fun hasBin(path: String) = false
                override fun item(path: String) = phone.item(path)?.copy(place = this)
            }
            val work = Transfer(bin, false, answer(Clash.REPLACE), check = true)
            work.run(files.map(::item), drive, card.path)
            val copy = File(card, "x.txt")
            assertEquals("second", copy.readText())
            val time = copy.lastModified()
            copy.writeText("secon_")
            copy.setLastModified(time)
            work.checkAll()
            work.close()
            assertEquals(1, work.failed.size)
            assertEquals(listOf("x.txt=old"), tree(card))
            assertEquals(0, undo(work.steps, bin))
            assertEquals(listOf("x.txt=old"), tree(card))
        }
    }

    // Two files with one name go to one folder: the second one is the copy that counts
    @Test
    fun checkKnowsWhatWasReplaced() = runBlocking {
        val files = listOf(inside.with("a/x.txt", "first"), inside.with("b/x.txt", "second one"))
        val work = Transfer(bin, false, answer(Clash.REPLACE), check = true)
        work.run(files.map(::item), phone, card.path)
        work.checkAll()
        assertTrue(work.failed.isEmpty())
        assertEquals(listOf("x.txt=second one"), tree(card))
        // Changed by somebody else before it was read again: it stays
        val other = Transfer(bin, false, never, check = true)
        other.run(listOf(item(inside.with("c.txt", "c"))), phone, card.path)
        card.with("c.txt", "from somebody else")
        other.checkAll()
        assertEquals(R.string.changed_meanwhile, (other.failed.single().why as Trouble).text)
        assertEquals("from somebody else", File(card, "c.txt").readText())
    }

    @Test
    fun movedOnlyWhenReadAgain() = runBlocking {
        val file = inside.with("bad.txt", "bad file")
        val lying = object : Place by phone {
            override fun item(path: String) = phone.item(path)?.copy(place = this)
            override fun read(path: String) = "bad fila".byteInputStream()
        }
        val work = Transfer(bin, true, never, check = true)
        work.run(listOf(item(file)), lying, card.path)
        assertEquals(1, work.failed.size)
        assertEquals("bad file", file.readText())
        assertEquals(emptyList<String>(), tree(card))
    }

    @Test
    fun whatABackupNeeds() = runBlocking {
        val old = now - 5 * DAY
        fun put(folder: File, name: String, text: String, time: Long) = folder.with(name, text).setLastModified(time)
        put(inside, "same.txt", "1", old)
        put(card, "same.txt", "1", old)
        put(inside, "changed.txt", "12", old + DAY)
        put(card, "changed.txt", "1", old)
        put(inside, "newer.txt", "1", old)
        put(card, "newer.txt", "12", old + DAY)
        put(inside, "new/a.txt", "1", old)
        put(card, "only there.txt", "1", old)
        put(inside, "kind", "1", old)
        put(card, "kind/x.txt", "1", old)
        // As on a drive that gives the date of today to each copy
        put(inside, "copied.txt", "aa", old)
        put(card, "copied.txt", "bb", now)
        suspend fun plan(trusts: Boolean) = planOf(compare(phone, inside.path, phone, card.path, trustsNewer = trusts))
        fun names(all: List<Different>) = all.map { (it.first ?: it.second)!!.name }.toSet()
        val plan = plan(true)
        assertEquals(setOf("new"), names(plan.new))
        assertEquals(setOf("changed.txt"), names(plan.changed))
        assertEquals(setOf("newer.txt"), names(plan.newer))
        assertEquals(setOf("kind"), names(plan.left))
        assertEquals(setOf("newer.txt", "copied.txt"), names(plan(false).newer))
    }

    @Test
    fun backupsAreRemembered() {
        val settings = Settings(ApplicationProvider.getApplicationContext<Application>())
        val pair = BackupPair(Where("phone", "/a"), Where("saf:content://x/tree/1", ""), 0, true)
        settings.saveBackup(pair)
        settings.saveBackup(BackupPair(pair.from, pair.to, 7, false))
        settings.saveBackup(BackupPair(pair.to, pair.from, 0, true))
        assertEquals(listOf(7L, 0L), settings.backups.map { it.last })
        assertEquals(pair.to, settings.backups[0].to)
        assertFalse(settings.backups[0].check)
        settings.forgetBackup(pair)
        assertEquals(1, settings.backups.size)
        assertTrue(backupsIn("broken").isEmpty())
    }

    @Test
    fun foldersAndPagesAreKept() {
        val open = files.app.data.OpenFolders(listOf(Where("phone", "/a"), Where("saf:content://x/tree/1", "")), 1)
        assertEquals(open.folders, files.app.data.openIn(files.app.data.textOf(open))?.folders)
        val many = files.app.data.OpenFolders((1..40).map { Where("phone", "/$it") }, 39)
        assertEquals(many.folders, files.app.data.openIn(files.app.data.textOf(many))?.folders)
        for (bad in listOf("", "broken", "{}", "{\"folders\":[]}", "{\"folders\":[{\"place\":1}]}")) assertEquals(null, files.app.data.openIn(bad))
        assertEquals(0, files.app.data.openIn("{\"active\":9,\"folders\":[{\"place\":\"phone\",\"path\":\"/a\"}]}")?.active)
        val settings = Settings(ApplicationProvider.getApplicationContext<Application>())
        for (i in 1..150) settings.keepPage("phone:/a/$i.pdf", i)
        assertEquals(150, settings.pageOf("phone:/a/150.pdf"))
        // Not without end
        assertEquals(0, settings.pageOf("phone:/a/1.pdf"))
        settings.keepPage("phone:/ab.pdf", 3)
        settings.forgetPages("phone:/a")
        assertEquals(0, settings.pageOf("phone:/a/150.pdf"))
        assertEquals(3, settings.pageOf("phone:/ab.pdf"))
    }

    @Test
    fun lockedIsRead() = runBlocking {
        val locked = Locked(ApplicationProvider.getApplicationContext<Application>(), phone) { inside.path }
        locked.make("correct horse")
        val text = "0123456789".repeat(80_000)
        locked.add(item(inside.with("long.txt", text)))
        locked.refresh()
        val place = files.app.data.LockedPlace(locked)
        val file = place.list("").single()
        assertEquals("long.txt", file.name)
        assertEquals(text, place.read(file.path).use { it.readBytes().decodeToString() })
    }

    @Test
    fun longParagraphs() {
        val text = "word ".repeat(3_000).trim()
        val parts = files.app.ui.partsOf(text) { }.filterIsInstance<files.app.ui.Part.Words>()
        assertEquals(3, parts.size)
        assertEquals(text, parts.joinToString("") { it.text.text })
        assertTrue(parts.all { it.text.text.trim().split(' ').all { word -> word == "word" } })
        val signs = "\uD83D\uDE00".repeat(4_000)
        val cut = files.app.ui.partsOf("x$signs") { }.filterIsInstance<files.app.ui.Part.Words>()
        assertEquals("x$signs", cut.joinToString("") { it.text.text })
        assertTrue(cut.none { it.text.text.first().isLowSurrogate() })
        val code = files.app.ui.partsOf("```\nx$signs\n```") { }.filterIsInstance<files.app.ui.Part.Fixed>().flatMap { it.text.lines() }
        assertEquals("x$signs", code.joinToString(""))
        assertTrue(code.none { it.first().isLowSurrogate() })
    }

    @Test
    fun markdownParts() {
        val links = ArrayList<String>()
        fun words(text: String) = files.app.ui.partsOf(text) { links += it }.filterIsInstance<files.app.ui.Part.Words>()
        assertEquals(listOf("One", "two three"), words("# One\n\ntwo\nthree").map { it.text.text })
        assertEquals(listOf("3.", "4.", "•", "☑"), words("3. a\n4. b\n   - c\n\n- [x] d").map { it.mark })
        assertEquals(1, words("> said")[0].quotes)
        val address = words("[a](https://example.org) [b](file:///data/x) [c](javascript:x) [d](intent://x)")[0].text
        assertEquals(1, address.getLinkAnnotations(0, address.length).size)
        // A file that is made to break it
        for (bad in listOf("> ".repeat(20_000) + "x", "*a ".repeat(20_000), "[".repeat(20_000), "- ".repeat(5_000), "|a".repeat(3_000) + "\n" + "|-".repeat(3_000), "a ".repeat(100_000))) {
            words(bad)
            for (part in files.app.ui.partsOf(bad) { }) when (part) {
                is files.app.ui.Part.Words -> assertTrue(part.text.length <= 5_000)
                is files.app.ui.Part.Fixed -> assertTrue(part.text.lines().all { it.length <= 1_000 })
                is files.app.ui.Part.Cells -> assertTrue(part.table.widths.size <= 30)
                else -> Unit
            }
        }
    }

    @Test
    fun eachFolderItsSorting() {
        val settings = Settings(ApplicationProvider.getApplicationContext<Application>())
        settings.sortBy("phone:/a", Sort.NEWEST, isOwn = true)
        settings.sortBy("phone:/b", Sort.LARGEST, isOwn = false)
        assertEquals(Sort.NEWEST, settings.sortingOf("phone:/a"))
        assertEquals(Sort.LARGEST, settings.sortingOf("phone:/c"))
        val text = settings.export()
        settings.sortBy("phone:/a", Sort.NAME, isOwn = false)
        assertFalse(settings.hasOwnSorting("phone:/a"))
        assertTrue(settings.import(text))
        assertEquals(Sort.NEWEST, settings.sortingOf("phone:/a"))
    }

    @Test
    fun leftovers() = runBlocking {
        val old = now - 100 * DAY
        inside.with("Download/old.pdf", age = 100 * DAY)
        inside.with("Download/new.pdf")
        inside.with("Download/.hidden", age = 100 * DAY)
        inside.with("Documents/old.pdf", age = 100 * DAY)
        for (name in listOf("Trip/deep/er", "Music", "Pictures/Old", "Android/data/x", "Full/none", ".secret/none", "Fresh")) File(inside, name).mkdirs()
        inside.with("Full/one.txt")
        inside.walkTopDown().filter { it.isDirectory && it.name != "Fresh" }.forEach { it.setLastModified(old) }
        val scan = scan(phone, listOf(inside.path)) {}
        val found = leftoversIn(scan, listOf(inside.path), ApplicationProvider.getApplicationContext<Application>().packageManager)
        assertEquals(listOf("old.pdf"), found.downloads.map { it.name })
        assertEquals(setOf("Trip", "Pictures/Old", "Full/none"), found.folders.map { it.path.removePrefix(inside.path + "/") }.toSet())
    }

    @Test
    fun partsOfAnApp() {
        val file = File(inside, "game.xapk")
        ZipTools.make(file, "base.apk" to "1", "config.${android.os.Build.SUPPORTED_ABIS[0].replace('-', '_')}.apk" to "1", "split_config.mips.apk" to "1", "config.fi.apk" to "1", "manifest.json" to "{}", "Android/obb/x/main.obb" to "1")
        val parts = partsIn(file)
        assertTrue(parts.hasData)
        assertEquals(4, parts.names.size)
        ZipTools.make(file, "toc.pb" to "", "splits/base.apk" to "")
        for ((name, words) in listOf("game.xapk" to R.string.parts_for_developers, "none.xapk" to R.string.parts_broken)) {
            try {
                partsIn(if (name == "none.xapk") inside.with(name) else file)
                fail(name)
            } catch (e: Trouble) {
                assertEquals(words, e.text)
            }
        }
    }

    @Test
    fun sizeOfTheBin() = runBlocking {
        inside.with("trip/one.txt", "12345")
        inside.with("trip/deep/two.txt", "123")
        bin.put(item(File(inside, "trip")))
        bin.put(item(inside.with("three.txt", "12")))
        assertEquals(10L, bin.list().sumOf { bin.sizeOf(it) })
    }

    @Test
    fun marksOfAList() {
        fun mark(name: String, sort: files.app.data.Sort, isFolder: Boolean = false, size: Long = 5, changed: Long = 1_741_000_000_000) =
            files.app.data.markOf(Item(phone, "/x/$name", name, isFolder, size, changed), sort, "Folders")
        assertEquals(listOf("L", "E", "7", "."), listOf("lapland.png", "\u00c9t\u00e9.png", "7 days.txt", ".hidden").map { mark(it, files.app.data.Sort.NAME) })
        // Of two halves
        assertEquals("\ud83c\udf32", mark("\ud83c\udf32 trees.txt", files.app.data.Sort.NAME))
        assertEquals("March 2025", mark("a.txt", files.app.data.Sort.NEWEST))
        assertNull(mark("a.txt", files.app.data.Sort.NEWEST, changed = -1))
        assertEquals("1.2 GB", mark("a.txt", files.app.data.Sort.LARGEST, size = 1_200_000_000))
        assertEquals("Folders", mark("a", files.app.data.Sort.LARGEST, isFolder = true, size = -1))
        assertEquals("PDF", mark("a.pdf", files.app.data.Sort.KIND))
        assertEquals("Folders", mark("a.b", files.app.data.Sort.KIND, isFolder = true))
        assertNull(mark("a", files.app.data.Sort.KIND))
    }

    @Test
    fun duplicates() = runBlocking {
        val same = "x".repeat(200_000)
        inside.with("a.bin", same, age = 2 * DAY)
        inside.with("deep/b.bin", same)
        inside.with("c.bin", "y" + same.drop(1))
        // Different only in the middle
        inside.with("d.bin", same.replaceRange(77_000, 77_001, "y"))
        inside.with("empty1", "")
        inside.with("empty2", "")
        val scan = scan(phone, listOf(inside.path)) {}
        assertEquals(6, scan.files.size)
        val groups = findDuplicates(scan.files)
        assertEquals(listOf(listOf("a.bin", "b.bin")), groups.map { group -> group.map { it.name } })
        assertEquals("900150983cd24fb0d6963f7d28e17f72", hashOf(item(inside.with("abc", "abc")), "MD5"))
    }

    // Checksums

    // Known ones of "abc"
    private val abc = mapOf(
        "SHA-512" to "ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a2192992a274fc1a836ba3c23a3feebbd454d4423643ce80e2a9ac94fa54ca49f",
        "SHA-256" to "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
        "SHA-1" to "a9993e364706816aba3e25717850c26c9cd0d89d",
        "MD5" to "900150983cd24fb0d6963f7d28e17f72",
    )
    private val good = abc.getValue("SHA-256")
    private val wrong = "0" + good.drop(1)

    private fun sumsIn(file: File) = runBlocking { files.app.data.checkSums(item(file)) }
    private fun statesIn(file: File) = sumsIn(file).files.map { (if (it.folder.isEmpty()) "" else it.folder + "/") + it.item.name + " " + it.state }

    @Test
    fun sumsAreReadOnce() = runBlocking {
        val file = inside.with("abc", "abc")
        var opened = 0
        val counting = object : Place by phone {
            override fun read(path: String): java.io.InputStream {
                opened++
                return phone.read(path)
            }
        }
        var bytes = 0
        assertEquals(abc, files.app.data.sumsOf(item(file).copy(place = counting), abc.keys) { bytes += it })
        assertEquals(1, opened)
        assertEquals(3, bytes)
    }

    @Test
    fun pastedSums() {
        fun result(text: String) = files.app.data.comparePasted(text, abc)?.let { it.kind + if (it.isSame) " same" else " other" }
        for (text in listOf(
            good, good.uppercase(), "  $good\n", "sha256:$good", "SHA-256: $good", "$good  file.apk", "$good *file.apk", "SHA256 (my file.apk) = $good", "The checksum is $good.",
            "\\$good  a\\nb", good.chunked(2).joinToString(":"), "SHA-256: " + good.uppercase().chunked(8).joinToString(" "), good.take(40) + "\n" + good.drop(40),
            // A whole list, also when the field makes one line of it
            "$wrong  other.apk\n$good  file.apk", "$wrong  other.apk $good  file.apk",
            // The name says nothing
            "$good  ${"0".repeat(32)}.zip", "$good  ${"0".repeat(32)}",
        )) assertEquals(text, "SHA-256 same", result(text))
        for ((kind, sum) in abc) assertEquals("$kind same", result(sum))
        assertEquals("SHA-512 same", result(abc.getValue("SHA-512").chunked(64).joinToString("\n")))
        assertEquals("SHA-256 other", result("sha256:$wrong"))
        // The weak one is right, the strong one is not. And a wrong one with the right one as a name.
        assertEquals("SHA-256 other", result("MD5: ${abc["MD5"]} SHA256: $wrong"))
        assertEquals("SHA-256 other", result("$wrong  $good.zip"))
        for (text in listOf("", "hello", good.dropLast(1), good + "0", "BLAKE3: $wrong", "SHA3-256 (file.apk) = $wrong", "SHA512/256: $wrong", "$good.zip")) assertNull(text, result(text))
        assertEquals("SHA-256 same", result("BLAKE3: $wrong\nSHA256: $good"))
        for (text in listOf("SHA512-256: $wrong", "Keccak-256: $wrong", "SHA3-256 checksum: $wrong", "XXH128 (a.apk) = ${"0".repeat(32)}", "b3sum: $wrong")) assertNull(text, result(text))
        // What the file is called says nothing about the kind
        for (text in listOf("SHA256 (b2c-setup.exe) = $good", "app-b3.apk SHA256: $good", "SHA256 (blake (1).txt) = $good")) assertEquals(text, "SHA-256 same", result(text))
        // Over two lines, and not the same: the kind is still the right one
        assertEquals("SHA-256 other", result(wrong.take(40) + "\n" + wrong.drop(40)))
    }

    @Test
    fun namesOfLists() {
        for (name in listOf(
            "SHA256SUMS", "sha256sum.txt", "SHA256SUMS (1)", "SHA256SUMS (2).txt", "SHA256SUMS.asc", "SHASUMS256.txt", "sha512sums", "MD5SUMS", "md5sum.txt", "checksums.txt", "app_1.2_checksums.txt",
            "app-checksums-sha256.txt", "CHECKSUM", "file.iso.sha256", "file.iso.SHA512", "file.iso.md5", "file.sha256sum", "file.sha1", "file.tar.sha256.txt",
        )) assertTrue(name, files.app.data.isSumFile(name))
        for (name in listOf("notes.txt", "sum.txt", "SHA256SUMS.gpg", "sha256.png", "consumsha.txt", "file.sha256.zip", "summary.md", "md5.kt", "sha256sum.c")) assertFalse(name, files.app.data.isSumFile(name))
    }

    @Test
    fun listOfSums() {
        val list = files.app.data.sumListOf(
            listOf(
                "-----BEGIN PGP SIGNED MESSAGE-----", "Hash: SHA256", "", "# made today", "$good  a.txt", "$good *b.txt", "${good.uppercase()} c d.txt", "sha256:$good  e.txt",
                "SHA512 (f (1).txt) = ${abc["SHA-512"]}", "SHA2-256(g.txt)= $good", "\\$good  h\\ni\\\\j.txt", "BLAKE2b (k.txt) = ${abc["SHA-512"]}", "hello", "$good",
                "-----BEGIN PGP SIGNATURE-----", "abc", "-----END PGP SIGNATURE-----",
            ).joinToString("\r\n").let { files.app.data.textOf(it.toByteArray()).text }, "SHA256SUMS",
        )
        assertEquals(listOf("a.txt", "b.txt", "c d.txt", "e.txt", "f (1).txt", "g.txt", "h\ni\\j.txt"), list.lines.map { it.name })
        assertEquals(listOf(good), list.lines.filter { it.kind == "SHA-256" }.map { it.hash }.distinct())
        // The other kind, "hello", and one that belongs to no file
        assertEquals(3, list.unread)
        assertEquals(listOf("a.tar.gz"), files.app.data.sumListOf(good, "a.tar.gz.sha256").lines.map { it.name })
        assertEquals(listOf("a.tar"), files.app.data.sumListOf("$good\n", "a.tar.sha256sum.txt").lines.map { it.name })
    }

    @Test
    fun checksAList() {
        inside.with("in/abc.txt", "abc")
        inside.with("in/deep/two.txt", "abc")
        inside.with("in/bad.txt", "abd")
        inside.with("in/caf\u00e9.txt", "abc")
        inside.with("outside.txt", "abc")
        val list = inside.with("in/SHA256SUMS", "$good  abc.txt\n$good  ./deep/two.txt\n$good  bad.txt\n$good  not here.txt\n$good  ../outside.txt\n$good  /etc/hosts\n$good  Cafe\u0301.txt\n$good  SHA256SUMS\nhello\n")
        assertEquals(listOf("bad.txt OTHER", "abc.txt GOOD", "deep/two.txt GOOD", "caf\u00e9.txt GOOD", "not here.txt GONE", "../outside.txt GONE", "etc/hosts GONE"), statesIn(list))
        assertEquals(1, sumsIn(list).unread)
        // Two kinds for one file: the better one counts
        list.writeText("$good  abc.txt\n${"0".repeat(32)}  abc.txt\n")
        assertEquals(listOf("abc.txt GOOD"), statesIn(list))
        list.writeText("$wrong  abc.txt\n${abc["MD5"]}  abc.txt\n")
        assertEquals(listOf("abc.txt OTHER"), statesIn(list))
        // Two names for one file, and an old line that was never taken out
        list.writeText("$wrong  abc.txt\n$good  ./abc.txt\n$good  deep\\two.txt\n")
        assertEquals(listOf("abc.txt GOOD", "two.txt GOOD"), statesIn(list).map { it.substringAfterLast('/').substringAfterLast('\\') })
        // As PowerShell writes it
        list.writeBytes(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "$good  abc.txt\r\n".toByteArray(Charsets.UTF_16LE))
        assertEquals(listOf("abc.txt GOOD"), statesIn(list))
    }

    @Test
    fun checksTheOneBeside() {
        inside.with("in/app.apk", "abc")
        assertEquals(listOf("app.apk GOOD"), statesIn(inside.with("in/app.apk.sha256", good)))
        // The place is from the computer that made it
        assertEquals(listOf("app.apk GOOD"), statesIn(inside.with("in/app.apk.sha256", "$good  build/out/app.apk")).map { it.substringAfterLast('/') })
        assertEquals(listOf("other.apk GONE"), statesIn(inside.with("in/app.apk.sha256", "$good  build/other.apk")).map { it.substringAfterLast('/') })
        assertEquals(emptyList<String>(), statesIn(inside.with("in/checksums.txt", "nothing\n")))
    }

    @Test
    fun aFileIsReadOnceWhateverItIsCalled() = runBlocking {
        inside.with("in/abc.txt", "abc")
        val list = inside.with("in/SHA256SUMS", (0 until 50).joinToString("") { "$good  ${"./".repeat(it)}abc.txt\n" })
        var opened = 0
        val counting = object : Place by phone {
            override fun list(path: String) = phone.list(path).map { it.copy(place = this) }
            override fun read(path: String): java.io.InputStream {
                if (path.endsWith("abc.txt")) opened++
                return phone.read(path)
            }
        }
        assertEquals(1, files.app.data.checkSums(item(list).copy(place = counting)).files.size)
        assertEquals(1, opened)
    }

    // Would be millions of texts at once
    @Test
    fun listOfNothing() {
        assertEquals(emptyList<String>(), statesIn(inside.with("in/checksums.txt", "\n".repeat(9_000_000))))
        try {
            sumsIn(inside.with("in/checksums.txt", "\n".repeat(11_000_000)))
            fail("Too large")
        } catch (e: Trouble) {
            assertEquals(R.string.list_too_long, e.text)
        }
    }

    // A file that can't be read is not called damaged, and a drive that is gone says nothing about any file
    @Test
    fun checksOnABadDrive() = runBlocking {
        inside.with("in/abc.txt", "abc")
        inside.with("in/two.txt", "abc")
        val list = inside.with("in/SHA256SUMS", "$good  abc.txt\n$good  two.txt\n")
        var isGone = false
        val drive = object : Place by phone {
            override fun list(path: String) = if (isGone) throw java.io.IOException("gone") else phone.list(path).map { it.copy(place = this) }
            override fun item(path: String) = if (isGone) null else phone.item(path)?.copy(place = this)
            override fun read(path: String): java.io.InputStream = if (path.endsWith("two.txt")) throw java.io.IOException("bad") else phone.read(path)
        }
        val on = item(list).copy(place = drive)
        assertEquals(listOf("two.txt" to files.app.data.SumState.UNREAD, "abc.txt" to files.app.data.SumState.GOOD), files.app.data.checkSums(on).files.map { it.item.name to it.state })
        try {
            files.app.data.checkSums(on) { _, _, _ -> isGone = true }
            fail("Checked without a drive")
        } catch (e: Trouble) {
            assertEquals(R.string.not_connected_note, e.text)
        }
        // Gone after the names were read: some are missing, without an error
        isGone = false
        list.writeText("$good  abc.txt\n$good  away.txt\n")
        try {
            files.app.data.checkSums(on) { _, _, _ -> isGone = true }
            fail("Called missing")
        } catch (e: Trouble) {
            assertEquals(R.string.not_connected_note, e.text)
        }
    }

    @Test
    fun makesAList() = runBlocking {
        inside.with("in/b.txt", "abc")
        inside.with("in/a/one.txt", "abc")
        inside.with("in/.nomedia", "abc")
        File(inside, "in/empty").mkdir()
        val folder = item(File(inside, "in"))
        val made = files.app.data.makeSums(listOf(folder))
        val list = File(inside, "in/SHA256SUMS")
        assertEquals(3, made.files)
        assertEquals(list.path, File(made.path).path)
        assertEquals("$good  .nomedia\n$good  a/one.txt\n$good  b.txt\n", list.readText())
        assertEquals(listOf(files.app.data.SumState.GOOD), sumsIn(list).files.map { it.state }.distinct())
        assertEquals(0, sumsIn(list).unread)
        // The first one stays as it is, and is not in the second
        val again = files.app.data.makeSums(listOf(folder))
        assertEquals("SHA256SUMS (2)", File(again.path).name)
        assertTrue(files.app.data.isSumFile("SHA256SUMS (2)"))
        assertEquals(3, again.files)
        // One file, and some of them
        val one = files.app.data.makeSums(listOf(item(File(inside, "in/b.txt"))))
        assertEquals("b.txt.sha256", File(one.path).name)
        assertEquals("$good  b.txt\n", File(one.path).readText())
        File(again.path).delete()
        list.delete()
        files.app.data.makeSums(listOf(item(File(inside, "in/b.txt")), item(File(inside, "in/a"))))
        assertEquals("$good  a/one.txt\n$good  b.txt\n", list.readText())
        try {
            files.app.data.makeSums(listOf(item(File(inside, "in/empty"))))
            fail("Nothing in it")
        } catch (e: Trouble) {
            assertEquals(R.string.no_files_in_it, e.text)
        }
        // A strange name comes back as it was
        val line = files.app.data.sumLine(good, "a\nb\\c.txt")
        assertEquals("\\$good  a\\nb\\\\c.txt\n", line)
        assertEquals("a\nb\\c.txt", files.app.data.sumListOf(line, "SHA256SUMS").lines.single().name)
    }

    // Nothing is left behind, and no list that has only some of them
    @Test
    fun listIsWholeOrNotThere() = runBlocking {
        inside.with("in/a.txt", "abc")
        inside.with("in/b.txt", "abc")
        val bad = object : Place by phone {
            override fun list(path: String) = phone.list(path).map { it.copy(place = this) }
            override fun read(path: String): java.io.InputStream = if (path.endsWith("b.txt")) throw java.io.IOException("bad") else phone.read(path)
        }
        try {
            files.app.data.makeSums(listOf(item(File(inside, "in")).copy(place = bad)))
            fail("Made")
        } catch (e: java.io.IOException) {
            assertEquals("bad", e.message)
        }
        assertEquals(listOf("a.txt", "b.txt"), File(inside, "in").list()!!.sorted())
    }

    // Archives

    @Test
    fun archiveNamesStayInside() {
        assertNull(safePath("../evil"))
        assertNull(safePath("a/../../evil"))
        assertNull(safePath("a\\..\\..\\evil"))
        assertNull(safePath("/"))
        assertEquals("etc/passwd", safePath("/etc/passwd"))
        assertEquals("a/b", safePath("./a//b"))
        assertFalse(safePath(".files-bin/x")!!.startsWith(".files-bin"))
    }

    @Test
    fun archiveIsATree() = runBlocking {
        val file = File(inside, "a.zip")
        ZipTools.make(file, "one.txt" to "1", "deep/er/two.txt" to "2", "../evil.txt" to "x", "deep/three.txt" to "3")
        val archive = ArchivePlace(file, "a.zip", null)
        archive.open()
        assertEquals(1, archive.leftOut)
        assertEquals(setOf("one.txt", "deep"), archive.list("").map { it.name }.toSet())
        assertEquals("2", archive.read("deep/er/two.txt").use { it.readBytes().decodeToString() })
        val to = File(inside, "to").apply { mkdir() }
        archive.extract(listOf("deep"), "", phone, to.path) {}
        assertEquals(listOf("deep", "deep/er", "deep/er/two.txt=2", "deep/three.txt=3"), tree(to))
        assertFalse(File(inside, "evil.txt").exists())
    }

    @Test
    fun compressAndBack() = runBlocking {
        inside.with("a/one.txt", "1")
        inside.with("a/deep/two.txt", "2")
        val path = compress(listOf(item(File(inside, "a"))), ArchiveKind.ZIP, null, phone, inside.path, "a.zip") {}
        assertEquals(File(inside, "a.zip").path, path)
        val archive = ArchivePlace(File(path), "a.zip", null).apply { open() }
        val to = File(inside, "to").apply { mkdir() }
        archive.extract(listOf("a"), "", phone, to.path) {}
        assertEquals(tree(File(inside, "a")), tree(File(to, "a")))
    }

    // Changing a ZIP file

    private fun zipAt(file: File, password: String? = null) = ArchivePlace(file, file.name, password).also { runBlocking { it.open() } }
    private fun ArchivePlace.change(what: ZipChange) = runBlocking { change(what, phone, bin) {} }
    private fun ArchivePlace.add(folder: String, vararg files: File, ask: suspend (Clashing) -> Answer = never) = runBlocking { change(planToAdd(files.map(::item), folder, ask), phone, bin) {} }

    // Read by Java, which only believes the table at the end
    private fun insideOf(file: File) = java.util.zip.ZipFile(file).use { zip -> zip.entries().asSequence().associate { it.name to zip.getInputStream(it).readBytes().decodeToString() } }
    private fun halfDone() = inside.list()!!.filter { it.startsWith(".files-part") || it.startsWith("waiting") }

    @Test
    fun zipDeletesAndRenames() {
        val file = File(inside, "a.zip")
        ZipTools.make(file, "one.txt" to "1", "deep/er/two.txt" to "2", "../evil.txt" to "x", "deep/three.txt" to "3", "deeper.txt" to "4")
        val before = file.readBytes()
        val archive = zipAt(file)
        val steps = archive.change(ZipChange(remove = setOf("deep/er", "one.txt")))
        assertEquals(mapOf("../evil.txt" to "x", "deep/three.txt" to "3", "deeper.txt" to "4"), insideOf(file))
        runBlocking { archive.renew() }
        assertEquals(setOf("deep", "deeper.txt"), archive.list("").map { it.name }.toSet())
        // Only the folder, not what begins the same
        archive.change(ZipChange(rename = "deep" to "Äiti 母"))
        assertEquals(mapOf("../evil.txt" to "x", "Äiti 母/three.txt" to "3", "deeper.txt" to "4"), insideOf(file))
        // The last file of a folder: the folder stays
        archive.change(ZipChange(remove = setOf("Äiti 母/three.txt")))
        assertEquals(mapOf("../evil.txt" to "x", "Äiti 母/" to "", "deeper.txt" to "4"), insideOf(file))
        archive.change(ZipChange(remove = setOf("Äiti 母", "deeper.txt")))
        assertEquals(mapOf("../evil.txt" to "x"), insideOf(file))
        assertEquals(4, bin.list().size)
        // The first one is still there as it was
        assertEquals(0, files.app.data.undo(steps, bin))
        assertTrue(file.readBytes().contentEquals(before))
        assertEquals(emptyList<String>(), halfDone())
    }

    @Test
    fun zipBecomesEmptyAndFull() {
        val file = File(inside, "a.zip")
        ZipTools.make(file, "one.txt" to "1")
        val archive = zipAt(file)
        archive.change(ZipChange(remove = setOf("one.txt")))
        assertEquals(22L, file.length())
        archive.add("", inside.with("two.txt", "2"))
        assertEquals(mapOf("two.txt" to "2"), insideOf(file))
    }

    @Test
    fun zipTakesFiles() {
        val file = File(inside, "a.zip")
        ZipTools.make(file, "one.txt" to "old", "trip/map.txt" to "old", "trip/plan" to "a file")
        val archive = zipAt(file)
        inside.with("new/trip/map.txt", "new")
        inside.with("new/trip/more/deep.txt", "deep")
        inside.with("new/trip/plan/x.txt", "x")
        File(inside, "new/trip/none").mkdirs()
        val one = inside.with("new/one.txt", "new")
        val trip = File(inside, "new/trip")
        // Nothing to do: the file is not touched
        assertEquals(true, runBlocking { archive.planToAdd(listOf(item(one)), "", answer(Clash.SKIP)) }.isNothing)
        archive.add("", one, trip, ask = answer(Clash.REPLACE, forAll = true))
        assertEquals(
            mapOf("one.txt" to "new", "trip/map.txt" to "new", "trip/plan" to "a file", "trip/more/" to "", "trip/more/deep.txt" to "deep", "trip/plan (2)/" to "", "trip/plan (2)/x.txt" to "x", "trip/none/" to ""),
            insideOf(file),
        )
        archive.add("trip/more", one)
        archive.add("", one, ask = answer(Clash.KEEP_BOTH))
        assertEquals("new", insideOf(file)["trip/more/one.txt"])
        assertEquals("new", insideOf(file)["one (2).txt"])
        try {
            archive.add("", file)
            fail("Into itself")
        } catch (e: Trouble) {
            assertEquals(R.string.zip_into_itself, e.text)
        }
        assertEquals(emptyList<String>(), halfDone())
    }

    // Notes, dates, odd fields and files that are not packed stay to the last byte
    @Test
    fun zipKeepsTheRest() {
        val file = File(inside, "a.zip")
        java.util.zip.ZipOutputStream(file.outputStream()).use { zip ->
            zip.setComment("About all of it")
            for (name in listOf("a.txt", "b.txt", "c.txt")) zip.putNextEntry(java.util.zip.ZipEntry(name).apply {
                val bytes = "text of $name".toByteArray()
                comment = "note on $name"
                extra = byteArrayOf(0x34, 0x12, 2, 0, 7, 8)
                time = 1_600_000_000_000
                if (name == "b.txt") {
                    method = java.util.zip.ZipEntry.STORED
                    size = bytes.size.toLong()
                    crc = java.util.zip.CRC32().apply { update(bytes) }.value
                }
            }).also { zip.write("text of $name".toByteArray()) }
        }
        val archive = zipAt(file)
        archive.change(ZipChange(remove = setOf("a.txt")))
        archive.change(ZipChange(rename = "c.txt" to "longer name.txt"))
        java.util.zip.ZipFile(file).use { zip ->
            assertEquals("About all of it", zip.comment)
            for ((name, old) in listOf("b.txt" to "b.txt", "longer name.txt" to "c.txt")) {
                val entry = zip.getEntry(name)
                assertEquals("note on $old", entry.comment)
                assertEquals(1_600_000_000_000, entry.time)
                assertTrue(entry.extra.toList().windowed(6).any { it == listOf<Byte>(0x34, 0x12, 2, 0, 7, 8) })
                assertEquals("text of $old", zip.getInputStream(entry).readBytes().decodeToString())
            }
            assertEquals(java.util.zip.ZipEntry.STORED, zip.getEntry("b.txt").method)
        }
        // One after the other, from the beginning, it is the same
        assertEquals(mapOf("b.txt" to "text of b.txt", "longer name.txt" to "text of c.txt"), java.util.zip.ZipInputStream(file.inputStream()).use { zip -> generateSequence { zip.nextEntry }.associate { it.name to zip.readBytes().decodeToString() } })
    }

    // Nothing is guessed: such files stay as they are
    @Test
    fun oddZipIsLeftAlone() {
        val file = File(inside, "a.zip")
        ZipTools.make(file, "one.txt" to "1", "two.txt" to "2")
        val good = file.readBytes()
        fun with(at: Int, vararg bytes: Int) = good.copyOf().also { for ((i, one) in bytes.withIndex()) it[at + i] = one.toByte() }
        val end = good.size - 22
        val table = (0 until end).first { good[it] == 'P'.code.toByte() && good[it + 1] == 'K'.code.toByte() && good[it + 2].toInt() == 1 }
        val odd = listOf(
            byteArrayOf(1, 2, 3) + good, good + byteArrayOf(0), with(end + 4, 1), with(end + 10, 3), with(end + 16, 0),
            // Encrypted names, another place, the place of the other file, a longer file
            with(table + 9, 0x20), with(table + 42, 1), with(table + 20, 0xFF), "PK".toByteArray(), ByteArray(0),
        )
        for ((i, bytes) in odd.withIndex()) {
            file.writeBytes(bytes)
            val archive = ArchivePlace(file, "a.zip", null)
            try {
                archive.change(ZipChange(remove = setOf("one.txt")))
                fail("Number $i was changed")
            } catch (e: IOException) {
                assertTrue("$i: $e", e !is Trouble || e.text == R.string.zip_cant_change)
            }
            assertTrue("$i", file.readBytes().contentEquals(bytes))
        }
        assertEquals(emptyList<String>(), halfDone())
        assertEquals(0, bin.list().size)
    }

    @Test
    fun zipNamesThatAreTaken() {
        val file = File(inside, "a.zip")
        ZipTools.make(file, "one.txt" to "1", "two.txt" to "2", "deep/three.txt" to "3")
        val archive = zipAt(file)
        for (change in listOf(ZipChange(rename = "one.txt" to "two.txt"), ZipChange(rename = "one.txt" to "deep"), ZipChange(add = mapOf("deep" to null)))) {
            try {
                archive.change(change)
                fail("Taken")
            } catch (e: Trouble) {
                assertEquals(R.string.name_taken, e.text)
            }
        }
        assertEquals(3, insideOf(file).size)
        assertEquals(0, bin.list().size)
    }

    // Changed by somebody else: what is in it now counts
    @Test
    fun zipWasChangedMeanwhile() {
        val file = File(inside, "a.zip")
        ZipTools.make(file, "one.txt" to "1", "two.txt" to "2")
        val archive = zipAt(file)
        ZipTools.make(file, "two.txt" to "a new text", "three.txt" to "3")
        archive.change(ZipChange(remove = setOf("two.txt")))
        assertEquals(mapOf("three.txt" to "3"), insideOf(file))
        // While it is being written
        val more = inside.with("more.txt", "more")
        try {
            runBlocking { archive.change(archive.planToAdd(listOf(item(more)), "", never), phone, bin) { file.setLastModified(1_000_000_000_000) } }
            fail("Changed")
        } catch (e: Trouble) {
            assertEquals(R.string.changed_meanwhile, e.text)
        }
        assertEquals(mapOf("three.txt" to "3"), insideOf(file))
        assertEquals(emptyList<String>(), halfDone())
    }

    // "Undo" of an earlier change while the next one runs, and a page that reads the file again
    @Test
    fun undoWhileZipIsWritten() {
        val file = File(inside, "a.zip")
        ZipTools.make(file, "one.txt" to "1", "two.txt" to "2", "three.txt" to "3")
        val old = file.readBytes()
        val archive = zipAt(file)
        val first = archive.change(ZipChange(remove = setOf("one.txt")))
        var isUndone = false
        try {
            runBlocking {
                archive.change(ZipChange(remove = setOf("two.txt")), phone, bin) {
                    if (!isUndone) {
                        isUndone = true
                        assertEquals(0, files.app.data.undo(first, bin))
                        runBlocking { archive.renew() }
                    }
                }
            }
            fail("The undo was undone")
        } catch (e: Trouble) {
            assertEquals(R.string.changed_meanwhile, e.text)
        }
        assertTrue(file.readBytes().contentEquals(old))
        assertEquals(emptyList<String>(), halfDone())
    }

    // As a search shows them: a folder, and a file in it
    @Test
    fun zipFolderAndWhatIsInIt() {
        val file = File(inside, "a.zip")
        ZipTools.make(file, "a/b/c.txt" to "1", "a/d.txt" to "2", "e.txt" to "3")
        zipAt(file).change(ZipChange(remove = setOf("a", "a/b/c.txt")))
        assertEquals(mapOf("e.txt" to "3"), insideOf(file))
    }

    // Both are "a_b" on a phone, and only one can be seen
    @Test
    fun zipNamesThatLookTheSame() {
        val file = File(inside, "a.zip")
        ZipTools.make(file, "a:b" to "1", "a_b" to "2", "c" to "3")
        val archive = zipAt(file)
        for (change in listOf(ZipChange(remove = setOf("a_b")), ZipChange(rename = "a_b" to "d"))) {
            try {
                archive.change(change)
                fail("Changed")
            } catch (e: Trouble) {
                assertEquals(R.string.zip_cant_change, e.text)
            }
        }
        // The others can be
        archive.change(ZipChange(remove = setOf("c")))
        assertEquals(mapOf("a:b" to "1", "a_b" to "2"), insideOf(file))
    }

    @Test
    fun zipStopsCleanly() {
        val file = File(inside, "a.zip")
        ZipTools.make(file, "one.txt" to "1", "two.txt" to "2")
        val bytes = file.readBytes()
        val archive = zipAt(file)
        try {
            runBlocking {
                val job = coroutineContext[kotlinx.coroutines.Job]!!
                archive.change(ZipChange(remove = setOf("one.txt")), phone, bin) { job.cancel() }
            }
            fail("Not stopped")
        } catch (_: kotlinx.coroutines.CancellationException) {
        }
        assertTrue(file.readBytes().contentEquals(bytes))
        assertEquals(emptyList<String>(), halfDone())
        assertEquals(0, bin.list().size)
    }

    // The numbers for this don't fit into the old fields
    @Test
    fun zipWithVeryManyFiles() {
        val file = File(inside, "a.zip")
        java.util.zip.ZipOutputStream(file.outputStream().buffered()).use { zip -> for (i in 0 until 66_000) zip.putNextEntry(java.util.zip.ZipEntry("$i.txt")) }
        val archive = zipAt(file)
        archive.change(ZipChange(remove = setOf("7.txt")))
        java.util.zip.ZipFile(file).use {
            assertEquals(65_999, it.size())
            assertEquals(null, it.getEntry("7.txt"))
        }
        // And back below that
        archive.change(ZipChange(remove = (1000 until 1600).mapTo(HashSet()) { "$it.txt" }))
        java.util.zip.ZipFile(file).use { assertEquals(65_399, it.size()) }
    }

    @Test
    fun veryLargeZip() {
        val file = File(inside, "a.zip")
        val block = ByteArray(1 shl 20)
        val count = 4100
        val sum = java.util.zip.CRC32().apply { repeat(count) { update(block) } }.value
        java.util.zip.ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("first.txt"))
            zip.write(ByteArray(5_000_000).also { kotlin.random.Random(1).nextBytes(it) })
            zip.putNextEntry(java.util.zip.ZipEntry("large.bin").apply {
                method = java.util.zip.ZipEntry.STORED
                size = count.toLong() shl 20
                crc = sum
            })
            repeat(count) { zip.write(block) }
            zip.putNextEntry(java.util.zip.ZipEntry("last.txt"))
            zip.write("the end".toByteArray())
        }
        val archive = zipAt(file)
        fun look(name: String) = java.util.zip.ZipFile(file).use { zip ->
            assertEquals(count.toLong() shl 20, zip.getEntry("large.bin").size)
            assertEquals("the end", zip.getInputStream(zip.getEntry(name)).readBytes().decodeToString())
        }
        // It still begins behind 4 GB, then no more
        archive.change(ZipChange(rename = "last.txt" to "z.txt"))
        look("z.txt")
        bin.list().forEach(bin::deleteForGood)
        archive.change(ZipChange(remove = setOf("first.txt")))
        look("z.txt")
        bin.list().forEach(bin::deleteForGood)
        archive.change(ZipChange(remove = setOf("large.bin")))
        assertEquals(mapOf("z.txt" to "the end"), insideOf(file))
    }

    @Test
    fun lockedZipWantsTheRightPassword() = runBlocking {
        val file = File(inside, "locked.zip")
        ZipTools.make(file, "one.txt" to "1")
        for (password in listOf(null, "wrong", "secret")) {
            val archive = zipAt(file, password)
            try {
                archive.checkPassword()
                assertEquals("secret", password)
            } catch (e: NeedsPassword) {
                assertEquals(password != null, e.isWrong)
                assertTrue(password != "secret")
            }
            // Not needed to take something away or to give it a name
            archive.change(ZipChange(rename = archive.list("")[0].name to "$password.txt"))
        }
        assertEquals(mapOf("secret.txt" to "1"), insideOf(file))
    }

    @Test
    fun lockedArchiveAsksForThePassword() = runBlocking {
        val file = File(inside, "locked.zip")
        ZipTools.make(file, "one.txt" to "1")
        val archive = ArchivePlace(file, "locked.zip", null).apply { open() }
        assertTrue(archive.hasEncrypted)
        for (password in listOf(null, "wrong")) {
            archive.password = password
            try {
                archive.read("one.txt").use { it.read() }
                fail("Opened")
            } catch (e: NeedsPassword) {
                assertEquals(password != null, e.isWrong)
            }
        }
        archive.password = "secret"
        assertEquals("1", archive.read("one.txt").use { it.readBytes().decodeToString() })
    }

    @Test
    fun namesThatDifferOnlyInCaseBothStay() = runBlocking {
        val file = File(inside, "a.zip")
        ZipTools.make(file, "one.txt" to "1", "ONE.txt" to "2")
        val to = File(inside, "to").apply { mkdir() }
        ArchivePlace(file, "a.zip", null).apply { open() }.extract(listOf("one.txt", "ONE.txt"), "", phone, to.path) {}
        assertEquals(setOf("1", "2"), to.listFiles()!!.map { it.readText() }.toSet())
    }

    // Encryption

    @Test
    fun passwordAndBack() = runBlocking {
        val file = inside.with("one.txt", "hello")
        val sealed = seal(item(file), passwordRecipient("correct horse"))
        assertEquals("one.txt.age", File(sealed).name)
        assertFalse("hello" in File(sealed).readText(Charsets.ISO_8859_1))
        try {
            unseal(item(File(sealed)), passwordIdentity("wrong"))
            fail("Opened")
        } catch (e: Trouble) {
            assertEquals(R.string.wrong_key, e.text)
        }
        assertEquals(setOf("one.txt", "one.txt.age"), inside.list()!!.toSet())
        val open = unseal(item(File(sealed)), passwordIdentity("correct horse"))
        assertEquals("hello", File(open).readText())
        assertTrue(file.exists() && open != file.path)
    }

    @Test
    fun brokenFileIsNotOpened() = runBlocking {
        val file = inside.with("one.txt", "hello".repeat(50_000))
        val sealed = File(seal(item(file), passwordRecipient("correct horse")))
        val bytes = sealed.readBytes()
        for (bad in listOf(bytes.copyOf(bytes.size - 100), bytes.clone().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() })) {
            sealed.writeBytes(bad)
            try {
                unseal(item(sealed), passwordIdentity("correct horse"))
                fail("Opened")
            } catch (_: IOException) {
            }
            assertEquals(2, inside.list()!!.size)
        }
    }

    @Test
    fun keysOfOthers() {
        assertNull(recipientsIn("nonsense"))
        assertNull(identitiesIn("age1nonsense"))
        assertNull(recipientsIn(""))
    }

    // The locked folder

    @Test
    fun lockedFolder() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val locked = Locked(context, phone) { inside.path }
        locked.make("correct horse")
        assertTrue(locked.isOpen)
        // Its own key must never go in
        for (path in listOf(locked.folder, locked.folder + "/key.age", inside.path)) {
            assertTrue(path, locked.holds(phone.item(path)!!))
            try {
                locked.add(phone.item(path)!!)
                fail(path)
            } catch (e: Trouble) {
                assertEquals(R.string.locked_itself, e.text)
            }
        }
        val text = "secret".repeat(30_000)
        val file = inside.with("diary.txt", text, age = 3 * DAY)
        val time = file.lastModified()
        locked.add(item(file))
        locked.refresh()
        assertEquals(listOf("diary.txt"), locked.files.map { it.name })
        // Neither the name nor the text can be read by others
        for (one in File(locked.folder).listFiles()!!) assertFalse(one.name, "diary" in one.name || "secretsecret" in one.readText(Charsets.ISO_8859_1) || "diary" in one.readText(Charsets.ISO_8859_1))
        // Any part of it
        val opened = locked.openToRead(locked.files[0].id)
        val part = ByteArray(12)
        assertEquals(text.length.toLong(), opened.size)
        assertEquals(12, opened.read(100_002, 12, part))
        assertEquals(text.substring(100_002, 100_014), part.decodeToString())
        opened.close()

        locked.changePassword("battery staple")
        locked.close()
        assertTrue(locked.files.isEmpty())
        try {
            locked.open("correct horse")
            fail("Opened")
        } catch (e: Trouble) {
            assertEquals(R.string.wrong_key, e.text)
        }
        assertFalse(locked.isOpen)
        locked.open("battery staple")
        val back = locked.takeOut(locked.files[0], card.path)
        assertEquals(text, File(back).readText())
        assertEquals(time / 1000, File(back).lastModified() / 1000)
        locked.refresh()
        assertTrue(locked.files.isEmpty())
    }

    @Test
    fun lockedFolderKeepsFolders() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val locked = Locked(context, phone) { inside.path }
        locked.make("correct horse")
        locked.add(item(inside.with("a.txt")), "Travel/Day 1")
        locked.add(item(inside.with("b.txt")))
        // Never out of the folder it is put into, whatever is written there
        locked.add(item(inside.with("c.txt")), "../../evil")
        locked.refresh()
        assertEquals(mapOf("a.txt" to "Travel/Day 1", "b.txt" to "", "c.txt" to ""), locked.files.associate { it.name to it.folder })
    }

    // Texts

    @Test
    fun textStaysAsItWas() {
        for (bytes in listOf("one\r\ntwo\r\n".toByteArray(), "äö\nü".toByteArray(), byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "x\n".toByteArray(), byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "ä\r\n".toByteArray(Charsets.UTF_16LE), "ä\n".toByteArray(Charsets.ISO_8859_1))) {
            val text = textOf(bytes)
            assertTrue(text.canEdit)
            assertArrayEquals(bytes, bytesOf(text.text, text))
        }
        assertFalse(textOf("a\r\nb\n".toByteArray()).canEdit)
        assertFalse(textOf(byteArrayOf(0, 1, 2)).canEdit)
        // A letter that the old kind of writing doesn't know
        try {
            bytesOf("ä€", textOf("ä".toByteArray(Charsets.ISO_8859_1)))
            fail("Saved")
        } catch (e: Trouble) {
            assertEquals(R.string.letter_unknown, e.text)
        }
        // Cut in the middle of a letter
        assertEquals("aä", textOf("aää".toByteArray().copyOf(4), isWhole = false).text)
        assertEquals(Kind.PICTURE, kindOf("a.JPG"))
    }

    @Test
    fun settingsGoToAFileAndBack() {
        val settings = Settings(ApplicationProvider.getApplicationContext())
        settings.hidden = true
        settings.stars = setOf("/storage/emulated/0/DCIM")
        val text = settings.export()
        settings.hidden = false
        settings.stars = emptySet()
        assertTrue(settings.import(text))
        assertTrue(settings.hidden)
        assertEquals(setOf("/storage/emulated/0/DCIM"), settings.stars)
        assertTrue(settings.import("""{"app": "files.app", "settings": {"stars": ["/a\u0000b", "c", 3]}}"""))
        assertEquals(setOf("/storage/emulated/0/DCIM"), settings.stars)
        for (bad in listOf("", "[]", "{}", "{\"hidden\": 3}")) settings.import(bad)
        assertTrue(settings.hidden)
    }

    // Another app gives a file, and the user saves it to the place where it already is. At Material Files that deleted it (issue 1664).
    @Test
    fun savedOverItself() = runBlocking {
        class Given : Place by phone {
            override val id = "given"
            override fun item(path: String) = phone.item(path)?.copy(place = this, size = -1, changed = -1)
        }

        class NoBin : Place by phone {
            override fun hasBin(path: String) = false
            override fun item(path: String) = phone.item(path)?.copy(place = this)
        }

        var number = 0
        for (target in listOf(phone, NoBin())) for (check in listOf(false, true)) for (clash in Clash.entries) {
            val file = inside.with("self${number++}/letter.txt", "the only copy")
            val folder = file.parentFile!!
            val given = Given()
            val work = Transfer(bin, false, answer(clash), check)
            work.run(listOf(given.item(file.path)!!), target, folder.path)
            if (check) work.checkAll()
            work.close()
            val what = "$clash, check $check, ${target.hasBin(file.path)}"
            assertTrue(what, work.failed.isEmpty())
            assertEquals(what, "the only copy", file.readText())
            assertEquals(what, if (clash == Clash.KEEP_BOTH) 2 else 1, folder.list()!!.size)
            for (one in folder.listFiles()!!) assertEquals(what, "the only copy", one.readText())
            if (work.canUndo) {
                assertEquals(0, undo(work.steps, bin))
                assertEquals(what, listOf("letter.txt=the only copy"), tree(folder))
            }
        }
    }

    // The same, and it breaks in the middle
    @Test
    fun savedOverItselfAndBroken() = runBlocking {
        class Given : Place by phone {
            override val id = "given"
            override fun item(path: String) = phone.item(path)?.copy(place = this, size = -1, changed = -1)
            override fun read(path: String) = object : java.io.InputStream() {
                private var count = 0
                override fun read() = if (count++ < 5) 'x'.code else throw IOException("broken")
            }
        }

        val file = inside.with("self/letter.txt", "the only copy")
        val work = Transfer(bin, false, answer(Clash.REPLACE))
        work.run(listOf(Given().item(file.path)!!), phone, file.parent!!)
        work.close()
        assertEquals(1, work.failed.size)
        assertEquals(listOf("letter.txt=the only copy"), tree(file.parentFile!!))
    }

    // Backups, looked at later

    private suspend fun checkUp(book: MutableMap<String, files.app.data.Sum>, to: Place = phone) = files.app.data.checkUp(phone, inside.path, to, card.path, book)

    @Test
    fun damageIsFound() = runBlocking {
        val old = now / 1000 * 1000 - 5 * DAY
        for (folder in listOf(inside, card)) for (name in listOf("good.txt", "bad.txt", "both.txt", "sub/changed.txt", "sub/gone.txt")) folder.with(name, "text of $name").setLastModified(old)
        val book = HashMap<String, files.app.data.Sum>()
        val first = checkUp(book)
        assertEquals(listOf(0, 5, 0), listOf(first.good, first.new, first.changed))
        assertTrue(first.harmed.isEmpty())
        // The drive changes a letter, and nobody sees it from outside
        fun harm(folder: File, name: String) = File(folder, name).run {
            writeText(readText().replaceFirst('t', 'x'))
            setLastModified(old)
        }
        harm(card, "bad.txt")
        harm(card, "both.txt")
        harm(inside, "both.txt")
        File(card, "sub/changed.txt").writeText("a new text")
        File(card, "sub/gone.txt").delete()
        card.with("sub/new.txt")
        val second = checkUp(book)
        assertEquals(listOf(1, 1, 1), listOf(second.good, second.new, second.changed))
        val harmed = second.harmed.associateBy { it.copy.name }
        assertEquals(setOf("bad.txt", "both.txt", "gone.txt"), harmed.keys)
        assertEquals(files.app.data.Harm.OTHER, harmed.getValue("bad.txt").harm)
        assertEquals(File(inside, "bad.txt").path, harmed.getValue("bad.txt").original?.path)
        // The original is not what it was either, so it must not be copied over anything
        assertEquals(null, harmed.getValue("both.txt").original)
        assertEquals(files.app.data.Harm.GONE to "sub", harmed.getValue("gone.txt").let { it.harm to it.folder })
        // Damaged stays damaged, missing is told once
        assertEquals(setOf("bad.txt", "both.txt"), checkUp(book).harmed.map { it.copy.name }.toSet())
        // Copied again
        File(inside, "bad.txt").copyTo(File(card, "bad.txt"), overwrite = true).setLastModified(old)
        assertEquals(setOf("both.txt"), checkUp(book).harmed.map { it.copy.name }.toSet())
    }

    // In summer all dates of a FAT drive are an hour off. A damaged file must not look like a changed one because of that.
    @Test
    fun damageIsFoundInSummer() = runBlocking {
        val old = now / 1000 * 1000 - 5 * DAY
        val file = card.with("photo.raw", "abc").apply { setLastModified(old) }
        val book = HashMap<String, files.app.data.Sum>()
        checkUp(book)
        file.writeText("abX")
        file.setLastModified(old + 3600_000)
        assertEquals(1, checkUp(book).harmed.size)
        file.setLastModified(old + 3600_000 + 60_000)
        assertEquals(1, checkUp(book).changed)
    }

    // Changed by somebody, by chance a whole hour after the old date
    @Test
    fun oneFileIsNoSummer() = runBlocking {
        val old = now / 1000 * 1000 - 5 * DAY
        for (i in 1..3) card.with("$i.txt", "abc").setLastModified(old)
        val book = HashMap<String, files.app.data.Sum>()
        checkUp(book)
        card.with("2.txt", "abX").setLastModified(old + 3600_000)
        checkUp(book).let { assertEquals(listOf(2, 1, 0), listOf(it.good, it.changed, it.harmed.size)) }
    }

    // Pulled out before any file was found
    @Test
    fun aDriveThatLeavesEarlyIsNotDamaged() = runBlocking {
        card.with("a/1.txt")
        val book = HashMap<String, files.app.data.Sum>()
        checkUp(book)
        var isGone = false
        class Drive : Place by phone {
            override fun list(path: String) = if (isGone) throw IOException("gone") else phone.list(path).map { it.copy(place = this) }.also { isGone = true }
        }
        try {
            checkUp(book, Drive())
            fail("Went on")
        } catch (e: Trouble) {
            assertEquals(R.string.not_connected_note, e.text)
        }
        assertEquals(1, book.size)
    }

    @Test
    fun settingsForgetWhatIsLockedAway() {
        val settings = files.app.data.Settings(ApplicationProvider.getApplicationContext<Application>())
        val folder = "/storage/emulated/0/Documents/Divorce"
        settings.stars = setOf(folder, "$folder/Letters", folder + "s")
        settings.startFolder = folder
        settings.sorts = setOf("NEWEST|phone:$folder/Letters", "NEWEST|phone:/x")
        settings.remember("$folder/Letters")
        settings.remember("/x")
        settings.open = files.app.data.textOf(files.app.data.OpenFolders(listOf(Where("phone", folder)), 0))
        settings.keepPage("phone:$folder/court.pdf", 3)
        settings.keepTime("phone:$folder/party.mp4", 90_000)
        settings.saveBackup(BackupPair(Where("phone", folder), Where("phone", "/b"), 0, true))
        settings.saveBackup(BackupPair(Where("phone", "/a"), Where("phone", "/b"), 0, true))
        settings.forget(folder)
        assertEquals(setOf(folder + "s"), settings.stars)
        assertEquals(listOf("", "/x", ""), listOf(settings.startFolder, settings.lastFolders, settings.open))
        assertEquals(setOf("NEWEST|phone:/x"), settings.sorts)
        assertEquals(0, settings.pageOf("phone:$folder/court.pdf"))
        assertEquals(0, settings.timeOf("phone:$folder/party.mp4"))
        assertEquals(listOf("/a"), settings.backups.map { it.from.path })
        assertFalse("Divorce/" in settings.export())
    }

    // Pulled out in the middle: that is no damage
    @Test
    fun aDriveThatIsGoneIsNotDamaged() = runBlocking {
        for (i in 1..3) card.with("$i.txt")
        var isGone = false
        class Drive : Place by phone {
            override fun list(path: String) = if (isGone) throw IOException("gone") else phone.list(path).map { it.copy(place = this) }
            override fun read(path: String) = if (path.endsWith("2.txt")) throw IOException("gone").also { isGone = true } else phone.read(path)
        }
        val book = HashMap<String, files.app.data.Sum>()
        checkUp(book)
        val before = book.keys.toSet()
        try {
            checkUp(book, Drive())
            fail("Went on")
        } catch (e: Trouble) {
            assertEquals(R.string.not_connected_note, e.text)
        }
        assertEquals(before, book.keys)
        // Only this one can't be read
        class Scratched : Place by phone {
            override fun list(path: String) = phone.list(path).map { it.copy(place = this) }
            override fun read(path: String) = if (path.endsWith("2.txt")) throw IOException("scratch") else phone.read(path)
        }
        val harmed = checkUp(book, Scratched()).harmed.single()
        assertEquals(files.app.data.Harm.UNREAD to "2.txt", harmed.harm to harmed.copy.name)
    }

    @Test
    fun sumsAreKept() {
        val file = files.app.data.SumBook(File(inside, "book"))
        assertTrue(file.read().isEmpty())
        val hash = "a".repeat(64)
        val names = listOf("a b.txt", "line\nend", "back\\slash\\n", "sub/ä.txt")
        file.write(names.associateWith { files.app.data.Sum(3, 4, hash) })
        assertEquals(names.toSet(), file.read().keys)
        assertEquals(4L, file.read().getValue("a b.txt").changed)
        File(inside, "book").writeText("broken\n" + hash + " x 1 a\n")
        assertTrue(file.read().isEmpty())
    }

    @Test
    fun oldBackups() {
        val pair = BackupPair(Where("phone", "/a"), Where("phone", "/b"), 0, true)
        val all = listOf(pair, pair.copy(last = now - 29 * DAY), pair.copy(last = now - 31 * DAY), pair.copy(last = now - 90 * DAY, ran = now - DAY))
        assertEquals(listOf(all[0], all[2]), files.app.data.overdue(all, now))
        assertEquals(31, files.app.data.daysSince(all[2], now))
        // All of it goes to the settings and back, also from an older version
        val whole = pair.copy(last = 1, ran = 2, checked = 3, book = "x")
        assertEquals(listOf(whole), backupsIn(files.app.data.textOf(listOf(whole))))
        assertEquals(BackupPair(pair.from, pair.to, 5, false), backupsIn("[{\"from\":{\"place\":\"phone\",\"path\":\"/a\"},\"to\":{\"place\":\"phone\",\"path\":\"/b\"},\"last\":5,\"check\":false}]").single())
    }

    // Drives that stop at 4 GB

    @Test
    fun largestFile() {
        val mounts = "/dev/fuse /storage/1A2B-3C4D fuse rw 0 0\n/dev/block/vold/public:8,1 /mnt/media_rw/1A2B-3C4D vfat rw 0 0\n/dev/block/vold/public:8,2 /mnt/media_rw/5E6F-7081 exfat rw 0 0\n"
        assertEquals(4_294_967_295L, files.app.data.largestOn(mounts, "1A2B-3C4D"))
        assertEquals(Long.MAX_VALUE, files.app.data.largestOn(mounts, "5E6F-7081"))
        assertEquals(Long.MAX_VALUE, files.app.data.largestOn(mounts, "0"))
    }

    @Test
    fun tooLargeIsLeftOutAtOnce() = runBlocking {
        class Small : Place by phone {
            override fun largest(path: String) = 5L
            override fun hasBin(path: String) = false
            override fun item(path: String) = phone.item(path)?.copy(place = this)
        }
        inside.with("trip/film.mp4", "123456")
        inside.with("trip/note.txt", "1")
        // What is there under this name stays too
        card.with("film.mp4", "old")
        for (isMove in listOf(false, true)) {
            val work = Transfer(bin, isMove, answer(Clash.REPLACE))
            work.run(listOf(item(File(inside, "trip")), item(File(inside, "trip/film.mp4"))), Small(), card.path)
            assertEquals(2, work.tooLarge)
            assertEquals(setOf(R.string.too_large), work.failed.map { (it.why as Trouble).text }.toSet())
            assertEquals("old", File(card, "film.mp4").readText())
            assertEquals("123456", File(inside, "trip/film.mp4").readText())
            assertEquals("1", File(card, "trip/note.txt").readText())
        }
    }

    // Last changes

    @Test
    fun transferSaysWhereThingsWent() {
        inside.with("a/one.txt")
        inside.with("a/two.txt")
        card.with("one.txt", "other")
        val copied = transfer(false, listOf(File(inside, "a/one.txt"), File(inside, "a/two.txt")), card, answer(Clash.KEEP_BOTH))
        assertEquals(listOf("one (2).txt", "two.txt"), copied.things.map { it.name })
        assertEquals(File(inside, "a/one.txt").path, copied.things[0].from?.path)
        val skipped = transfer(false, listOf(File(inside, "a/one.txt")), card, answer(Clash.SKIP))
        assertTrue(skipped.things.isEmpty())
        val moved = transfer(true, listOf(File(inside, "a")), card)
        assertEquals(File(card, "a").path, moved.things.single().to?.path)
    }

    private fun List<files.app.data.Change>.forgetting(where: Where) = without(where)

    private fun changed(did: files.app.data.Did, from: String?, to: String?, id: Long = 0) = files.app.data.Change(id, now, did, listOf(files.app.data.Thing(from?.let { Where("phone", it) }, to?.let { Where("phone", it) })))

    @Test
    fun lockedNamesAreForgotten() {
        val did = files.app.data.Did.MOVED
        // The newest first
        val all = listOf(
            changed(files.app.data.Did.RENAMED, "/s/b/diary.txt", "/s/b/old diary.txt"),
            changed(did, "/s/other.txt", "/s/b/other.txt"),
            // The folder around it had another name before
            changed(files.app.data.Did.RENAMED, "/s/a", "/s/b"),
            changed(did, "/s/secret plans.txt", "/s/a/diary.txt"),
            changed(files.app.data.Did.DELETED, "/s/x.txt", null),
        )
        val left = all.forgetting(Where("phone", "/s/b/old diary.txt"))
        assertEquals(listOf("other.txt", "b", "x.txt"), left.map { it.things.single().name })
        // A whole folder
        assertEquals(listOf("x.txt"), all.forgetting(Where("phone", "/s/b")).map { it.things.single().name })
    }

    @Test
    fun changesAreKept() = runBlocking {
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
        val file = File(inside, "changes.json")
        val changes = files.app.data.Changes(file, scope)
        val ids = (1..310).map { changes.add(files.app.data.Did.MOVED, changed(files.app.data.Did.MOVED, "/a/$it", "/b/$it").things) }
        changes.undone(listOf(ids.last())).join()
        assertEquals(300, changes.all.size)
        val again = files.app.data.Changes(file, scope)
        again.undone(emptyList()).join()
        assertEquals(changes.all, again.all)
        assertEquals("310" to true, again.all[0].let { it.things[0].name to it.isUndone })
        again.forget(Where("phone", "/b/310"))
        // JSON writes "/" as "\\/". The number alone can also be in a time.
        assertFalse("b\\/310" in file.readText() || "b/310" in file.readText())
        file.writeText("broken")
        files.app.data.Changes(file, scope).let {
            it.undone(emptyList()).join()
            assertTrue(it.all.isEmpty())
        }
    }

    // What grew

    @Test
    fun whatGrew() {
        val mega = 1_000_000L
        val before = mapOf("/s" to 100 * mega, "/s/DCIM" to 50 * mega, "/s/DCIM/Camera" to 49 * mega, "/s/Music" to 20 * mega)
        val now = mapOf("/s" to 300 * mega, "/s/DCIM" to 150 * mega, "/s/DCIM/Camera" to 148 * mega, "/s/Music" to 20 * mega, "/s/New" to 90 * mega, "/card" to 500 * mega, "/card/Films" to 400 * mega)
        // The folder inside tells more, and a card that was not there didn't grow
        assertEquals(listOf("/s/DCIM/Camera" to 99 * mega, "/s/New" to 90 * mega), files.app.data.grown(before, now))
        val book = files.app.data.SpaceBook(File(inside, "space.json"))
        val start = 1_700_000_000_000L
        assertEquals(null, book.look(before, start))
        assertEquals(null, book.look(now, start + 3600_000))
        assertEquals(start, book.look(now, start + 2 * DAY)?.since)
        // About a month ago rather than two days ago
        assertEquals(start + 2 * DAY, book.look(now, start + 33 * DAY)?.since)
        book.follow(listOf(files.app.data.Move(Where("phone", "/s/DCIM"), Where("phone", "/s/Photos"))))
        book.forget("/s/New")
        val text = File(inside, "space.json").readText().replace("\\/", "/")
        assertTrue("/s/Photos/Camera" in text)
        assertFalse("/s/DCIM" in text || "/s/New" in text)
    }

    @Test
    fun sizesOfFolders() = runBlocking {
        inside.with("a/b/c/d/e/large.bin", "x".repeat(1_500_000))
        inside.with("small/x.txt")
        val scan = files.app.data.scan(phone, listOf(inside.path)) { }
        assertEquals(setOf("", "/a", "/a/b", "/a/b/c", "/a/b/c/d"), scan.sizes.keys.map { it.removePrefix(inside.path).replace('\\', '/') }.toSet())
    }

    // Tables and the text of Word files

    @Test
    fun tables() {
        assertEquals(listOf(listOf("a", "b"), listOf("1, 2", "say \"hi\"\nyes"), listOf("", "3")), files.app.data.rowsOf("a,b\r\n\"1, 2\",\"say \"\"hi\"\"\nyes\"\r\n\r\n,3"))
        assertEquals(listOf(listOf("a", "1,5"), listOf("b", "2,5")), files.app.data.rowsOf("a;1,5\nb;2,5\n"))
        assertEquals(listOf(listOf("a,b", "c")), files.app.data.rowsOf("sep=;\na,b;c"))
        assertEquals(listOf(listOf("a", "b")), files.app.data.rowsOf("a\tb"))
        for (none in listOf("", "one\ntwo", "a,\"b", ",".repeat(500))) assertEquals(none.take(9), null, files.app.data.rowsOf(none))
        assertEquals(listOf(listOf(" x \"y\"", "z")), files.app.data.rowsOf(" x \"y\",  \"z\""))
        // Would take minutes if each quote looked at the whole cell again
        val start = System.nanoTime()
        files.app.data.rowsOf(" ".repeat(250_000) + "x" + "\"".repeat(250_000) + ",b")
        assertTrue((System.nanoTime() - start) / 1_000_000_000 < 5)
        assertEquals(500, files.app.data.rowsOf("a," + "x".repeat(9_000))!![0][1].length)
        assertEquals(2, files.app.ui.tableOf("a,b\n1,2")!!.size)
    }

    @Test
    fun wordsOfPapers() {
        val file = File(inside, "letter.docx")
        paper(file, LETTER)
        val found = files.app.data.wordsIn(file.inputStream())
        assertTrue(found.isWhole)
        assertEquals(listOf("Our trip", "We leave on Friday\tearly & dry", "boots", "once", ""), found.blocks.map { it.text })
        assertEquals(listOf(1, 0, 0, 0, 0), found.blocks.map { it.level })
        assertEquals(2, found.blocks[2].indent)
        assertEquals(listOf(listOf("Day", "Place"), listOf("1", "Harbor\nIsland")), found.blocks[4].rows)
        assertEquals(6, files.app.ui.partsOf(found.blocks).size)

        val space = "xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\" xmlns:text=\"urn:oasis:names:tc:opendocument:xmlns:text:1.0\" xmlns:table=\"urn:oasis:names:tc:opendocument:xmlns:table:1.0\""
        paper(
            file,
            "<office:document-content $space><office:body><office:text><text:tracked-changes><text:p>deleted</text:p></text:tracked-changes><text:h text:outline-level=\"2\">Plan</text:h>" +
                "<text:p>a<text:s text:c=\"3\"/>b<text:span>c</text:span><office:annotation><text:p>note</text:p></office:annotation></text:p><text:list><text:list-item><text:p>milk</text:p></text:list-item></text:list>" +
                "<table:table><table:table-row><table:table-cell><text:p>1</text:p></table:table-cell><table:table-cell><text:p>2</text:p></table:table-cell></table:table-row></table:table></office:text></office:body></office:document-content>",
            "content.xml",
        )
        val other = files.app.data.wordsIn(file.inputStream()).blocks
        assertEquals(listOf("Plan", "a   bc", "milk", ""), other.map { it.text })
        assertEquals(listOf(2, 0, 0, 0), other.map { it.level })
        assertEquals(1, other[2].indent)
        assertEquals(listOf(listOf("1", "2")), other[3].rows)
    }

    // Made to break the app
    @Test
    fun badPapers() {
        val file = File(inside, "bad.docx")
        val start = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
        val bombs = "<!DOCTYPE x [<!ENTITY a \"" + "ha".repeat(1_000) + "\"><!ENTITY b \"" + "&a;".repeat(1_000) + "\"><!ENTITY c \"" + "&b;".repeat(1_000) + "\">]>"
        for (xml in listOf("", "no xml", "$start<w:p><w:t>cut", "$bombs$start<w:p><w:r><w:t>&c;</w:t></w:r></w:p></w:document>", start + "</w:p></w:tbl></w:document>")) {
            paper(file, xml)
            try {
                assertTrue(xml.take(40), files.app.data.wordsIn(file.inputStream()).blocks.sumOf { it.text.length } < 3_000_000)
            } catch (_: IOException) {
            }
        }
        file.writeText("not a zip")
        try {
            files.app.data.wordsIn(file.inputStream())
            fail("Read")
        } catch (e: Trouble) {
            assertEquals(R.string.cant_show, e.text)
        }
        // A table of nearly nothing, a million times
        paper(file, "$start<w:tbl>" + "<w:tr><w:tc><w:p><w:r><w:t>x</w:t></w:r></w:p></w:tc></w:tr>".repeat(400_000) + "</w:tbl></w:document>")
        assertFalse(files.app.data.wordsIn(file.inputStream()).isWhole)
        // Very long, and very deep
        paper(file, start + "<w:p><w:r><w:t>${"word ".repeat(20)}</w:t></w:r></w:p>".repeat(30_000) + "</w:document>")
        assertFalse(files.app.data.wordsIn(file.inputStream()).isWhole)
        paper(file, start + "<w:tbl><w:tr><w:tc>".repeat(5_000) + "<w:p><w:r><w:t>x</w:t></w:r></w:p>" + "</w:tc></w:tr></w:tbl>".repeat(5_000) + "</w:document>")
        assertEquals("x", files.app.data.wordsIn(file.inputStream()).blocks.single().rows!!.single().single())
    }

    @Test
    fun writingInTheLockedFolder() = runBlocking {
        val locked = Locked(ApplicationProvider.getApplicationContext<Application>(), phone) { inside.path }
        locked.make("correct horse")
        val id = locked.write(null, "diary.txt", "first".toByteArray(), "Trip")
        locked.refresh()
        val place = files.app.data.LockedPlace(locked)
        fun text() = place.read(id).use { it.readBytes().decodeToString() }
        assertEquals("first", text())
        val before = File(locked.folder).list()!!.toSet()
        assertEquals(id, locked.write(id, "ignored", "second and longer".toByteArray()))
        locked.refresh()
        assertEquals("second and longer", text())
        locked.files.single().let { assertEquals(listOf("diary.txt", "Trip", 17L), listOf(it.name, it.folder, it.size)) }
        // Nothing is left over, and nothing can be read
        assertEquals(before, File(locked.folder).list()!!.toSet())
        for (one in File(locked.folder).listFiles()!!) one.readText(Charsets.ISO_8859_1).let { assertFalse("second" in it || "diary" in it) }
        val back = locked.takeOut(locked.files.single(), card.path)
        assertEquals("second and longer", File(back).readText())
        try {
            locked.write(id, "", "x".toByteArray())
            fail("Written")
        } catch (e: Trouble) {
            assertEquals(R.string.file_gone, e.text)
        }
        locked.close()
        try {
            locked.write(null, "a.txt", "x".toByteArray())
            fail("Written")
        } catch (e: Trouble) {
            assertEquals(R.string.locked_shut, e.text)
        }
    }

    @Test
    fun namesWithoutTheirEnding() {
        for ((name, start, end) in listOf(
            Triple("film.mp4", "film", ".mp4"), Triple("photos.tar.gz", "photos", ".tar.gz"), Triple("README", "README", ""), Triple(".nomedia", ".nomedia", ""), Triple("Report 1.5 final", "Report 1.5 final", ""),
        )) assertEquals(start to end, files.app.data.nameAndEnding(name, false))
        assertEquals("Trip 1.5" to "", files.app.data.nameAndEnding("Trip 1.5", true))
        assertEquals("trip.mp4", files.app.data.withEnding(" trip ", ".mp4"))
        assertEquals("trip.mp4", files.app.data.withEnding("trip.mp4", ".mp4"))
        // Only an ending is no name: it would be hidden
        assertEquals("", files.app.data.withEnding("  ", ".mp4"))
        assertEquals("trip", files.app.data.withEnding("trip", ""))
    }

    // What the app remembers about folders

    private fun settings() = Settings(ApplicationProvider.getApplicationContext<Application>())

    @Test
    fun settingsFollowAFolder() {
        val settings = settings()
        fun where(path: String) = Where("phone", path)
        settings.stars = setOf("/s/a", "/s/a/b", "/s/ab")
        settings.startFolder = "/s/a/b"
        settings.lastFolders = "/s/x\n/s/a"
        settings.sortBy("phone:/s/a", Sort.NEWEST, isOwn = true)
        settings.sortBy("phone:/s/new", Sort.LARGEST, isOwn = true)
        settings.keepPage("phone:/s/a/b/book.pdf", 7)
        settings.keepTime("phone:/s/a/b/film.mp4", 90_000)
        settings.saveBackup(BackupPair(where("/s/a"), Where("saf:content://x:1", "copy"), 5, true))
        settings.open = files.app.data.textOf(files.app.data.OpenFolders(listOf(where("/s/a/b"), where("/s/ab")), 1))
        settings.follow(listOf(files.app.data.Move(where("/s/a"), where("/s/new"))))
        assertEquals(setOf("/s/new", "/s/new/b", "/s/ab"), settings.stars)
        assertEquals("/s/new/b", settings.startFolder)
        assertEquals("/s/x\n/s/new", settings.lastFolders)
        // Of what was there before nothing is left
        assertEquals(Sort.NEWEST, settings.sortingOf("phone:/s/new"))
        assertEquals(1, settings.sorts.size)
        assertEquals(7, settings.pageOf("phone:/s/new/b/book.pdf"))
        assertEquals(90_000, settings.timeOf("phone:/s/new/b/film.mp4"))
        assertEquals(0, settings.pageOf("phone:/s/a/b/book.pdf"))
        assertEquals("/s/new", settings.backups.single().from.path)
        assertEquals(5L, settings.backups.single().last)
        assertEquals(listOf("/s/new/b", "/s/ab"), files.app.data.openIn(settings.open)!!.folders.map { it.path })
        // The other side of a backup, in a place with ":" in its name
        settings.follow(listOf(files.app.data.Move(Where("saf:content://x:1", "copy"), Where("saf:content://x:1", "copy 2"))))
        assertEquals("copy 2", settings.backups.single().to.path)
        // Two change their names with each other
        settings.stars = setOf("/s/one")
        settings.follow(listOf("/s/one" to "/s/t", "/s/two" to "/s/one", "/s/t" to "/s/two").map { (from, to) -> files.app.data.Move(where(from), where(to)) })
        assertEquals(setOf("/s/two"), settings.stars)
    }

    @Test
    fun movedFoldersAreTold() {
        inside.with("a/deep/book.pdf")
        inside.with("a/one.txt")
        val settings = settings()
        val before = setOf(File(inside, "a").path, File(inside, "a/deep").path)
        settings.stars = before
        // On the same storage
        File(inside, "to").mkdirs()
        val moved = transfer(true, listOf(File(inside, "a")), File(inside, "to"))
        settings.follow(moved.moves)
        assertEquals(setOf(File(inside, "to/a").path, File(inside, "to/a/deep").path), settings.stars)
        val back = ArrayList<files.app.data.Move>()
        assertEquals(0, undo(moved.steps, bin) { back += it })
        settings.follow(back)
        assertEquals(before, settings.stars)
        // To the card, which is copying and deleting
        settings.keepPage("phone:" + File(inside, "a/deep/book.pdf").path, 4)
        settings.follow(transfer(true, listOf(File(inside, "a")), card).moves)
        assertEquals(setOf(File(card, "a").path, File(card, "a/deep").path), settings.stars)
        assertEquals(4, settings.pageOf("phone:" + File(card, "a/deep/book.pdf").path))
        // Into one that is there already
        inside.with("a/two.txt")
        settings.stars = setOf(File(inside, "a").path)
        settings.follow(transfer(true, listOf(File(inside, "a")), card).moves)
        assertEquals(setOf(File(card, "a").path), settings.stars)
        // Copying is no move
        settings.stars = setOf(File(card, "a").path)
        settings.follow(transfer(false, listOf(File(card, "a")), inside).moves)
        assertEquals(setOf(File(card, "a").path), settings.stars)
    }

    // Names by content

    @Test
    fun namesByContent() {
        val all = listOf("IMG_1.jpg", "IMG_2.jpg", "2026-07-14 15.30.12 (2).jpg", "song.mp3", "notes.txt", "evil.mp3").map { item(inside.with(it)) }
        val known = mapOf(0 to "2026-07-14 15.30.12", 1 to "2026-07-14 15.30.12", 2 to "2026-07-14 15.30.12", 3 to "AC/DC - What: a song?", 5 to "../../x").map { (i, name) -> all[i].key to name }.toMap()
        assertEquals(
            listOf("2026-07-14 15.30.12 (3).jpg", "2026-07-14 15.30.12 (4).jpg", "2026-07-14 15.30.12 (2).jpg", "AC_DC - What_ a song_.mp3", "notes.txt", "_.._x.mp3"),
            newNames(all, NewNames.ByContent(known, listOf("2026-07-14 15.30.12.JPG"))),
        )
        assertNull(files.app.data.cleanName(" ... ", ".mp3"))
        assertTrue(files.app.data.cleanName("ä".repeat(400), ".mp3")!!.let { it.toByteArray().size <= 255 && it.endsWith(".mp3") })
        assertEquals("2026-07-14T15:30:12", files.app.data.exifTimeOf("2026:07:14 15:30:12").toString())
        for (bad in listOf(null, "", "0000:00:00 00:00:00", "2026:13:14 15:30:12", "    :  :     :  :  ")) assertNull(files.app.data.exifTimeOf(bad))
        val helsinki = java.time.ZoneId.of("Europe/Helsinki")
        assertEquals("2026-07-14T15:30:12", files.app.data.filmTimeOf("20260714T123012.000Z", helsinki).toString())
        for (bad in listOf(null, "2026", "19040101T000000.000Z", "20261399T123012.000Z")) assertNull(files.app.data.filmTimeOf(bad, helsinki))
    }

    // Photos without a location

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun photosLoseTheirLocation() {
        for ((ending, format) in listOf("jpg" to Bitmap.CompressFormat.JPEG, "png" to Bitmap.CompressFormat.PNG, "webp" to Bitmap.CompressFormat.WEBP_LOSSY)) {
            val file = photo(File(inside, "photo.$ending"), "2026:07:14 15:30:12", format)
            assertNotNull(ending, ExifInterface(file).latLong)
            assertTrue(ending, "secret" in file.readText(Charsets.ISO_8859_1))
            // A comment, and a film behind the photo with a location of its own
            if (ending == "jpg") file.writeBytes(file.readBytes().let { it.copyOf(2) + byteArrayOf(-1, 0xFE.toByte(), 0, 8) + "secret".toByteArray() + it.drop(2) } + "secret film".toByteArray())
            if (ending == "png") file.appendText("secret film")
            val before = file.readBytes()
            val to = File(inside, "clean.$ending")
            files.app.data.copyWithoutLocation(item(file), to)
            assertArrayEquals(ending, before, file.readBytes())
            val exif = ExifInterface(to)
            assertNull(ending, exif.latLong)
            assertEquals(ending, "2026:07:14 15:30:12", exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
            assertEquals(ending, 6, exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, 0))
            assertFalse(ending, "secret" in to.readText(Charsets.ISO_8859_1))
            val one = android.graphics.BitmapFactory.decodeFile(file.path)
            val other = android.graphics.BitmapFactory.decodeFile(to.path)
            assertEquals(ending, one.width to one.height, other.width to other.height)
            assertEquals(ending, one.getPixel(40, 30), other.getPixel(40, 30))
        }
        fun trouble(name: String, bytes: ByteArray) = try {
            files.app.data.copyWithoutLocation(item(File(inside, name).apply { writeBytes(bytes) }), File(inside, "never"))
            0
        } catch (e: Trouble) {
            e.text
        }
        assertEquals(R.string.location_stays, trouble("a.gif", "GIF89a and more".toByteArray()))
        assertEquals(R.string.location_stays, trouble("a.heic", "    ftypheic and more".toByteArray()))
        // What it really is counts, not its name
        assertEquals(R.string.location_stays, trouble("b.jpg", "    ftypheic and more".toByteArray()))
        assertEquals(R.string.cant_show, trouble("c.jpg", byteArrayOf(-1, 0xD8.toByte(), -1)))
        assertEquals(R.string.cant_show, trouble("empty.jpg", ByteArray(0)))
    }

    @Test
    fun sharedTextBecomesAFile() = runBlocking {
        fun name(title: String?, text: String) = files.app.ui.GivenText(title, text.toByteArray(), text).list("").single().name
        assertEquals("Shopping.txt", name("Shopping", "milk"))
        assertEquals("milk and bread.txt", name(null, "\n  milk and bread\neggs"))
        assertEquals("https___example.org_a.txt", name(" ", "https://example.org/a"))
        assertEquals("This is a long sentence that goes on.txt", name(null, "This is a long sentence that goes on and on without an end"))
        assertEquals("text.txt", name(null, "..."))
        val given = files.app.ui.GivenText(null, "äö".toByteArray(), "äö")
        Transfer(bin, false, never).run(given.list(""), phone, inside.path)
        assertEquals(listOf("äö.txt=äö"), tree(inside))
    }

    // Encrypted backups

    private val seals by lazy { files.app.data.Seals(File(temporary.root, "seals")) }

    // Nothing can get another name there, as in the folders of other apps
    private inner class Simple : Place by phone {
        override val usesParts get() = false
        override fun hasBin(path: String) = false
    }

    private suspend fun backUp(place: Place, ask: suspend (Clashing) -> Answer = never) {
        val work = Transfer(bin, false, ask, check = true)
        val plan = planOf(compare(phone, inside.path, place, card.path))
        for (one in plan.new + plan.changed) work.run(listOf(one.first!!), place, if (one.folder.isEmpty()) card.path else place.child(card.path, one.folder))
        work.checkAll()
        work.close()
        assertEquals(emptyList<String>(), work.failed.map { it.item.name + it.why })
    }

    private suspend fun isBackedUp(place: Place) = planOf(compare(phone, inside.path, place, card.path)).isDone
    private fun raw() = card.walkTopDown().filter { it.isFile && ".files-bin" !in it.path }.toList()

    private fun someFiles(): Long {
        val old = now / 1000 * 1000 - 5 * DAY
        inside.with("list.txt", "milk")
        inside.with("Trip/Day 1/empty.txt", "")
        inside.with("Trip/x.age", "not really")
        // One piece, a little more, and many
        for (size in listOf(65_535, 65_536, 65_537, 131_072, 700_001)) File(inside, "Trip/$size.bin").writeBytes(ByteArray(size) { (it * 31 + size).toByte() })
        inside.walkTopDown().filter { it.isFile }.forEach { it.setLastModified(old) }
        return old
    }

    @Test
    fun sealedBackup() = runBlocking {
        val old = someFiles()
        for (under in listOf(phone, Simple())) {
            val place = seals.make(under, card.path, "correct horse")
            assertEquals(2, planOf(compare(phone, inside.path, place, card.path)).new.size)
            assertEquals(emptyList<Item>(), place.list(card.path))
            backUp(place)
            assertTrue(isBackedUp(place))
            // Nothing that can be read, and nothing left over
            assertTrue(raw().all { it.name.endsWith(".age") })
            assertEquals(8 + 2, raw().size)
            assertTrue(raw().none { "milk" in it.readText(Charsets.ISO_8859_1) })
            assertEquals(File(inside, "Trip/65537.bin").length(), place.item(File(card, "Trip/65537.bin").path)!!.size)

            // A file changes, also to one of another length
            File(inside, "list.txt").run {
                writeText("milk and bread")
                setLastModified(old + DAY)
            }
            backUp(place, answer(Clash.REPLACE))
            assertTrue(isBackedUp(place))
            assertEquals(10, raw().size)
            assertEquals("milk and bread", place.read(File(card, "list.txt").path).use { it.readBytes().decodeToString() })

            // On another phone
            val other = files.app.data.Seals(temporary.newFolder())
            assertEquals(null, other.known(under, card.path))
            assertEquals(card.path, other.rootOf(under, File(card, "Trip/Day 1").path))
            assertEquals(null, other.rootOf(under, inside.path))
            try {
                other.open(under, card.path, "wrong horse")
                fail("Opened")
            } catch (e: Trouble) {
                assertEquals(R.string.wrong_key, e.text)
            }
            val again = other.open(under, card.path, "correct horse")
            val back = temporary.newFolder()
            Transfer(bin, false, never).apply { run(again.list(card.path), phone, back.path) }.let { assertTrue(it.failed.isEmpty()) }
            val files = inside.walkTopDown().filter { it.isFile }.map { it.relativeTo(inside).path }.toList()
            assertEquals(8, files.size)
            for (name in files) assertTrue(name, File(inside, name).readBytes().contentEquals(File(back, name).readBytes()))
            assertTrue(isBackedUp(other.known(under, card.path)!!))

            // And with age itself: the key file opens with the password, and the key in it opens the rest
            val key = java.io.ByteArrayOutputStream().also { kage.Age.decryptStream(passwordIdentity("correct horse"), File(card, "files-backup-key.age").inputStream(), it) }.toByteArray().decodeToString()
            val file = java.io.ByteArrayOutputStream().also { kage.Age.decryptStream(identitiesIn(key)!!, File(card, "list.txt.age").inputStream(), it) }
            assertEquals("milk and bread", file.toByteArray().decodeToString())
            card.listFiles()!!.forEach { it.deleteRecursively() }
            File(inside, "list.txt").run {
                writeText("milk")
                setLastModified(old)
            }
        }
    }

    @Test
    fun sealedKeyIsNeverLost() = runBlocking {
        inside.with("a.txt", "abc")
        val first = File(card, "files-backup-key.age")
        val second = File(card, "files-backup-key-copy.age")
        for (under in listOf(phone, Simple())) {
            val place = seals.make(under, card.path, "correct horse")
            val good = first.readBytes()
            assertTrue(good.contentEquals(second.readBytes()))
            // One damaged, one gone, both gone
            first.writeText("x")
            place.keepKey(now = true)
            second.delete()
            place.keepKey(now = true)
            assertTrue(first.readBytes().contentEquals(good) && second.readBytes().contentEquals(good))
            first.delete()
            second.delete()
            place.keepKey(now = true)
            assertTrue(first.readBytes().contentEquals(good) && second.readBytes().contentEquals(good))

            // Two files that are no keys at all, as after a crash
            first.writeText("")
            second.writeText("no key")
            place.keepKey(now = true)
            assertTrue(first.readBytes().contentEquals(good) && second.readBytes().contentEquals(good))

            // Another password, for the same files
            backUp(place)
            place.changePassword("battery staple", seals)
            assertFalse(first.readBytes().contentEquals(good))
            assertTrue(first.readBytes().contentEquals(second.readBytes()))
            assertTrue(isBackedUp(seals.known(under, card.path)!!))
            val other = files.app.data.Seals(temporary.newFolder())
            try {
                other.open(under, card.path, "correct horse")
                fail("Opened")
            } catch (_: Trouble) {
            }
            assertTrue(isBackedUp(other.open(under, card.path, "battery staple")))

            // The key of somebody else is not touched, and nothing is written beside it
            val foreign = files.app.data.Seals(temporary.newFolder())
            first.delete()
            second.delete()
            foreign.make(under, card.path, "somebody else")
            val theirs = first.readBytes()
            val before = raw().size
            for (what in listOf<() -> Unit>({ place.keepKey(now = true) }, { files.app.data.SealedPlace(under, card.path, place.seal).write(File(card, "b.txt").path).close() })) try {
                what()
                fail("Written")
            } catch (e: Trouble) {
                assertEquals(R.string.backup_other_key, e.text)
            }
            assertTrue(first.readBytes().contentEquals(theirs) && second.readBytes().contentEquals(theirs))
            assertEquals(before, raw().size)
            assertEquals(null, seals.known(under, card.path))
            card.listFiles()!!.forEach { it.deleteRecursively() }
        }
    }

    // The drive is pulled out between the two files
    @Test
    fun passwordChangeBreaksOff() = runBlocking {
        inside.with("a.txt", "abc")
        var isBroken = false
        class Loose : Place by Simple() {
            override fun write(path: String, sync: Boolean) = if (isBroken && path.endsWith("copy.age")) throw IOException("gone") else phone.write(path, sync)
        }
        val place = seals.make(Loose(), card.path, "correct horse")
        backUp(place)
        isBroken = true
        place.changePassword("battery staple", seals)
        isBroken = false
        assertFalse(File(card, "files-backup-key-copy.age").exists())
        assertTrue(isBackedUp(seals.known(phone, card.path)!!))
        place.keepKey(now = true)
        assertTrue(File(card, "files-backup-key.age").readBytes().contentEquals(File(card, "files-backup-key-copy.age").readBytes()))
        assertTrue(isBackedUp(files.app.data.Seals(temporary.newFolder()).open(phone, card.path, "battery staple")))
        // What an ended copy left behind three days ago
        card.with(".files-part-${now - 3 * DAY}-5.age", "half")
        assertEquals(listOf("a.txt"), place.list(card.path).map { it.name })
        // Files in a folder that only looks like one are no keys
        inside.with("files-backup-key.age", "my own")
        assertEquals(null, seals.rootOf(phone, inside.path))
    }

    // Stopped after more than half, on a drive whose dates are all an hour off since the last check
    @Test
    fun checkGoesOnInSummer() = runBlocking {
        val old = now / 1000 * 1000 - 5 * DAY
        for (i in 1..5) card.with("$i.txt", "abc").setLastModified(old)
        val book = HashMap<String, files.app.data.Sum>()
        checkUp(book)
        for (i in 1..5) File(card, "$i.txt").run {
            if (i == 5) writeText("abX")
            setLastModified(old + 3600_000)
        }
        for (i in 1..4) book["$i.txt"] = book.getValue("$i.txt").let { files.app.data.Sum(it.size, old + 3600_000, it.hash, 9) }
        val end = files.app.data.checkUp(phone, inside.path, phone, card.path, book, 9)
        assertEquals("5.txt", end.harmed.single().copy.name)
        assertEquals(4 to 0, end.good to end.changed)
    }

    // A file with the name of the key
    @Test
    fun sealedKeyIsNotReplaced() = runBlocking {
        inside.with("files-backup-key", "mine")
        inside.with("Sub/files-backup-key", "below")
        val place = seals.make(phone, card.path, "correct horse")
        val good = File(card, "files-backup-key.age").readBytes()
        val work = Transfer(bin, false, answer(Clash.REPLACE), check = true)
        work.run(phone.list(inside.path), place, card.path)
        work.checkAll()
        work.close()
        assertEquals(listOf("files-backup-key"), work.failed.map { it.item.name })
        assertTrue(File(card, "files-backup-key.age").readBytes().contentEquals(good))
        assertEquals("below", place.read(File(card, "Sub/files-backup-key").path).use { it.readBytes().decodeToString() })
        assertTrue(card.listFiles()!!.none { isPart(it.name) })
        try {
            place.remove(File(card, "files-backup-key").path)
            fail("Removed")
        } catch (_: IOException) {
        }
    }

    @Test
    fun sealedBackupIsDamaged() = runBlocking {
        val old = someFiles()
        val place = seals.make(phone, card.path, "correct horse")
        backUp(place)
        val book = HashMap<String, files.app.data.Sum>()
        assertEquals(8, checkUp(book, place).new)
        assertEquals(8, checkUp(book, place).good)
        // One letter in the last piece, and one that was cut off between two pieces
        fun change(name: String, how: (ByteArray) -> ByteArray) = File(card, name).run {
            writeBytes(how(readBytes()))
            setLastModified(old)
        }
        change("Trip/700001.bin.age") { bytes -> bytes.also { it[bytes.size - 100] = (it[bytes.size - 100] + 1).toByte() } }
        change("Trip/131072.bin.age") { bytes -> bytes.copyOf(bytes.size - 65_552) }
        val harmed = checkUp(book, place).harmed.associateBy { it.copy.name }
        assertEquals(setOf("700001.bin", "131072.bin"), harmed.keys)
        assertEquals(File(inside, "Trip/700001.bin").path, harmed.getValue("700001.bin").original?.path)
        // It is not taken for a good one
        assertEquals(listOf("131072.bin"), planOf(compare(phone, inside.path, place, card.path)).changed.map { it.first!!.name })
        val back = temporary.newFolder()
        val work = Transfer(bin, false, never).apply { run(place.list(File(card, "Trip").path), phone, back.path) }
        assertEquals(setOf("700001.bin", "131072.bin"), work.failed.map { it.item.name }.toSet())
        assertEquals(5, back.listFiles()!!.size)
    }

    // A check that Android stops after six hours
    @Test
    fun checkGoesOn() = runBlocking {
        val old = now / 1000 * 1000 - 5 * DAY
        for (i in 1..6) card.with("$i.txt", "abc").setLastModified(old)
        var most = 3
        val read = ArrayList<String>()
        class Slow : Place by phone {
            override fun list(path: String) = phone.list(path).map { it.copy(place = this) }.sortedBy { it.name }
            override fun read(path: String): java.io.InputStream {
                if (read.size == most) throw kotlinx.coroutines.CancellationException("Six hours")
                read += path.takeLast(5)
                return phone.read(path)
            }
        }
        val book = HashMap<String, files.app.data.Sum>()
        suspend fun check(round: Long, isFirst: Boolean) = files.app.data.checkUp(phone, inside.path, Slow(), card.path, book, round, isFirst)
        suspend fun stopped(round: Long, isFirst: Boolean) = try {
            check(round, isFirst)
            fail("Went to the end")
        } catch (_: kotlinx.coroutines.CancellationException) {
        }
        stopped(7, true)
        assertEquals(3, book.size)
        most = 99
        check(7, true).let { assertEquals(listOf(0, 6, 0), listOf(it.good, it.new, it.harmed.size)) }
        assertEquals((1..6).map { "$it.txt" }, read)
        // The next one reads all of them. What was damaged is told, also when the check was stopped after it.
        File(card, "2.txt").run {
            writeText("abX")
            setLastModified(old)
        }
        read.clear()
        most = 4
        stopped(8, false)
        read.clear()
        most = 99
        val end = check(8, false)
        assertEquals(listOf("2.txt", "5.txt", "6.txt"), read)
        assertEquals(5, end.good)
        assertEquals("2.txt", end.harmed.single().copy.name)
        // Changed in between: then it is read again
        card.with("4.txt", "new text")
        read.clear()
        assertEquals(1, check(8, false).changed)
        assertEquals(listOf("2.txt", "4.txt"), read)

        // Lists from before still count
        val file = File(inside, "sums")
        val hash = "0".repeat(64)
        file.writeText("$hash 3 4 old name.txt\n$hash:12 5 6 new name.txt\n")
        val found = files.app.data.SumBook(file).read()
        assertEquals(listOf(0L, 12L), found.values.map { it.round })
        files.app.data.SumBook(file).write(found)
        assertEquals(listOf(0L, 12L), files.app.data.SumBook(file).read().values.map { it.round })
        val pair = BackupPair(Where("phone", "/a"), Where("phone", "/b"), 0, true, round = now, seal = "age1x")
        assertEquals(listOf(pair), backupsIn(textOf(listOf(pair))))
        assertEquals(listOf(now, 0L, 0L), listOf(now, now + 31 * DAY, now - DAY).map(pair::openRound))
    }

    @Test
    fun sheets() {
        val file = File(inside, "costs.xlsx")
        ZipTools.make(file, *COSTS)
        val found = files.app.data.sheetsIn { file.inputStream() }
        assertTrue(found.isWhole)
        assertEquals(listOf("Trip", "", "Second", ""), found.blocks.map { it.text })
        assertEquals(
            listOf(
                listOf("What", "Euro", "Day", "Paid"),
                listOf("Ferry & bus", "48.50", "14 Jul 2026", "TRUE"),
                listOf("", "0.3", "", "12.5%"),
                listOf("Sum", "48.8", "", "", "#N/A"),
            ),
            found.blocks[1].rows,
        )
        assertEquals(listOf(listOf("in the cell")), found.blocks[3].rows)

        fun cell(value: String, code: String) = files.app.data.numberText(value, files.app.data.lookOf(code), false)
        assertEquals("5 Mar 2026 · 14:05", cell("46086.586805555555", "dd/mm/yyyy hh:mm"))
        assertEquals("5 Mar 2026", cell("46086", "[$-409]d\\ mmm\\ yyyy;@"))
        assertEquals("18:30", cell("0.77083333333333337", "h:mm AM/PM"))
        assertEquals("30:15", cell("1.2604166666666667", "[h]:mm"))
        assertEquals("1 Jan 1900", cell("1", "yyyy"))
        assertEquals("1234.50", cell("1234.5", "#,##0.00\\ \"kr dm\";[Red]-#,##0.00"))
        assertEquals("1234567", cell("1234567", "#,##0,"))
        assertEquals("0.1", cell("0.1", "General"))
        assertEquals("1E+300", cell("1E+300", "General"))
        assertEquals("-3", cell("-3", "yyyy"))
        assertEquals("x", cell("x", "0"))
    }

    @Test
    fun badSheets() {
        val file = File(inside, "bad.xlsx")
        fun read() = files.app.data.sheetsIn { file.inputStream() }
        fun with(name: String, xml: String) = ZipTools.make(file, *COSTS.map { if (it.first == name) name to xml else it }.toTypedArray())
        val sheet = "xl/worksheets/sheet1.xml"
        val start = "<worksheet><sheetData>"
        val bomb = "<!DOCTYPE x [<!ENTITY a \"" + "ha".repeat(1_000) + "\"><!ENTITY b \"" + "&a;".repeat(1_000) + "\"><!ENTITY c \"" + "&b;".repeat(1_000) + "\">]>"
        for (xml in listOf("", "no xml", "$start<row><c r=\"A1\"><v>1", "$bomb$start<row><c t=\"str\"><v>&c;</v></c></row></sheetData></worksheet>", "$start</c></row></worksheet>")) {
            with(sheet, xml)
            try {
                assertTrue(xml.take(40), read().blocks.sumOf { it.rows.orEmpty().sumOf { row -> row.sumOf(String::length) } } < 3_000_000)
            } catch (_: IOException) {
            }
        }
        // Texts and looks that are not there, a column far away, numbers that would become very long
        with(sheet, "$start<row><c t=\"s\"><v>99</v></c><c s=\"99\"><v>5</v></c><c r=\"XFD1\"><v>6</v></c><c r=\"C1\"><v>1E999999999</v></c></row></sheetData></worksheet>")
        read().let {
            assertFalse(it.isWhole)
            assertEquals(listOf("", "5", "1E999999999"), it.blocks[1].rows!!.single())
        }
        // Nearly nothing, a million times
        with(sheet, start + "<row><c><v>1</v></c></row>".repeat(400_000) + "</sheetData></worksheet>")
        assertFalse(read().isWhole)
        with(sheet, start + "<row><c s=\"1\"/></row>".repeat(2_500_000) + "</sheetData></worksheet>")
        assertFalse(read().isWhole)
        with("xl/sharedStrings.xml", "<sst>" + "<si><t>${"word ".repeat(30)}</t></si>".repeat(100_000) + "</sst>")
        assertFalse(read().isWhole)
        file.writeText("not a zip")
        try {
            read()
            fail("Read")
        } catch (e: Trouble) {
            assertEquals(R.string.cant_show, e.text)
        }
    }
}

package files.app

import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.launch
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.center
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.hasContentDescription
import android.content.Intent
import android.os.Environment
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.hasSetTextAction
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.longClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Two classes, so they run side by side
abstract class Screens {
    protected lateinit var main: File

    @get:Rule(order = 0)
    val phone = object : ExternalResource() {
        override fun before() {
            TestApp.access = true
            ZipTools.use()
            main = Environment.getExternalStorageDirectory()
            main.mkdirs()
            main.with("Documents/letter.txt", "Dear Anna,\nthe key is under the mat.\n")
            main.with("Documents/list.md", "milk")
            main.with("Download/report.pdf")
            main.with("notes.txt", "one\ntwo\n")
            ZipTools.make(File(main, "photos.zip"), "Lapland/one.txt" to "1", "readme.txt" to "hello")
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<MainActivity>()
    protected val hands by lazy { Hands(rule) }
    protected val app get() = rule.activity.application as FilesApp

    protected fun back() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }
}

// Runs the real app without a phone, and saves pictures of it in build/screenshots
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h740dp-xhdpi", application = TestApp::class)
class ScreenTest : Screens() {
    @Test
    fun foldersAndBack() = with(hands) {
        waitForText("Documents")
        waitForText("2 things")
        picture("folders")
        tap("Documents")
        waitForText("letter.txt")
        picture("folder")
        back()
        waitForText("Download")
        tap("Recent")
        waitForText("report.pdf")
        picture("recent")
        tap("Archives")
        waitUntilGone("report.pdf")
        waitForText("photos.zip")
        tap("All")
        waitForText("report.pdf")
    }

    @Test
    fun newFolderAndRename() = with(hands) {
        waitForText("Documents")
        press("New")
        picture("new")
        tap("New folder")
        type("Name", "a/b")
        picture("name")
        waitForText("A name can’t have / in it")
        type("Name", "Trip", 0)
        tap("Create")
        waitForText("Trip")
        assertTrue(File(main, "Trip").isDirectory)
        select("Trip")
        menu("Rename")
        type("Name", "Journey", 0)
        tap("Rename")
        waitForText("Journey")
        tap("Undo")
        waitForText("Trip")
        assertFalse(File(main, "Journey").exists())
    }

    @Test
    fun foldersInTwoColumns() = with(hands) {
        for (name in listOf("Alpha", "Beta", "Gamma")) main.with("Trips/$name/x.txt")
        main.with("Trips/a very long name of a film, much too long for only one line.mp4")
        main.with("Trips/map.docx")
        fun place(name: String) = rule.onNode(hasText(name) and hasClickAction()).fetchSemanticsNode().boundsInRoot
        rule.runOnUiThread { app.lookAgain() }
        tap("Trips")
        waitForText("Gamma")
        picture("rows")
        // Two lines of a name are not higher
        assertEquals(place("Alpha").height, place("a very long name of a film, much too long for only one line.mp4").height, 1f)
        assertTrue(place("Beta").top > place("Alpha").top)
        rule.runOnUiThread { app.settings.twoColumns = true }
        rule.waitForIdle()
        picture("two-columns")
        assertEquals(place("Alpha").top, place("Beta").top, 1f)
        assertTrue(place("Beta").left > place("Alpha").left && place("Gamma").top > place("Alpha").top)
        assertEquals(place("Alpha").width, place("Gamma").width, 1f)
        // The one under the finger, not its neighbour. Then one column.
        rule.onNode(hasText("Beta") and hasClickAction()).performTouchInput { longClick() }
        waitForLabel("1 selected")
        rule.waitForIdle()
        assertTrue(place("Beta").top > place("Alpha").top)
        rule.onNode(hasText("Beta") and hasClickAction()).assertIsOn()
        rule.onNode(hasText("Alpha") and hasClickAction()).assertIsOff()
        press("Cancel")
        waitFor("nothing selected") { rule.onAllNodes(hasContentDescription("1 selected")).fetchSemanticsNodes().isEmpty() }
        assertEquals(place("Alpha").top, place("Beta").top, 1f)
        tap("Beta")
        waitForText("x.txt")
    }

    @Test
    fun scrollFast(): Unit = with(hands) {
        for (i in 0 until 26) for (j in 0 until 6) main.with("Many/${'a' + i} $j.txt", age = (i * 6 + j) * 5L * 86_400_000)
        for (i in 0 until 14) main.with("Few/$i.txt")
        rule.runOnUiThread { app.lookAgain() }
        fun line() = rule.onAllNodes(hasContentDescription("Scroll fast"))
        fun drag(by: Float) = line()[0].performTouchInput {
            down(center)
            moveBy(androidx.compose.ui.geometry.Offset(0f, 40f))
            moveBy(androidx.compose.ui.geometry.Offset(0f, by))
        }
        fun leave() = line()[0].performTouchInput { up() }
        fun waitForMark(mark: String) = waitFor(mark) { rule.onAllNodes(hasStateDescription(mark)).fetchSemanticsNodes().isNotEmpty() }
        // About one screen: a swipe is enough
        tap("Few")
        waitForText("3.txt")
        assertEquals(0, line().fetchSemanticsNodes().size)
        back()
        tap("Many")
        waitForText("a 0.txt")
        waitForLabel("Scroll fast")
        drag(5_000f)
        waitForMark("Z")
        rule.onNode(hasText("z 5.txt")).assertIsDisplayed()
        leave()
        drag(-5_000f)
        waitForMark("A")
        rule.onNode(hasText("a 0.txt")).assertIsDisplayed()
        leave()
        drag(500f)
        picture("fast-name")
        leave()
        // The title: to the top, and back
        val there = "abcdefghijklmnopqrstuvwxyz".map { "$it 3.txt" }.first { name -> rule.onAllNodes(hasText(name)).fetchSemanticsNodes().isNotEmpty() }
        assertFalse(sees("a 0.txt"))
        tap("Many")
        waitForText("a 0.txt")
        tap("Many")
        waitForText(there)
        rule.runOnUiThread { app.settings.sort = files.app.data.Sort.NEWEST.name }
        rule.waitForIdle()
        drag(300f)
        picture("fast-newest")
        val mark = line()[0].fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        assertTrue(mark, Regex("[A-Z][a-z]+ 20[0-9][0-9]").matches(mark))
        leave()
        Unit
    }

    // What was chosen far below doesn't run away when the list gets longer
    @Test
    fun chosenFolderStaysOnTheScreen(): Unit = with(hands) {
        for (i in 10..69) File(main, "Many/Folder $i").mkdirs()
        rule.runOnUiThread {
            app.settings.twoColumns = true
            app.lookAgain()
        }
        tap("Many")
        waitForText("Folder 27")
        rule.onNode(hasText("Folder 27") and hasClickAction()).performTouchInput { longClick() }
        waitForLabel("1 selected")
        rule.waitForIdle()
        rule.onNode(hasText("Folder 27") and hasClickAction()).assertIsDisplayed()
        picture("two-columns-selected")
        press("Cancel")
        waitFor("nothing selected") { rule.onAllNodes(hasContentDescription("1 selected")).fetchSemanticsNodes().isEmpty() }
        rule.onNode(hasText("Folder 27") and hasClickAction()).assertIsDisplayed()
        Unit
    }

    @Test
    fun renameKeepsTheEnding() = with(hands) {
        fun field() = rule.onNode(hasSetTextAction()).fetchSemanticsNode().config
        fun marked() = field()[SemanticsProperties.TextSelectionRange].let { it.min to it.max }
        tap("Documents")
        select("letter.txt")
        menu("Rename")
        waitFor("a field") { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        assertEquals("letter", field()[SemanticsProperties.EditableText].text)
        assertEquals(0 to 6, marked())
        picture("rename")
        // Nothing left: not a hidden file that is only an ending
        type("Name", "", 0)
        tap("Rename")
        waitForText("A name is needed")
        type("Name", "Letter to Anna", 0)
        tap("Extension")
        assertEquals("Letter to Anna.txt", field()[SemanticsProperties.EditableText].text)
        assertEquals(15 to 18, marked())
        picture("rename-extension")
        tap("Name")
        assertEquals("Letter to Anna", field()[SemanticsProperties.EditableText].text)
        tap("Rename")
        waitFor("renamed") { File(main, "Documents/Letter to Anna.txt").exists() }
        waitForText("Letter to Anna.txt")
        select("Letter to Anna.txt")
        menu("Rename")
        tap("Extension")
        type("Name", "Letter.md", 0)
        tap("Rename")
        waitFor("another ending") { File(main, "Documents/Letter.md").exists() }
    }

    @Test
    fun deleteAndUndo() = with(hands) {
        select("notes.txt")
        waitForLabel("1 selected")
        picture("selected")
        press("Menu")
        picture("selected-menu")
        tap("Details")
        waitForText("Checksums")
        press("Back")
        press("Delete")
        waitFor("deleted") { !File(main, "notes.txt").exists() }
        waitForText("1 moved to the bin")
        picture("deleted")
        tap("Undo")
        waitFor("back") { File(main, "notes.txt").exists() }
        assertEquals("one\ntwo\n", File(main, "notes.txt").readText())
    }

    @Test
    fun copyWithTheSameName() = with(hands) {
        main.with("Download/notes.txt", "old")
        select("notes.txt")
        press("Copy")
        waitForText("Copy to")
        picture("copy-to")
        tap("Download")
        tap("Copy here")
        waitForText("notes.txt is already there")
        picture("clash")
        tap("Replace")
        waitForText("1 copied")
        assertEquals("one\ntwo\n", File(main, "Download/notes.txt").readText())
        tap("Undo")
        waitFor("old one back") { File(main, "Download/notes.txt").let { it.exists() && it.readText() == "old" } }
    }

    @Test
    fun binPage() = with(hands) {
        select("notes.txt")
        press("Delete")
        waitForText("1 moved to the bin")
        menu("Bin")
        waitForText("30 days left")
        picture("bin")
        tap("notes.txt")
        press("Restore")
        waitForText("The bin is empty")
        assertTrue(File(main, "notes.txt").exists())
    }

    @Test
    fun editText() = with(hands) {
        tap("notes.txt")
        waitFor("text") { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasSetTextAction()).performTextReplacement("one\nthree\n")
        picture("text")
        // Another app writes into it: its text must not be lost
        File(main, "notes.txt").writeText("from another app")
        press("Save")
        waitForText("Not saved. Another app changed this file in the meantime.")
        assertEquals("from another app", File(main, "notes.txt").readText())
        press("Back")
        tap("Don’t save")
        tap("notes.txt")
        waitForText("from another app")
        rule.onNode(hasSetTextAction()).performTextReplacement("one\nthree\n")
        rule.waitForIdle()
        back()
        waitForText("Save the changes?")
        picture("save")
        tap("Save")
        waitFor("saved") { File(main, "notes.txt").readText() == "one\nthree\n" }
        waitUntilGone("Save the changes?")
        assertEquals(emptyList<String>(), main.list()!!.filter { it.startsWith(".files-part") })
    }

    @Test
    fun archiveLikeAFolder() = with(hands) {
        tap("photos.zip")
        waitForText("Lapland")
        picture("archive")
        menu("Extract all")
        tap("Extract here")
        waitForText("Extracted")
        assertEquals("1", File(main, "photos/Lapland/one.txt").readText())
        assertEquals("hello", File(main, "photos/readme.txt").readText())
    }

    @Test
    fun severalArchives() = with(hands) {
        ZipTools.make(File(main, "locked a.zip"), "a.txt" to "a")
        ZipTools.make(File(main, "locked b.zip"), "b.txt" to "b", "../evil.txt" to "x")
        rule.runOnUiThread { app.lookAgain() }
        select("photos.zip")
        select("locked a.zip")
        select("locked b.zip")
        waitForLabel("3 selected")
        menu("Extract")
        tap("Extract here")
        waitForText("locked a.zip", part = true)
        type("Password", "wrong")
        tap("Open")
        waitForText("Wrong password")
        type("Password", "secret", 0)
        picture("extract-password")
        tap("Open")
        waitForText("3 archives extracted. 1 link or unsafe name was left out")
        assertEquals("a", File(main, "locked a/a.txt").readText())
        assertEquals("b", File(main, "locked b/b.txt").readText())
        assertEquals("1", File(main, "photos/Lapland/one.txt").readText())
    }

    @Test
    fun tryAgain() = with(hands) {
        val bad = main.with("Documents/bad.txt", "bad")
        assertTrue(bad.setReadable(false))
        select("Documents")
        press("Copy")
        tap("Download")
        tap("Copy here")
        waitForText("1 could not be copied")
        waitForText("bad.txt")
        waitForText("2 others are done.")
        picture("not-done")
        assertTrue(bad.setReadable(true))
        tap("Try again")
        waitForText("3 copied")
        assertEquals("bad", File(main, "Download/Documents/bad.txt").readText())
        tap("Undo")
        waitFor("all of it undone") { !File(main, "Download/Documents").exists() }
    }

    // Joined with a folder of the same name, so each file moves on its own
    @Test
    fun tryAgainToMove() = with(hands) {
        val bad = main.with("Documents/deep/bad.txt", "bad")
        main.with("Download/Documents/deep/other.txt")
        assertTrue(bad.parentFile!!.setWritable(false))
        select("Documents")
        press("Move")
        tap("Download")
        tap("Move here")
        waitForText("1 could not be moved")
        assertTrue(bad.exists())
        // It waits for whoever comes back, also in a new window
        rule.activityRule.scenario.recreate()
        waitForText("bad.txt")
        assertTrue(bad.parentFile!!.setWritable(true))
        tap("Try again")
        waitForText("3 moved")
        assertEquals("bad", File(main, "Download/Documents/deep/bad.txt").readText())
        assertFalse(File(main, "Documents").exists())
        // The folders are gone, so it can't be undone
        assertFalse(sees("Undo"))
    }

    @Test
    fun searchInTexts() = with(hands) {
        waitForText("Documents")
        press("Search")
        type("Search", "mat")
        waitForText("Nothing found")
        press("Filter")
        tap("Also inside texts")
        waitForText("the key is under the mat.")
        picture("search-texts")
        tap("letter.txt")
        waitForText("Dear Anna", part = true)
        waitForText("1 of 1")
        picture("search-text-open")
    }

    @Test
    fun whatComesLaterIsNotHiddenAbove() = with(hands) {
        for (i in 10..30) File(main, "Album $i").mkdirs()
        rule.runOnUiThread { app.lookAgain() }
        waitForText("Album 15")
        rule.runOnUiThread { app.settings.system = true }
        waitForText("System")
        rule.onNode(hasText("System")).assertIsDisplayed()
        rule.runOnUiThread { app.settings.system = false }
        Unit
    }

    @Test
    fun notificationQuestion() = with(hands) {
        waitForText("Documents")
        rule.runOnUiThread { app.askAboutNotification() }
        waitForText("Show how far long work is?")
        picture("notification")
        tap("Not now")
        waitUntilGone("Show how far long work is?")
        rule.runOnUiThread { app.askAboutNotification() }
        rule.waitForIdle()
        assertFalse(sees("Show how far long work is?"))
    }

    @Test
    fun searchAndDetails() = with(hands) {
        waitForText("Documents")
        press("Search")
        type("Search", "lett")
        waitForText("letter.txt")
        picture("search")
        select("letter.txt")
        menu("Details")
        waitForText("Checksums")
        tap("Work out checksums")
        waitForText("SHA-256")
        waitForText("SHA-512")
        type("Compare with", "sha256:" + java.security.MessageDigest.getInstance("SHA-256").digest(File(main, "Documents/letter.txt").readBytes()).joinToString("") { "%02x".format(it) } + "  letter.txt")
        waitForText("The same as SHA-256")
        rule.onNode(hasText("The same as SHA-256")).performScrollTo()
        picture("details")
        type("Compare with", "sha256:" + "0".repeat(64), 0)
        waitForText("Not the same as SHA-256")
        type("Compare with", "0".repeat(20), 0)
        waitForText("There is no whole checksum in this text")
        back()
        waitForLabel("1 selected")
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h740dp-xhdpi", application = TestApp::class)
class ToolScreenTest : Screens() {
    @Test
    fun checksumFiles() = with(hands) {
        select("Documents")
        menu("Make checksum file")
        waitForText("Documents/SHA256SUMS is ready, with 2 files")
        val list = File(main, "Documents/SHA256SUMS")
        assertTrue(list.readText().endsWith("  list.md\n"))
        tap("Documents")
        tap("SHA256SUMS")
        waitForText("2 files are good")
        picture("sums-good")
        back()
        File(main, "Documents/letter.txt").appendText("!")
        list.appendText("0".repeat(64) + "  far/away.txt\nhello\n")
        tap("SHA256SUMS")
        waitForText("1 file is not what the list says")
        waitForText("1 file is good")
        waitForText("1 file of the list is not in this folder")
        waitForText("1 line of the list was not understood")
        waitForText("Different")
        waitForText("Not here")
        picture("sums")
        // There is nothing to see of a file that is not here
        tap("away.txt")
        assertFalse(sees("Checksums"))
        tap("letter.txt")
        waitForText("Checksums")
        back()
        menu("Open as text")
        waitForText("hello", part = true)
        back()
        back()
        // A name like that, and no checksums in it
        main.with("Documents/checksums.txt", "Buy milk")
        rule.runOnUiThread { app.lookAgain() }
        tap("checksums.txt")
        waitForText("There are no checksums for files in it")
        tap("Open as text")
        waitForText("Buy milk", part = true)
    }

    @Test
    fun checksumFileUndone() = with(hands) {
        tap("Documents")
        select("letter.txt")
        press("Menu")
        waitForText("Make checksum file")
        picture("sums-menu")
        tap("Make checksum file")
        waitForText("letter.txt.sha256 is ready, with 1 file")
        assertTrue(File(main, "Documents/letter.txt.sha256").exists())
        tap("Undo")
        waitFor("the list is gone") { !File(main, "Documents/letter.txt.sha256").exists() }
    }

    @Test
    fun manyNames() = with(hands) {
        tap("Documents")
        select("letter.txt")
        select("list.md")
        waitForLabel("2 selected")
        menu("Rename")
        type("Word", "Paper")
        waitForText("Paper 2.md")
        picture("names")
        press("Rename")
        waitForText("2 renamed")
        assertEquals(setOf("Paper 1.txt", "Paper 2.md"), File(main, "Documents").list()!!.toSet())
        tap("Undo")
        waitForText("letter.txt")
    }

    @Test
    fun lockedFolder() = with(hands) {
        menu("Settings")
        picture("settings")
        reach("Locked folder")
        waitForText("Create locked folder")
        type("Password", "short")
        type("Password again", "short")
        tap("Create locked folder")
        waitForText("At least 8 characters")
        type("Password", "correct horse", 0)
        type("Password again", "correct horse", 1)
        picture("locked-new")
        tap("Create locked folder")
        waitForText("Nothing locked away")
        press("Back")
        press("Back")
        rule.runOnUiThread { app.settings.stars = setOf("Documents/letter.txt", "notes.txt", "Music").mapTo(HashSet()) { File(main, it).path } }
        select("notes.txt")
        select("Documents")
        menu("Lock away")
        tap("Lock away")
        waitForText("3 locked away")
        assertFalse(File(main, "notes.txt").exists())
        assertEquals(setOf(File(main, "Music").path), app.settings.stars)
        tap("Locked folder")
        waitForText("notes.txt")
        waitForText("2 files")
        picture("locked")
        tap("Documents")
        waitForText("letter.txt")
        back()
        waitForText("notes.txt")
        // Nothing of it goes to another app, and it closes together with the folder
        tap("notes.txt")
        waitForText("one", part = true)
        rule.runOnUiThread { app.lock() }
        waitForText("Password")
        assertFalse(sees("one", part = true))
        type("Password", "correct horse")
        tap("Open")
        waitForText("notes.txt")
        select("Documents")
        press("Take out")
        tap("Take out here")
        waitForText("2 taken out")
        assertEquals("milk", File(main, "Documents/list.md").readText())
        waitUntilGone("Documents")
        menu("Lock now")
        waitForText("Password")
        picture("locked-closed")
        type("Password", "wrong one")
        tap("Open")
        waitForText("This password or key doesn’t fit")
    }

    @Test
    fun spaceAndDuplicates() = with(hands) {
        main.with("Download/one.bin", "x".repeat(50_000), age = 100_000)
        main.with("Documents/copy of one.bin", "x".repeat(50_000))
        main.with("Pictures/.thumbnails/.database_uuid", "same")
        main.with("Movies/.thumbnails/.database_uuid", "same")
        menu("Used space")
        waitForText("Documents")
        picture("space")
        tap("Large files")
        waitForText("one.bin")
        tap("Kinds")
        tap("Duplicates")
        waitForText("copy of one.bin")
        assertFalse(sees(".database_uuid"))
        menu("Select the newer ones")
        picture("duplicates")
        press("Delete 1 file")
        waitForText("No duplicates")
        assertTrue(File(main, "Download/one.bin").exists())
        waitFor("deleted") { !File(main, "Documents/copy of one.bin").exists() }
    }

    @Test
    fun twoFolders() = with(hands) {
        tap("Documents")
        menu("New tab")
        waitForText("Phone")
        tap("Download")
        waitForText("report.pdf")
        picture("two")
        tap("Documents")
        waitForText("letter.txt")
        select("letter.txt")
        menu("Copy to the other")
        waitFor("copied") { File(main, "Download/letter.txt").exists() }
        menu("Close tab")
    }

    @Test
    fun manyTabs() = with(hands) {
        main.with("Music/song.txt")
        rule.runOnUiThread { app.lookAgain() }
        tap("Documents")
        menu("New tab")
        tap("Download")
        waitForText("report.pdf")
        press("New tab")
        tap("Music")
        waitForText("song.txt")
        picture("tabs")
        press("Menu")
        picture("tabs-menu")
        tap("Select")
        tap("song.txt")
        menu("Copy to another tab")
        waitForText("Copy to which tab?")
        picture("which-tab")
        tap("Phone/Documents")
        waitFor("copied") { File(main, "Documents/song.txt").exists() }
        assertFalse(File(main, "Download/song.txt").exists())
        // The one that was used before comes back
        press("Close tab")
        waitForText("report.pdf")
        assertFalse(sees("Music"))
        // Each has its own first page, with "Recent"
        press("New tab")
        select("Music")
        menu("Open in new tab")
        waitForText("song.txt")
        back()
        waitForText("notes.txt")
        tap("Recent")
        waitForText("report.pdf")
        tap("Documents")
        waitForText("letter.txt")
        menu("Close other tabs")
        waitForText("3 tabs closed")
        assertFalse(sees("Download"))
        tap("Undo")
        waitForText("Download")
        waitForText("letter.txt")
        tap("Download")
        waitForText("report.pdf")
    }

    @Test
    @Config(qualifiers = "w740dp-h360dp-xhdpi")
    fun tabsOnTheSide() = with(hands) {
        main.with("Music/song.txt")
        rule.runOnUiThread { app.lookAgain() }
        tap("Documents")
        waitForText("letter.txt")
        press("Menu")
        tap("New tab")
        tap("Download")
        waitForText("report.pdf")
        assertTrue(sees("letter.txt"))
        press("New tab")
        tap("Music")
        waitForText("song.txt")
        assertTrue(sees("report.pdf"))
        assertFalse(sees("letter.txt"))
        picture("tabs-wide")
        // A tab that is not to be seen comes beside the one that was used last
        tap("Documents")
        waitForText("letter.txt")
        assertTrue(sees("song.txt"))
        assertFalse(sees("report.pdf"))
    }

    @Test
    fun newTabFromSearch() = with(hands) {
        main.with("Documents/deep/letters/x.txt")
        rule.runOnUiThread { app.lookAgain() }
        press("Search")
        type("Search", "lette")
        select("letters")
        menu("Open in new tab")
        // The folder, not what was searched for
        waitForText("x.txt")
        press("Close tab")
        waitForText("Documents")
        // With "Recent" in the other tab there is no other folder
        tap("Recent")
        menu("New tab")
        select("notes.txt")
        press("Menu")
        waitForText("Compress")
        assertFalse(sees("Copy to the other"))
    }

    // A folder that is open in another tab gets a new name
    @Test
    fun tabFollows() = with(hands) {
        tap("Documents")
        waitForText("letter.txt")
        menu("New tab")
        menu("Select")
        // The first one is the tab
        tap("Documents", 1)
        menu("Rename")
        type("Name", "Papers", 0)
        tap("Rename")
        waitForText("Renamed")
        // The tab and the folder
        waitFor("both") { rule.onAllNodes(hasText("Papers") and hasClickAction()).fetchSemanticsNodes().size == 2 }
        tap("Papers")
        waitForText("letter.txt")
    }

    @Test
    fun changeZip() = with(hands) {
        fun inside() = java.util.zip.ZipFile(File(main, "photos.zip")).use { zip -> zip.entries().asSequence().associate { it.name to zip.getInputStream(it).readBytes().decodeToString() } }
        val old = File(main, "photos.zip").readBytes()
        tap("photos.zip")
        select("readme.txt")
        menu("Rename")
        type("Name", "hello", 0)
        tap("Rename")
        waitForText("hello.txt")
        assertEquals(mapOf("Lapland/one.txt" to "1", "hello.txt" to "hello"), inside())
        press("New")
        picture("zip-new")
        tap("Add files")
        tap("notes.txt")
        waitForText("Add 1")
        picture("zip-add")
        tap("Add 1")
        waitForText("1 added to photos.zip")
        waitForText("notes.txt")
        assertEquals("one\ntwo\n", inside()["notes.txt"])
        tap("Lapland")
        waitForText("one.txt")
        press("New")
        tap("New folder")
        type("Name", "Maps")
        tap("Create")
        waitForText("Maps")
        assertTrue("Lapland/Maps/" in inside())
        back()
        select("hello.txt")
        picture("zip-selected")
        press("Delete")
        waitForText("1 deleted from photos.zip")
        waitUntilGone("hello.txt")
        picture("zip-deleted")
        assertFalse("hello.txt" in inside())
        tap("Undo")
        waitForText("hello.txt")
        assertEquals("hello", inside()["hello.txt"])
        // The first one too
        assertTrue(app.bin.list().any { File(it.item.path).readBytes().contentEquals(old) })
        assertEquals(emptyList<String>(), main.list()!!.filter { it.startsWith(".files-part") || it.startsWith("waiting") })
    }

    @Test
    fun copyIntoZip() = with(hands) {
        tap("photos.zip")
        waitForText("Lapland")
        menu("New tab")
        select("notes.txt")
        menu("Copy to the other")
        waitForText("1 added to photos.zip")
        tap("photos.zip")
        waitForText("notes.txt")
        assertTrue(File(main, "notes.txt").exists())
    }

    @Test
    fun compareFolders() = with(hands) {
        main.with("Download/letter.txt", "Dear Bert")
        main.with("Documents/trip/one.txt")
        tap("Documents")
        menu("New tab")
        tap("Download")
        waitForText("report.pdf")
        press("Menu")
        tap("Compare folders")
        waitForText("letter.txt")
        picture("compare-different")
        tap("Only in Download 1")
        waitForText("report.pdf")
        rule.onNode(hasText("Only in Documents 2")).performScrollTo()
        tap("Only in Documents 2")
        waitForText("list.md")
        picture("compare")
        select("trip")
        press("Copy to the other")
        waitFor("copied") { File(main, "Download/trip/one.txt").exists() }
        waitForText("Only in Documents 1")
    }

    @Test
    fun backup() = with(hands) {
        File(main, "Keep").mkdirs()
        main.with("Keep/letter.txt", "Dear", age = 10 * 86_400_000L)
        main.with("Keep/only here.txt")
        rule.runOnUiThread { app.lookAgain() }
        menu("Backup")
        waitForText("No backups yet")
        tap("New backup")
        waitForText("Back up which folder")
        tap("Documents")
        tap("Back up this folder")
        waitForText("Back up to")
        tap("Keep")
        tap("Back up here")
        waitForText("Any computer can open them.", part = true)
        picture("new-backup")
        tap("Encrypted")
        type("Password", "correct horse")
        type("Password again", "correct horse")
        tap("Continue")
        waitForText("An encrypted backup needs an empty folder. Go back and make a new one.")
        tap("Normal")
        tap("Continue")
        waitForText("1 new, 1 changed. Nothing is deleted there.")
        picture("backup")
        tap("Back up")
        waitForText("Everything is backed up")
        assertEquals("milk", File(main, "Keep/list.md").readText())
        assertTrue(File(main, "Keep/letter.txt").readText().startsWith("Dear Anna"))
        assertTrue(File(main, "Keep/only here.txt").exists())
        back()
        waitForText("Up to date on", part = true)
        picture("backups")
        tap("Documents to Keep")
        waitForText("Everything is backed up")
        menu("Forget this backup")
        waitForText("No backups yet")
    }

    @Test
    fun backupIsChecked() = with(hands) {
        val old = System.currentTimeMillis() / 1000 * 1000 - 40 * 86_400_000L
        for (folder in listOf("Documents", "Keep")) for ((name, text) in listOf("letter.txt" to "Dear Anna", "list.md" to "milk")) main.with("$folder/$name", text).setLastModified(old)
        main.with("Keep/lost/photo.txt", "photo").setLastModified(old)
        fun where(name: String) = files.app.data.Where("phone", File(main, name).path)
        rule.runOnUiThread {
            app.settings.saveBackup(files.app.data.BackupPair(where("Documents"), where("Keep"), old, true))
            app.lookAgain()
        }
        // On the first page, until somebody looks
        waitForText("Last backup 40 days ago")
        picture("reminder")
        tap("Documents to Keep")
        waitForText("Everything is backed up")
        menu("Check for damage")
        waitForText("3 files are remembered. The next check shows if one was damaged.")
        waitForText("Checked for damage on", part = true)
        File(main, "Keep/letter.txt").run {
            writeText("Dear Anne")
            setLastModified(old)
        }
        menu("Check for damage")
        waitForText("Show")
        tap("Show")
        waitForText("Damaged")
        picture("damaged")
        tap("Copy again")
        waitFor("repaired") { File(main, "Keep/letter.txt").readText() == "Dear Anna" }
        assertFalse(sees("Show"))
        menu("Bring back")
        waitForText("lost")
        picture("bring-back")
        tap("Bring back all")
        waitFor("back") { File(main, "Documents/lost/photo.txt").exists() }
        waitForText("Nothing is missing here")
        press("Back")
        press("Back")
        waitUntilGone("Last backup 40 days ago")
        assertFalse(sees("Documents to Keep"))
    }

    // A drive that is not there is no reason to say that all is well
    @Test
    fun reminderStaysWithoutTheDrive() = with(hands) {
        main.with("Keep/letter.txt")
        fun where(name: String) = files.app.data.Where("phone", File(main, name).path)
        rule.runOnUiThread {
            app.settings.saveBackup(files.app.data.BackupPair(where("Documents"), where("Keep"), System.currentTimeMillis() - 40 * 86_400_000L, true))
            app.lookAgain()
        }
        tap("Documents to Keep")
        waitForText("Back up", part = true)
        val pair = app.settings.backups.single()
        File(main, "Keep").run {
            deleteRecursively()
            writeText("not a folder")
        }
        rule.runOnUiThread { app.changed() }
        waitForText("Try again")
        assertEquals(pair, app.settings.backups.single())
    }

    // The folder is gone, or this is another phone
    @Test
    fun wholeFolderComesBack() = with(hands) {
        main.with("Keep/trip/one.txt", "1")
        main.with("Keep/two.txt", "2")
        fun where(name: String) = files.app.data.Where("phone", File(main, name).path)
        rule.runOnUiThread {
            app.settings.saveBackup(files.app.data.BackupPair(where("Gone"), where("Keep"), System.currentTimeMillis(), true))
            app.lookAgain()
        }
        menu("Backup")
        waitForText("The folder is gone. Tap to bring it back.")
        tap("Gone to Keep")
        waitForText("trip")
        tap("Bring back all")
        waitFor("back") { File(main, "Gone/trip/one.txt").exists() && File(main, "Gone/two.txt").exists() }
        press("Back")
        press("New")
        tap("Bring back")
        tap("Keep")
        tap("Use this backup")
        tap("Documents")
        tap("Bring back here")
        waitForText("two.txt")
        select("two.txt")
        tap("Bring back chosen")
        waitFor("one") { File(main, "Documents/two.txt").exists() }
        waitForText("trip")
        assertFalse(File(main, "Documents/trip").exists())
    }

    // The password in between must not make it forget what was selected
    @Test
    fun lockAwayWhileItIsClosed() = with(hands) {
        app.locked.make("correct horse")
        rule.runOnUiThread { app.lock() }
        select("notes.txt")
        menu("Lock away")
        type("Password", "correct horse")
        tap("Open")
        waitForText("Lock away 1 thing?")
        picture("lock-after-password")
        // It locks while the question is on the screen
        rule.runOnUiThread { app.lock() }
        tap("Lock away")
        type("Password", "correct horse")
        tap("Open")
        waitForText("Lock away 1 thing?")
        tap("Lock away")
        waitForText("1 locked away")
        assertFalse(File(main, "notes.txt").exists())
        assertTrue(sees("Documents"))
    }

    // It locks at once, also while files wait to go in. They still get there, and then the key is gone.
    @Test
    fun locksWhileFilesGoIn() = with(hands) {
        app.locked.make("correct horse")
        val other = kotlinx.coroutines.CompletableDeferred<Unit>()
        rule.runOnUiThread { app.jobs.start(R.string.locking, { other.await() }) { } }
        select("notes.txt")
        menu("Lock away")
        tap("Lock away")
        rule.runOnUiThread { app.lock() }
        assertFalse(app.locked.isOpen)
        assertTrue(File(main, "notes.txt").exists())
        other.complete(Unit)
        waitForText("1 locked away")
        assertFalse(File(main, "notes.txt").exists())
        assertFalse(app.locked.isOpen)
        assertTrue(app.locked.files.isEmpty())
        try {
            app.locked.changePassword("another horse")
            org.junit.Assert.fail("The key is still there")
        } catch (e: java.io.IOException) {
            assertEquals("The locked folder is closed", app.getString((e as files.app.data.Trouble).text))
        }
        app.locked.open("correct horse")
        assertEquals(listOf("notes.txt"), app.locked.files.map { it.name })
    }

    @Test
    fun writeInTheLockedFolder() = with(hands) {
        app.locked.make("correct horse")
        rule.runOnUiThread { app.changed() }
        tap("Locked folder")
        press("New text")
        type("Name", "Codes", 0)
        tap("Create")
        waitForText("Codes.txt")
        waitFor("a field") { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasSetTextAction()).performTextReplacement("bicycle 4711")
        waitForLabel("Save")
        picture("locked-text")
        // Left without saving: it saves by itself, and then the folder locks at once
        rule.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        fun text() = files.app.data.LockedPlace(app.locked).let { place -> place.list("").single().let { one -> place.read(one.path).use { it.readBytes().decodeToString() } } }
        waitFor("locked") {
            // It looks again a second after the text is saved, and the clock of the test stands still
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
            !app.locked.isOpen
        }
        rule.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        waitForText("Password")
        assertFalse(sees("Codes.txt"))
        type("Password", "correct horse")
        tap("Open")
        tap("Codes.txt")
        waitForText("bicycle 4711")
        waitFor("the field again") { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasSetTextAction()).performTextReplacement("bicycle 4712")
        press("Save")
        waitFor("saved again") { text() == "bicycle 4712" }
        press("Back")
        waitForText("Codes.txt")
        assertEquals(12L, app.locked.files.single().size)
        assertFalse(main.walkTopDown().any { it.isFile && "bicycle" in it.readText(Charsets.ISO_8859_1) })
        // Turning the phone is not leaving
        rule.activityRule.scenario.recreate()
        rule.waitForIdle()
        assertTrue(app.locked.isOpen)
    }

    @Test
    fun lastChanges() = with(hands) {
        tap("Documents")
        select("letter.txt")
        press("Move")
        tap("Phone")
        tap("Download")
        tap("Move here")
        waitFor("moved") { File(main, "Download/letter.txt").exists() }
        press("Back")
        select("notes.txt")
        press("Delete")
        waitForText("1 moved to the bin")
        tap("Undo")
        waitFor("undone") { File(main, "notes.txt").exists() }
        menu("Last changes")
        waitForText("letter.txt")
        waitForText("Moved to the bin, then undone")
        picture("changes")
        tap("letter.txt")
        waitForText("From Phone/Documents")
        picture("change")
        tap("Open the folder")
        waitForText("report.pdf")
        assertTrue(sees("letter.txt"))
        // Locked away, so its name goes from the list too
        app.locked.make("correct horse")
        select("letter.txt")
        menu("Lock away")
        tap("Lock away")
        waitForText("1 locked away")
        waitFor("forgotten") { app.changes.all.none { change -> change.things.any { it.name == "letter.txt" } } }
        press("Back")
        menu("Last changes")
        waitForText("notes.txt")
        menu("Clear the list")
        waitForText("No changes yet")
        menu("Write down changes  •")
        waitForText("Changes are not written down")
    }

    @Test
    fun whatGrew() = with(hands) {
        main.with("Movies/film.mp4", "x".repeat(3_000_000))
        val sizes = mapOf(main.path to 1_000L)
        app.space.look(sizes, System.currentTimeMillis() - 30 * 86_400_000L)
        menu("Used space")
        rule.onNode(hasText("Grown")).performScrollTo()
        tap("Grown")
        waitForText("+3.0 MB")
        picture("grown")
        tap("Movies")
        waitForText("film.mp4")
    }

    // A copy of an encrypted backup, with its keys
    @Test
    fun normalBackupStaysNormal() = with(hands) {
        File(main, "Keep").mkdirs()
        app.seals.make(app.phone, File(main, "Keep").path, "correct horse")
        fun where(name: String) = files.app.data.Where("phone", File(main, name).path)
        rule.runOnUiThread {
            app.settings.saveBackup(files.app.data.BackupPair(where("Documents"), where("Keep"), System.currentTimeMillis(), true))
            app.lookAgain()
        }
        menu("Backup")
        tap("Documents to Keep")
        waitForText("2 new, 0 changed. Nothing is deleted there.")
        assertFalse(sees("Encrypted. The names can be read."))
        tap("Back up")
        waitForText("Everything is backed up")
        assertEquals("milk", File(main, "Keep/list.md").readText())
    }

    @Test
    fun encryptedBackup() = with(hands) {
        File(main, "Safe").mkdirs()
        rule.runOnUiThread { app.lookAgain() }
        menu("Backup")
        tap("New backup")
        tap("Documents")
        tap("Back up this folder")
        tap("Safe")
        tap("Back up here")
        tap("Encrypted")
        type("Password", "correct horse")
        type("Password again", "correct hose")
        tap("Continue")
        waitForText("The two passwords are not the same")
        picture("new-backup-encrypted")
        type("Password again", "correct horse", 1)
        tap("Continue")
        waitForText("Encrypted. The names can be read.")
        tap("Back up")
        waitForText("Everything is backed up")
        assertTrue(File(main, "Safe/list.md.age").exists())
        assertFalse(File(main, "Safe/list.md").exists())
        picture("encrypted-backup")
        menu("New password")
        type("New password", "battery staple")
        type("Password again", "battery staple")
        picture("encrypted-backup-password")
        tap("Change")
        waitForText("Password changed")
        menu("Check for damage")
        waitForText("remembered", part = true)
        back()
        // This phone knows it, so it asks for nothing
        tap("Documents to Safe")
        waitForText("Everything is backed up")
        back()
        // As on another phone
        File(app.filesDir, "seals").deleteRecursively()
        tap("Documents to Safe")
        waitForText("This phone doesn’t know this backup yet. Type its password.")
        type("Password", "correct horse")
        tap("Open")
        waitForText("This password or key doesn’t fit")
        picture("encrypted-backup-open")
        type("Password", "battery staple", 0)
        tap("Open")
        waitForText("Everything is backed up")
        File(main, "Documents/list.md").delete()
        menu("Bring back")
        waitForText("list.md")
        tap("Bring back all")
        waitFor("back") { File(main, "Documents/list.md").exists() }
        assertEquals("milk", File(main, "Documents/list.md").readText())
    }

    @Test
    fun tablesAndWords() = with(hands) {
        main.with("Documents/costs.csv", "What;Price\nFerry;12,50\nBread;3,20\n")
        paper(File(main, "Documents/trip.docx"), LETTER)
        tap("Documents")
        tap("costs.csv")
        waitForText("12,50")
        assertTrue(sees("Ferry"))
        picture("table")
        menu("Formatted  •")
        waitForText("Ferry;12,50", part = true)
        menu("Formatted")
        press("Back")
        select("trip.docx")
        menu("Open in Files")
        waitForText("Our trip")
        waitForText("Harbor\nIsland")
        assertTrue(sees("We leave on Friday    early & dry"))
        picture("words")
        press("Back")
        press("Cancel")
        ZipTools.make(File(main, "Documents/costs.xlsx"), *COSTS)
        rule.runOnUiThread { app.lookAgain() }
        select("costs.xlsx")
        menu("Open in Files")
        waitForText("14 Jul 2026")
        assertTrue(sees("Only the values. An office app shows it as it was made."))
        picture("sheets")
    }

    @Test
    fun searchInPdf() = with(hands) {
        main.with("Documents/Contract.pdf", "%PDF 12\nContract")
        tap("Documents")
        tap("Contract.pdf")
        waitForLabel("Page 1 of 12")
        press("Search")
        type("Search", "contract")
        waitForText("1 of 13")
        picture("pdf-search")
        press("Next")
        press("Next")
        waitForText("3 of 13")
        waitForLabel("Page 2 of 12")
        type("contract", "nothing", 0)
        waitForText("Nothing found")
        press("Close search")
        waitForText("Contract.pdf")
    }

    @Test
    fun sortingOfOneFolder() = with(hands) {
        main.with("Documents/a.txt", "a", age = 5 * 86_400_000L)
        tap("Documents")
        waitForText("a.txt")
        menu("Sort by")
        waitForText("Only this folder")
        tap("Only this folder")
        tap("Newest first")
        picture("sort")
        tap("Close")
        assertEquals(files.app.data.Sort.NAME, app.settings.sorting)
        assertEquals(files.app.data.Sort.NEWEST, app.settings.sortingOf("phone:" + File(main, "Documents").path))
    }

    @Test
    fun cleanUp() = with(hands) {
        main.with("Download/old.pdf", age = 100 * 86_400_000L)
        File(main, "Trip/deep").mkdirs()
        for (name in listOf("Trip/deep", "Trip")) File(main, name).setLastModified(System.currentTimeMillis() - 5 * 86_400_000L)
        menu("Used space")
        waitForText("Clean up")
        rule.onNode(hasText("Clean up")).performScrollTo()
        tap("Clean up")
        waitForText("old.pdf")
        picture("clean-up")
        tap("Empty folders")
        waitForText("Trip")
        select("Trip")
        press("Delete")
        waitFor("gone") { !File(main, "Trip").exists() }
        waitForText("Nothing found")
        tap("Undo")
        waitForText("Trip")
    }

    @Test
    fun shortcutsOfTheIcon() = with(hands) {
        fun open(page: String) = rule.runOnUiThread { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(rule.activity, Intent().putExtra(EXTRA_PAGE, page)) }
        tap("Documents")
        waitForText("letter.txt")
        open(PAGE_RECENT)
        waitForText("report.pdf")
        open(PAGE_SEARCH)
        waitForLabel("Search")
        type("Search", "list")
        waitForText("list.md")
        open(PAGE_LOCKED)
        waitForText("Create locked folder")
        val names = app.getSystemService(android.content.pm.ShortcutManager::class.java).dynamicShortcuts.map { it.shortLabel.toString() }
        assertEquals(setOf("Search", "Recent", "Locked folder"), names.toSet())
    }

    @Test
    fun pdf() = with(hands) {
        main.with("Documents/Contract.pdf", "%PDF 12\nContract")
        main.with("Documents/broken.pdf", "nothing")
        tap("Documents")
        tap("Contract.pdf")
        waitForLabel("Page 1 of 12")
        waitForText("1 of 12")
        picture("pdf")
        menu("Text of this page")
        waitForText("Contract\nWords of the first page")
        picture("pdf-text")
        tap("Copy all")
        assertEquals("Contract\nWords of the first page", app.getSystemService(android.content.ClipboardManager::class.java).primaryClip!!.getItemAt(0).text)
        back()
        waitForLabel("Page 1 of 12")
        press("Menu")
        waitForText("Print")
        picture("pdf-menu")
        tap("Go to page")
        type("Page, 1 to 12", "13")
        waitForText("There is no such page")
        type("Page, 1 to 12", "7", 0)
        tap("Go")
        waitForLabel("Page 7 of 12")
        rule.onNode(hasContentDescription("Page 7 of 12")).performTouchInput { doubleClick(center) }
        rule.waitForIdle()
        picture("pdf-large")
        rule.onNode(hasContentDescription("Page 7 of 12")).performTouchInput { doubleClick(center) }
        waitForLabel("Page 7 of 12")
        val file = "phone:" + File(main, "Documents/Contract.pdf").path
        waitFor("kept") { app.settings.pageOf(file) == 6 }
        back()
        tap("Contract.pdf")
        waitForLabel("Page 7 of 12")
        back()
        tap("broken.pdf")
        waitForText("This file can’t be shown. It may be broken.")
    }

    @Test
    fun favorites(): Unit = with(hands) {
        for (name in listOf("Trips/plan.txt", "Trips/list.txt", "Trips/Lapland/map.txt", "Trips/other.txt")) main.with(name)
        app.settings.stars = setOf("/storage/GONE-CARD/Films")
        rule.runOnUiThread { app.lookAgain() }
        fun stars() = rule.onAllNodes(hasContentDescription("Favorite")).fetchSemanticsNodes().size
        tap("Trips")
        select("plan.txt")
        tap("Lapland")
        tap("list.txt")
        waitForLabel("3 selected")
        menu("Favorite")
        waitFor("three stars") { stars() == 3 }
        picture("favorite-stars")
        // One of them has a new name, and stays one
        select("list.txt")
        menu("Rename")
        type("Name", "shopping", 0)
        tap("Rename")
        waitForText("shopping.txt")
        waitFor("still three") { stars() == 3 }
        assertTrue(File(main, "Trips/shopping.txt").path in app.settings.stars)
        back()
        press("Favorites")
        waitForText("shopping.txt")
        waitForText("Not connected")
        assertTrue(sees("Lapland") && sees("plan.txt") && !sees("other.txt"))
        picture("favorites")
        // Not a favorite any more, right here
        select("plan.txt")
        menu("Favorite  •")
        waitUntilGone("plan.txt")
        waitForText("Removed from favorites")
        tap("Undo")
        waitForText("plan.txt")
        // The card will never come back
        tap("Films")
        picture("favorite-away")
        tap("Remove")
        waitUntilGone("Films")
        // From here into the folder, and back
        tap("Lapland")
        waitForText("map.txt")
        back()
        waitForText("shopping.txt")
        // Deleted, and back again
        select("shopping.txt")
        press("Delete")
        waitUntilGone("shopping.txt")
        tap("Undo")
        waitForText("shopping.txt")
        rule.runOnUiThread { app.settings.stars = emptySet() }
        waitForText("No favorites")
        tap("Folders")
        waitFor("no tab") { rule.onAllNodes(hasContentDescription("Favorites")).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun favoritesThatCanNotBeRead(): Unit = with(hands) {
        main.with("good.txt")
        main.with("Notes")
        rule.runOnUiThread {
            app.settings.stars = setOf("good.txt", "Notes/a.txt", "x".repeat(400)).mapTo(HashSet()) { main.path + "/" + it }
            app.lookAgain()
        }
        press("Favorites")
        waitForText("good.txt")
        // Gone for good, so nothing of it stays
        select("good.txt")
        press("Delete")
        waitUntilGone("good.txt")
        assertTrue(main.path + "/good.txt" in app.settings.stars)
        val thing = app.bin.list().single { it.from == main.path + "/good.txt" }
        app.bin.deleteForGood(thing)
        assertFalse(File(thing.from).exists())
        // The test can only ask for the app on its own thread
        val files = app
        files.scope.launch(kotlinx.coroutines.Dispatchers.IO) { files.forgetFavorites(listOf(thing)) }
        waitFor("forgotten") { main.path + "/good.txt" !in app.settings.stars }
    }

    // A finger is never quite still, and nothing may jump away under it
    @Test
    fun longPressChoosesOne(): Unit = with(hands) {
        for (i in 10..29) main.with("$i.txt")
        rule.runOnUiThread { app.lookAgain() }
        waitForText("12.txt")
        fun row(name: String) = rule.onNode(hasText(name) and hasClickAction())
        val before = row("12.txt").fetchSemanticsNode().boundsInRoot.top
        val start = row("12.txt").fetchSemanticsNode().boundsInRoot.center
        // Of the screen, not of the list: a list that jumps would be noticed
        val screen = rule.onRoot()
        screen.performTouchInput {
            down(start)
            advanceEventTime(1_000)
            moveBy(androidx.compose.ui.geometry.Offset(3f, 3f))
        }
        waitForLabel("1 selected")
        screen.performTouchInput {
            moveBy(androidx.compose.ui.geometry.Offset(0f, 8.dp.toPx()))
            moveBy(androidx.compose.ui.geometry.Offset(0f, 8.dp.toPx()))
        }
        rule.waitForIdle()
        waitForLabel("1 selected")
        assertEquals(before, row("12.txt").fetchSemanticsNode().boundsInRoot.top, 1f)
        picture("one-chosen")
        // Now it is meant
        screen.performTouchInput { moveBy(androidx.compose.ui.geometry.Offset(0f, 90.dp.toPx())) }
        waitForLabel("3 selected")
        screen.performTouchInput { up() }
        rule.waitForIdle()
        waitForLabel("3 selected")
    }

    @Test
    fun openInFiles() = with(hands) {
        for ((name, color) in listOf("a.png" to 0xFF336699, "b.png" to 0xFF996633)) paint(File(main, "Mixed/$name"), 400, 300, color.toInt())
        for (name in listOf("film.mp4", "one.mp3", "two.mp3", "plan.zip")) main.with("Mixed/$name")
        paper(File(main, "Mixed/letter.docx"), LETTER)
        TestPlayer.closed.clear()
        rule.runOnUiThread { app.lookAgain() }
        tap("Mixed")
        // Pictures with a tap. The other one of the folder is beside it.
        tap("b.png")
        waitForLabel("b.png")
        waitForText("2 of 2")
        back()
        select("one.mp3")
        press("Menu")
        waitForText("Open in Files")
        picture("open-in-files-menu")
        tap("Open in Files")
        waitForLabel("Pause")
        waitForText("1 of 2")
        back()
        assertEquals(listOf("one.mp3"), TestPlayer.closed)
        press("Cancel")
        tap("film.mp4")
        waitForLabel("Pause")
        back()
        select("letter.docx")
        menu("Open in Files")
        waitForText("Our trip")
        back()
        press("Cancel")
        // Opens here anyway
        select("plan.zip")
        press("Menu")
        waitForText("Open with")
        assertFalse(sees("Open in Files"))
    }

    @Test
    fun settingsInSections() = with(hands) {
        menu("Settings")
        for (title in listOf("Looks", "Folders", "Copying", "Privacy", "Backups", "Closed folders", "About")) waitForText(title)
        reach("Last changes")
        assertFalse(app.settings.writesDown)
        picture("settings-middle")
        reach("Licences")
        waitForText("Close")
        tap("Close")
        picture("settings-end")
    }

    @Test
    fun deleteWhileLooking() = with(hands) {
        for (name in listOf("a.png", "b.png", "c.png")) paint(File(main, "Trip/$name"), 400, 300, 0xFF336699.toInt())
        rule.runOnUiThread { app.lookAgain() }
        tap("Trip")
        tap("b.png")
        waitForText("2 of 3")
        press("Favorite")
        waitFor("a favorite") { app.settings.stars == setOf(File(main, "Trip/b.png").path) }
        picture("picture-buttons")
        press("Details")
        waitForText("400 × 300", part = true)
        back()
        waitForText("2 of 3")
        press("Delete")
        // The next one is there
        waitForText("2 of 2")
        waitForLabel("c.png")
        assertFalse(File(main, "Trip/b.png").exists())
        tap("Undo")
        waitForText("2 of 3")
        waitForLabel("b.png")
        assertTrue(File(main, "Trip/b.png").exists())
        press("Delete")
        waitForText("2 of 2")
        press("Delete")
        // Only one is left, and has no number
        waitUntilGone("2 of 2")
        waitForLabel("a.png")
        press("Delete")
        // Nothing left to look at
        waitUntilLabelGone("Details")
    }

    @Test
    fun deleteLockedWhileLooking() = with(hands) {
        app.locked.make("correct horse")
        for (name in listOf("a.png", "b.png")) paint(File(main, "Secret/$name"), 60, 40, 0xFFCC2222.toInt())
        runBlocking { for (name in listOf("a.png", "b.png")) app.locked.add(app.phone.item(File(main, "Secret/$name").path)!!) }
        app.locked.refresh()
        rule.runOnUiThread { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(rule.activity, Intent().putExtra(EXTRA_PAGE, PAGE_LOCKED)) }
        tap("a.png")
        waitForText("1 of 2")
        menu("Delete")
        waitForText("This can’t be undone.")
        // Not without a word
        assertEquals(2, app.locked.files.size)
        tap("Delete")
        waitFor("deleted") { app.locked.files.map { it.name } == listOf("b.png") }
        waitUntilGone("1 of 2")
        waitForText("b.png")
        // The question goes with the folder
        menu("Delete")
        waitForText("This can’t be undone.")
        rule.runOnUiThread { app.lock() }
        waitUntilGone("This can’t be undone.")
        waitForText("Password")
    }

    @Test
    fun filmGoesOn() = with(hands) {
        for (name in listOf("a.mp4", "b.mp4", "broken.mp4")) main.with("Films/$name")
        rule.runOnUiThread { app.lookAgain() }
        tap("Films")
        tap("a.mp4")
        press("Pause")
        rule.runOnUiThread { TestPlayer.last.goTo(70_000) }
        rule.onRoot().performTouchInput { doubleClick(Offset(width * 0.8f, height * 0.5f)) }
        waitForText("+10 s")
        assertEquals(80_000, TestPlayer.last.at)
        picture("film-jump")
        rule.onRoot().performTouchInput { doubleClick(Offset(width * 0.2f, height * 0.5f)) }
        waitFor("back") { TestPlayer.last.at == 70_000 }
        back()
        assertEquals(70_000, app.settings.timeOf("phone:" + File(main, "Films/a.mp4").path))
        tap("a.mp4")
        waitForText("Goes on at 1:10")
        assertEquals(70_000, TestPlayer.last.at)
        press("Turn sideways")
        waitForLabel("Turn back")
        assertEquals(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, rule.activity.requestedOrientation)
        // The next one stays like this, and the way back is free again
        press("Next")
        waitForText("2 of 3")
        waitForLabel("Turn back")
        menu("Delete")
        // The next one can't be played, and keeps the way back too
        waitForText("Android can’t play this file")
        waitForLabel("Turn back")
        assertFalse(File(main, "Films/b.mp4").exists())
        back()
        assertEquals(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, rule.activity.requestedOrientation)
        tap("a.mp4")
        waitForText("Goes on at 1:10")
        rule.runOnUiThread { TestPlayer.last.goTo(TestPlayer.last.length) }
        back()
        // Seen to the end: from the beginning again
        assertEquals(0, app.settings.timeOf("phone:" + File(main, "Films/a.mp4").path))
    }

    @Test
    fun movingPicture() = with(hands) {
        // A real one, as the one that stands still is read by the real thing: one dot
        File(main, "Fun").mkdirs()
        File(main, "Fun/cat.gif").writeBytes(android.util.Base64.decode("R0lGODdhAQABAIAAAMwiIv///ywAAAAAAQABAAACAkQBADs=", 0))
        TestDrawer.shown = 0
        rule.runOnUiThread { app.lookAgain() }
        tap("Fun")
        tap("cat.gif")
        waitForLabel("cat.gif")
        waitFor("moving") { TestDrawer.shown == 5 }
        picture("moving")
    }

    @Test
    fun picturesInAnArchive() = with(hands) {
        for ((name, color) in listOf("a.png" to 0xFF336699, "b.png" to 0xFF996633)) paint(File(main, "made/$name"), 400, 300, color.toInt())
        java.util.zip.ZipOutputStream(File(main, "trip.zip").outputStream()).use { zip ->
            for (name in listOf("a.png", "b.png", "c.txt")) {
                zip.putNextEntry(java.util.zip.ZipEntry(name))
                if (name != "c.txt") zip.write(File(main, "made/$name").readBytes())
            }
        }
        rule.runOnUiThread { app.lookAgain() }
        tap("trip.zip")
        tap("a.png")
        waitForLabel("a.png")
        waitForText("1 of 2")
        picture("picture")
        rule.onNode(hasContentDescription("a.png")).performTouchInput { swipeLeft() }
        waitForText("2 of 2")
        waitForLabel("b.png")
        rule.onNode(hasContentDescription("b.png")).performTouchInput { click(center) }
        waitUntilGone("2 of 2")
        back()
        waitForText("c.txt")
        assertTrue(File(app.cacheDir, "drawn").list().isNullOrEmpty())
    }

    @Test
    fun markdown() = with(hands) {
        main.with("Documents/plan.md", "# Our plan\n\nBuy **milk** &amp; bread\n\n- [x] done\n- open\n\n| a | b |\n|---|---|\n| 1 | 2 |\n")
        tap("Documents")
        tap("plan.md")
        waitForText("Our plan")
        waitForText("Buy milk & bread")
        picture("markdown")
        menu("Formatted  •")
        waitForText("# Our plan", part = true)
        rule.onNode(hasSetTextAction()).performTextReplacement("# New plan")
        menu("Formatted")
        waitForText("New plan")
        press("Save")
        waitFor("saved") { File(main, "Documents/plan.md").readText() == "# New plan" }
    }

    @Test
    fun foldersStayOpen() = with(hands) {
        tap("Documents")
        waitForText("letter.txt")
        menu("New tab")
        tap("Download")
        waitForText("report.pdf")
        val two = listOf("Documents", "Download").map { File(main, it).path }
        assertEquals("", app.settings.open)
        rule.runOnUiThread {
            app.settings.reopen = true
            // In the app Compose does this itself. Here it is now and then lost between two tests.
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        }
        waitFor("kept") { files.app.data.openIn(app.settings.open)?.let { open -> open.active == 1 && open.folders.map { it.path } == two } == true }
        // As after Android ended the app
        rule.activityRule.scenario.recreate()
        waitForText("report.pdf")
        tap("Documents")
        waitForText("letter.txt")
        File(main, "Download").deleteRecursively()
        rule.activityRule.scenario.recreate()
        waitForText("letter.txt")
        assertFalse(sees("Download"))
    }

    // The app starts before the card is ready
    @Test
    fun folderOnACardIsNotForgotten() = with(hands) {
        val held = app
        val card = "/storage/1A2B-3C4D/Films"
        val data = File(main, "Android/data/org.example").path
        fun open() = files.app.data.openIn(held.settings.open)?.folders?.map { it.path }
        waitForText("Documents")
        rule.activityRule.scenario.close()
        held.settings.reopen = true
        held.settings.open = files.app.data.textOf(files.app.data.OpenFolders(listOf(card, data).map { files.app.data.Where("phone", it) }, 0))
        androidx.test.core.app.ActivityScenario.launch(MainActivity::class.java).use {
            waitForText("Download")
            rule.runOnUiThread { held.lookAgain() }
            rule.waitForIdle()
            assertEquals(listOf(card, data), open())
            // Going somewhere else is a decision
            tap("Documents")
            waitForText("letter.txt")
            waitFor("the new folder") {
                androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
                open() == listOf(File(main, "Documents").path, data)
            }
        }
    }

    @Test
    fun binInUsedSpace() = with(hands) {
        select("notes.txt")
        press("Delete")
        waitForText("1 moved to the bin")
        menu("Used space")
        waitForText("8 B, until it is deleted for good")
        picture("space-bin")
        tap("Bin")
        waitForText("8 B in the bin.", part = true)
        picture("bin-size")
    }

    @Test
    fun encryptWithPassword() = with(hands) {
        select("notes.txt")
        menu("Encrypt")
        type("Password", "correct horse")
        type("Password again", "correct horse")
        picture("encrypt")
        tap("Encrypt")
        waitForText("notes.txt.age")
        assertTrue(File(main, "notes.txt").exists())
    }

    @Test
    fun lightLargeAndClosed() = with(hands) {
        waitForText("Documents")
        rule.runOnUiThread { app.settings.light = true }
        picture("light")
        File(main, "Android/data").mkdirs()
        rule.runOnUiThread { app.lookAgain() }
        tap("Android")
        tap("data")
        waitForText("Use Shizuku")
        picture("closed")
        tap("Use Shizuku")
        waitForText("Shizuku is not installed")
    }

    @Test
    fun startsInAFolder() = with(hands) {
        waitForText("Documents")
        rule.runOnUiThread { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(rule.activity, Intent().putExtra(EXTRA_FOLDER, File(main, "Documents").path)) }
        waitForText("letter.txt")
        assertTrue(rule.onAllNodes(hasText("letter.txt")).fetchSemanticsNodes().size == 1)
    }

    @Test
    fun renamedFolderKeepsEverything() = with(hands) {
        val old = File(main, "Documents").path
        val new = File(main, "Papers").path
        rule.runOnUiThread {
            app.settings.stars = setOf(old)
            app.settings.keepPage("phone:$old/a.pdf", 4)
        }
        waitForText("Download")
        rule.onNode(hasText("Documents") and hasClickAction()).performTouchInput { longClick() }
        menu("Rename")
        type("Name", "Papers", 0)
        tap("Rename")
        waitForText("Renamed")
        waitFor("the star") { app.settings.stars == setOf(new) }
        assertEquals(4, app.settings.pageOf("phone:$new/a.pdf"))
        tap("Undo")
        waitFor("the old star") { app.settings.stars == setOf(old) }
        assertEquals(4, app.settings.pageOf("phone:$old/a.pdf"))
    }

    @Test
    fun namesByContent() = with(hands) {
        photo(File(main, "Trip/IMG_1.jpg"), "2026:07:14 15:30:12")
        photo(File(main, "Trip/IMG_2.jpg"), "2026:07:14 15:30:12")
        main.with("Trip/other.jpg", "nothing")
        rule.runOnUiThread { app.lookAgain() }
        tap("Trip")
        select("IMG_1.jpg")
        select("IMG_2.jpg")
        select("other.jpg")
        menu("Rename")
        tap("Content")
        waitForText("2026-07-14 15.30.12 (2).jpg")
        waitForText("1 file says nothing about itself and keeps its name.")
        picture("names-by-content")
        press("Rename")
        waitForText("2 renamed")
        assertEquals(setOf("2026-07-14 15.30.12.jpg", "2026-07-14 15.30.12 (2).jpg", "other.jpg"), File(main, "Trip").list()!!.toSet())
    }

    @Test
    fun detailsOfAPhoto() = with(hands) {
        photo(File(main, "Trip/IMG_1.jpg"), "2026:07:14 15:30:12")
        rule.runOnUiThread { app.lookAgain() }
        tap("Trip")
        select("IMG_1.jpg")
        menu("Details")
        waitForText("14 Jul 2026 · 15:30")
        waitForText("Camera 7")
        waitForText("60.16990, 24.93840")
        picture("details-photo")
    }

    @Test
    fun openAsText() = with(hands) {
        main.with("Documents/data.xyz", "plain words")
        tap("Documents")
        select("data.xyz")
        menu("Open as text")
        waitForText("plain words", part = true)
    }

    @Test
    fun filmsAndMusicOfTheLockedFolder() = with(hands) {
        val password = "correct horse"
        app.locked.make(password)
        runBlocking { for (name in listOf("film.mp4", "a.mp3", "b.mp3", "broken.mp4")) app.locked.add(app.phone.item(main.with("Secret/$name").path)!!) }
        paint(File(main, "Secret/red.png"), 60, 40, 0xFFCC2222.toInt())
        runBlocking { app.locked.add(app.phone.item(File(main, "Secret/red.png").path)!!) }
        app.locked.refresh()
        TestPlayer.closed.clear()
        rule.runOnUiThread { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(rule.activity, Intent().putExtra(EXTRA_PAGE, PAGE_LOCKED)) }
        waitForText("film.mp4")
        picture("locked-files")
        tap("a.mp3")
        waitForLabel("Pause")
        waitForText("1 of 2")
        waitForText("3:20")
        picture("music")
        press("Next")
        waitForText("2 of 2")
        assertEquals(listOf("a.mp3"), TestPlayer.closed)
        press("Pause")
        waitForLabel("Play")
        press("Back")
        tap("film.mp4")
        press("Pause")
        waitForText("2 of 2")
        picture("film")
        back()
        tap("broken.mp4")
        waitForText("Android can’t play this file")
        back()
        tap("film.mp4")
        press("Pause")
        rule.runOnUiThread { app.lock() }
        waitForText("Password")
        assertEquals("film.mp4", TestPlayer.closed.last())
    }
}

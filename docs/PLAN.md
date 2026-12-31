# Plan

Files (`files.app`) is a new file manager for Android 11 and up, arm64. It takes its features from Material Files and Fossify File Manager and
its look from Gallery and NoteSync. English only, dark by default. No internet permission, no Google Play services, no ads, no tracking.

A step is done when its tests are green. Steps 2, 7 and 8 are only done when they were tried on a real phone too: they can lose files. Nothing is
built, locally or on GitHub, before the owner says so.

**30 December 2026:** the code of all steps is written and tested by programs on GitHub. The owner uses the app on a real phone since the first
release, so releases are normal ones from now on, no longer marked as test versions.

**Still to do:** go through the list under "Only a real phone can show", for what nobody has reported on yet: SD cards, USB drives, Shizuku and root.

## Decided by the owner, 28 December 2026

- A file manager based on [Material Files](https://github.com/zhanghai/MaterialFiles) and
  [Fossify File Manager](https://github.com/FossifyOrg/File-Manager), arm64 only.
- Planned like the other apps: Notes, Contacts, Gallery, Messages. The look is that of the skill `minimalist-dark-design`.
- The repository is [t0ma5/Files](https://github.com/t0ma5/Files), public. Signed with the same key as the other apps.
- **No internet.** Cloud and network folders come through other apps that offer them to Android.
- **`Android/data` and `Android/obb`** open with Shizuku or root.
- First page: tabs Folders and Recent.
- Extras: age encryption, two folders at once, duplicates and large files, locked folder.

Taken over from the other apps, not asked again: the name of the package, Android 11 and up, AGPL-3.0, tests and builds on GitHub, and **new code in
Kotlin and Compose instead of a fork**.

Why not a fork:

- **Material Files** is about 2.2 MB of Kotlin in Views. Its look is in every page, and a large part of the rest is what is left out here: SMB, SFTP,
  FTP, WebDAV, an FTP server. Its own layer for files exists because it also runs on Android 6. From Android 8 on, `java.nio.file` is part of Android.
- **Fossify** is small (270 kB of Kotlin), but sits on the shared library Commons, which brings colors, dialogs and file code along.

What is worth having is the knowledge in them: how conflicts, archives, Shizuku and root behave. They are read for that, and named where code
follows them.

## Also decided

Proposed in this plan, and accepted by the owner on 28 December 2026:

1. **The bin is one of its own**, not Android's. Android's way to ask for it takes only media items, and it has no place for whole folders. The price:
   a photo deleted in Files is not in the bin of Gallery, and the other way round.
2. **The locked folder is made of normal `.age` files** with a password, and the fingerprint is only a shortcut. So removing the app or
   losing the phone's key loses nothing, and Sage opens the files on a computer. See below.
3. **Shizuku before root.** Both use the same code. Root stays in. It was not tried on a rooted phone, and the README will say so until somebody did.

## Different from the first plan

Found out while the code was written:

- No choice between list and grid. Rows show enough, and Gallery is there for pictures.
- Files can't be dragged from one folder to the other. "Copy to the other" and "Move to the other" do the same.
- Texts can be changed up to 500 kB, not 2 MB: a text field for more is too slow on a phone. Up to 5 MB they can be read.
- Names in archives that aren't Unicode are guessed, but the guess can't be changed.
- The start folder and long names are settings, sorting is only in the menu.
- Work that Android stops after six hours is not continued by itself. What is done stays.
- libarchive is native code and can't run in the tests without a phone. Those use ZIP files made by Java, and the real library is tested on the virtual phone.
- It only decrypts ZIP. Encrypted 7z and RAR files get a sentence that says so.

## Audit, 28 December 2026

Another model read all of the code. It found two ways to lose files (names of many files changed while the app is ended, and locking the locked folder into itself) and
eleven smaller problems. Those are fixed, with tests where a test can show it. Left as they are:

- In `Android/data`, "photo.jpg" can't be renamed to "Photo.jpg".
- What Shizuku copies into `Android/data` may belong to the wrong app. Only a phone can show it, see step 8.
- The list of duplicates is made anew after each change, which takes a while on a full phone.
- A file over 4 GB is not refused before copying to a drive that can't hold it. The copy fails at 4 GB, with a sentence that says why.
- A bin entry with a copy in it that was cut off less than two days ago can't be deleted for good until then.

**Second audit, the same day,** of what was added after the first one, and of the fixes from the first one. No way to lose a file. Two medium problems: a list of files
that failed could be shown to a window that was already closed, and comparing ended the app when a drive was pulled out. Nine small ones, such as "Undo" after "Try again" when
the old folders were gone. All fixed, except the one about the bin above.

## Added after the first version, 28 December 2026

Asked for by the owner:

- **Locked folder with folders.** Each file knows the folder it came from, in its encrypted name file. "Take out" makes the folders again. If one is there
  already, the new one is called "Travel (2)": nothing is mixed. Files from before are at the top.
- **Try again.** What could not be copied or moved is listed with the reason. "Try again" takes only those, and "Undo" takes back both tries.
- **The bin shows its size**, on its page and under "Used space".
- **The notification is asked for** once, when a job has taken three seconds for the first time.
- **Kinds in Recent**, only those that are there.
- **Several archives at once**, each into a folder of its own. A password is asked for in the middle and tried for the next ones too. One that fails doesn't stop the others.
- **Search inside texts**, a switch in the filter. Text files up to 2 MB. All words must be in the text, and the line with the first one is shown.
- **Compare folders**, in the menu while two folders are open. The same name, size and date count as the same; with the same size and another date both are
  read. A folder that can't be read is listed as that, not as missing. "Copy to the other" for what is missing. It never deletes or replaces.
- **Tests on a virtual phone**, see below.

## Second round, 28 December 2026

Proposed after a look at the open pull requests of Material Files and Fossify, and all chosen by the owner:

- **Backup.** One direction, never deletes. It uses the comparing and the copying that were there. Before a file is replaced, it is looked at again: if it isn't what the page
  showed, it stays. Drives give each copy the date of today, so there a file of the same size with a later date counts as the same. "Newer there" is never replaced without a word from the user.
- **Pairs are remembered** in the settings of the app, not in the settings file: the permission for a drive can't be moved to another phone.
- **Check after copying.** Copies are read in a second round, after all were written to the drive. Moves are checked one by one, before the original goes. Android can't be told to forget what it has in
  memory, so with small copies it may not really ask the drive. The README says so.
- **Lock away from the share menu**, as a second entry. The size is counted while reading, as other apps often tell a wrong one.
- **Clean up.** Nothing is chosen for the user. Folders that Android makes again are left out, and folders younger than a day too. To see if an app is installed, the manifest asks for the apps with an icon, not
  for all apps, so no permission is needed.
- **Shortcuts of the icon**: Search, Recent, Locked folder.
- **Sorting for one folder**, without those below it.
- **Apps in several parts** go to Android's installer in one go. Parts for other processors are left out.

**Third audit, the same day,** of this round. No way to lose an original. Two medium problems, both in "Check after copying": if a new version was wrong, the old one in the backup was
gone too, and with two files of one name the good copy could be removed. Now the old one comes back, and only the app's own copy is ever removed. Seven small ones: six are fixed, one is
left. Checking needs about 50 MB of memory for 100,000 files.

## Third round, 29 December 2026

- **Open folders are remembered**, instead of tabs for many folders. The first page has tabs already, copying and comparing need two folders, and starred folders do the rest. Always after Android ended
  the app, and with a setting after the user did. A folder that is gone opens as the first folder. An archive counts as the folder it is in, and the locked folder is never kept.
- **PDF viewer**, with what Android has. It draws in an isolated process (`DrawService`): each viewer has one for itself, which ends with it. It gets one open file and gives back pictures. After 30 seconds
  without an answer it is ended. The first page has said "no viewer" before. The reason to change that is the locked folder: its files had to go to another app to be seen.
- **Pictures** of the locked folder and of archives, in the same process. Locked files are read through a descriptor that decrypts on the way, so nothing readable is written. Files from archives are copied to
  the cache, and the copy loses its name as soon as it is open. HEIC doesn't work in an isolated process, as Android reads it in its media programs. They are closed off too, so there the app asks them itself.
- **Texts of the locked folder** open inside as well. They can only be read. Everything that is shown out of the locked folder closes together with it.
- **Markdown** with commonmark-java, 0.2 MB before it is made smaller. It limits how deep things can be nested, so a bad file can't end the app.
- **Left out**: EPUB (an app of its own), SVG (the usual library is from 2019), Office files (Apache POI is too large, and the pages would look wrong). Text of DOCX and ODT, and CSV as a table, maybe later.

**Fourth audit, 29 December 2026,** of this round and of the fixes after the third one. No way to lose a file. Three medium problems, all fixed: a PDF that hangs while it opens could block all small
pictures of PDFs. When the folder locked itself in the background, the viewers let go only when somebody came back. A Markdown table with thousands of columns could end the app. Nine small ones are fixed too.

## Fourth round, 29 December 2026

Looked at before it: a list of about 30 libraries, and about 280 requests at Material Files and Fossify.

- **Libraries.** Only ExifInterface from Google is new, for the dates and places in photos. Commons Compress would be worth it later, for 7z files with a password. Junrar could open such RAR files, but its
  licence forbids what the AGPL allows. The network ones stay out, as the app never goes online.
- **Details** of photos and APK files. The fingerprint and the comparison of the makers warn of a changed app. Apps without an icon can't be seen without a permission for all apps, and the text says so.
- **Names by content.** A file that has its name already keeps it, so doing it twice changes nothing.
- **What is remembered follows a folder**: stars, first folder, last folders, sortings, backups, pages of PDFs, open folders, icons on the home screen. Also on undo, and when moving means copying and deleting. Fossify
  has four reports about the same mistake.
- **Share without location** copies only what is needed to draw the picture, and writes a few harmless details anew. Searching for locations would miss some: they are also in notes of the makers, in XMP, and in films
  behind the photo. HEIC would need a program that writes HEIC, so it is refused with a word about it. No time zone, as it says a little about the place.
- **Photos keep their location** when they are copied, moved, opened and shared normally. Android takes it out for many apps, but not for file managers. Tested on Android 16.
- **Films and music of the locked folder** with Android's own player, which asks for pieces of the encrypted file. They stop when the app is left: going on would keep the folder open. Music with the screen off
  is therefore not possible. "Open with" is still there for that.
- **Small pictures in the locked folder**, only in memory, drawn in a process of their own that never sees other files.
- **An open folder is watched.** What other apps save through Android goes past the watcher, so Android's list of media is asked too.
- **Shared text** becomes a file. **Open as text** for any file.
- **Saved over itself.** At Material Files, saving a file to the place where it already is deleted it (issue 1664). Here the new one is whole before the old one is touched. Two tests prove it, one on a real Android.
- **Left out**: Open in Termux (it needs the right to run commands), names by patterns, colors and tags.

**Fifth audit, 29 December 2026,** of this round and of the fixes after the fourth one. No way to lose a file, and no way for a location to stay in a photo. A film could begin to play after the app was left, and
long paragraphs in Markdown were cut in the middle of a word. Both are fixed, and six small ones too.

**Sixth audit, 29 December 2026,** only of fixes that no audit had read: those after the fifth one, all after the second one, and the rest of those after the first and the third one. Nothing serious or medium.
Five small ones are fixed, such as a locked text that could stay in memory when the folder locked in the very moment it was read. One thing stays: when another app changes a file without making a new one, an
open folder may show the old size until it is opened again.

## Fifth round, 30 December 2026

- **Check for damage.** Checksums (SHA-256) in the app's own storage, one list for each backup, nothing on the drive. Damaged means: same size and date, other content. Dates that are off by whole quarters of an hour count as the
  same, as FAT drives keep the time of the clock on the wall. The original is only offered for repair if it still has the remembered checksum, so a damaged original never spreads. If the drive is pulled out, the check ends without
  calling anything damaged.
- **The reminder** is a line on the first page after 30 days. No notifications and no work in the background, as nothing here runs by itself.
- **Bring back** never replaces anything and is no "sync": it can't know what was deleted on purpose, so it shows a list and says that.
- **Files over 4 GB**: the kind of a drive is in the list of mounts that Android lets apps read. If it isn't there, copying fails late, as before. Tested on a real FAT drive that the virtual phone makes.
- **Texts in the locked folder** are encrypted in memory. Unsaved text is saved when the app is left, because the folder would lock with it.
- **Last changes** has no "Undo" of its own: after days the old place may be taken, and the bin has its own "Restore". Names of files that are locked away are taken out, also under the names and folders they had before.
- **Grown** writes the sizes down only when "Used space" is open, at most once a day, for 70 days.
- **Search in PDFs** with what Android has since version 15, and through Google Play since version 12. It runs in the closed-off process as well.
- **Word files**: only the text, read with Android's own XML reader. Pages as they were made would need a library of 20 MB or more and would still look wrong.
- **Offered and not chosen**: a recovery key for the locked folder, 7z files with a password, dragging files to other apps.

**Seventh audit, 30 December 2026,** of this round and of the fixes after the sixth one. No way to lose or damage a file. Three medium problems, all fixed: opening a backup while its drive was not there silenced the reminder for a
month, "Bring back" could ask to replace a file whose name differed only in capital letters, and the names of folders that were locked away stayed in the settings and so in an exported file. Twelve small ones are fixed too.
Known and left: where another app gives no dates for its files, one that was changed without a new size is called damaged. Folders that are locked away also lose their star, sorting and backup pair.

## After the fifth round

- **Rename** has two choices below the field, wished by the owner: "Name" (the default, marked, without the extension) and "Extension" (the whole name). Folders and files without an extension don't show them.
- **Tighter rows**: 48 dp instead of 64, so about 12 files on a screen and not 9. The date is above the size at the right (the owner's idea), and two lines of a name fit without a higher row. Not lower than 48 dp, or people hit the
  wrong file. Only where a list says more, such as the folder a file is in, that is below the name.
- **Folders in two columns**, a setting, off by default. Only names. One column while selecting, but not before the finger goes up, and what was chosen stays on the screen.

## Sixth round, 30 December 2026

- **The damage check goes on** where it was stopped. Android ends long work after six hours a day, so a large drive could never be checked to the end. Each checksum remembers which check read it last. Only good files count as read:
  what was damaged is read again, or nobody would hear of it. After 30 days a stopped check begins anew.
- **Text of a PDF page**, to select and copy. From the same process without rights as the picture, at most 200,000 letters.
- **Excel files as tables**: only values, with our own small reader, no library. Apache POI would be larger than the whole app. Number formats are read as far as needed for dates, percent and decimals.
- **Printing** of PDFs and texts through Android's print page. Not from the locked folder, as the print system keeps a readable copy.
- **Encrypted backup**, the largest part. `SealedPlace` lies between the app and the real folder, so comparing, copying, checking and bringing back stay the same code, with the same tests.
  - One key for each backup, in age's format. It lies on the drive twice, locked with the password, and open in the private folder of the app. So the monthly backup needs no password, and a lost phone loses nothing.
  - **Names stay readable.** Hiding them needs a list of names, and losing that list would lose the backup. A backup should be as simple as it can be: any computer with age opens it, file by file.
  - Before anything is written, the app looks whether its key is on the drive. A missing or damaged key file is written again. The key of another backup is never written over, then the app asks for the password.
  - Only in an empty folder, so nobody believes that old open files in it are encrypted.
  - Not built: encrypting an existing backup. A new one in another folder does the same and has no moment where something is half done.

**Eighth audit, 30 December 2026,** of this round and of all code since the seventh one. No way to lose or damage a file. Fixed:

- The phone deleted its key of an encrypted backup a day after the backup was forgotten or its folder locked away. Then only the password was left. Keys now stay for good.
- A normal backup that holds a copy of an encrypted one was taken for encrypted. What is remembered about a backup counts now, not what lies in its folder.
- A password change that broke off between the two key files said it had failed although the new password was the right one.
- After the change to summer time, a check that was stopped and went on could call a damaged file "changed".
- Six small ones: what an ended copy leaves in an encrypted backup is not called damaged, two broken key files are written again, a full drive doesn't keep files open, Excel files made to fill the memory, what is copied from a locked PDF is marked as secret, and three sentences in the README.

Known and left: when a check goes on, files that changed before it was stopped are counted as good at the end. All of them were read. PDFs and texts from other apps can be printed, as the user asks for it.

## Seventh round, 30 December 2026

Ideas from MiXplorer, looked at on the wish of the owner. Its source is not public, so only ideas.

- **Tabs**, wished by the owner. First thought of as a setting beside "two folders", but two folders are two tabs, so there is one way for both and nothing to choose. With one folder there is no row. With two it is as before.
  - On its side: the tab in front and the one that was used before it.
  - "Copy to another tab", "Move to another tab" and "Compare folders" ask which one, if there are more than two.
  - The cross is only on the tab in front, and neither cross nor plus are there while files are selected.
  - "Back" doesn't close one tab after the other. With exactly two it closes the second one, as before.
  - All tabs are remembered as the two folders were. Only what can be seen is loaded. A folder with a new name keeps its tab.
- **Changing ZIP files** (`data/ZipEdit.kt`). No new library: libarchive packs what is added, but it can't change an archive. So the table at the end of a ZIP is read and written here, and what stays is copied without unpacking it.
  - The new file begins with what is new, because libarchive begins at the beginning. Its table is cut off, the old files follow, then one table for all.
  - Read again in two ways before it takes the place of the old one: by the own code, and by libarchive, whose list must be exactly what was expected.
  - Everything odd is refused, not guessed at. MiXplorer changes the file in its place, and its own changelog of December 2026 names a function that damaged ZIP files.
  - Not written down in "Last changes", as nothing on the phone has a new place. The old ZIP is in the bin.
  - Not built: changing 7z and tar, where everything would have to be packed again. Saving a text inside a ZIP.
- **Not taken**: networks and clouds (no internet permission), themes, a tag editor, other kinds of encrypted containers.

**Ninth audit, 30 December 2026,** of this round and of the fixes after the eighth audit. No way to lose a file or to write a damaged ZIP. Fixed:

- "Undo" of one change while the next change of the same ZIP was running could be taken back without a word. The change now remembers which file it began with, and stops if that is no longer there.
- A folder that was deleted together with a file in it came back empty.
- With only empty files behind a password, any password was taken for new files. Such a ZIP is refused now, and the file itself says if it is locked.
- Two names that look the same on a phone, such as "a:b" and "a_b": only one was shown, but both were deleted. Refused now.
- A program in front of a ZIP was dropped without a word. Refused now, and so is a table over 32 MB, which could end the app.
- "Open in new tab" out of a search showed the search again. "Copy to the other" went to the main folder when the other tab showed "Recent".
- Parts of the text of a locked PDF could be copied without the mark that it is secret. There only "Copy all" is left.
- "Stopped" although the ZIP was changed already, long lists that could not be cancelled, and three texts.

**After the audit** the owner asked for a look at how open folders are remembered. Found and fixed, each with the reason why it was not seen before: it needs a card, another app, or Android 11.

- A folder on a card that was not ready when the app started was replaced by the first page, and that was saved over it. It is kept now until the user goes somewhere else, and opens when the card is there. The same for folders of other apps that don't answer.
- Folders in `Android/data` were always taken for gone.
- "Back" with three or more tabs ended the app on Android 11 and after a start from the icon of a folder. Now it only leaves it.
- With two windows, the one that was used last counts.

Known and left: with two tabs, "Back" on the first page closes the second one, also when it can't be seen, as it was with two folders. What an ended copy leaves in an encrypted backup is not shown there.

## Eighth round, 30 December 2026

**Checksums**, wished by the owner. They were there already, in "Details", but not easy to find and with gaps.

- **A wrong alarm** is gone: "sha256:…", as GitHub shows it, and a line of `sha256sum` were called "not the same". Now the checksum is looked for in the pasted text. The best kind in it decides, as a right MD5 says nothing beside a wrong SHA-256. Kinds
  that are as long but not known here, such as BLAKE3, are not compared.
- **SHA-512** is new. All four are worked out while the file is read once. It was read three times before.
- **Checksum files** are recognized by their names and checked in their own folder only, whatever is written in them. "Not here" is quiet and at the end, as most people download one file of many. If the drive is gone, no file is called damaged.
- **Making one**: SHA-256 only, in the way `sha256sum` writes it. All or nothing, because a list without the files that can't be read would look whole. The virtual phone checks it with the real `sha256sum`.
- **The note** said "complete and real". A checksum from the same place as the file doesn't show that it is real, so the note says so now.
- **Not built**: comparing with the clipboard by itself (Android shows a message each time), CRC32 and BLAKE3 (hardly any page gives them), signatures (.asc, .sig: a large library and keys to look after).

**Tenth audit, 30 December 2026,** of this round and of the fixes after the ninth audit. No wrong "same" or "good", and no way to lose a file. Two medium problems, both fixed: a list made of millions of empty lines could fill the memory
and leave an empty page, and a file that is in a list under many spellings was read once for each. Small ones, fixed too:

- An old line, or a wrong MD5 beside a right SHA-256, made a good file "different". The best kind counts, as with a pasted one.
- File names such as "b2c-setup.exe" were taken for a kind of checksum, and a few unknown kinds were not noticed.
- A card that is pulled out while the names are read could make files "not here".
- Two quick presses began two jobs, a list made again had the earlier one in it, links could lead out of the folder, and three texts.

Known and left: a list in the plain form doesn't say its kind, so one with BLAKE2 looks like SHA-512. If all files are different, the text says that it may be the list. "Undo" of a new name in a ZIP doesn't take along a tab that is open in
that folder.

## Ninth round, 31 December 2026

**Scroll fast**, wished by the owner for folders with many files, as in Gallery.

- **A thin line** at the right edge, in the empty margin, so no name gets shorter. From two screens on: four were planned, but the owner found that too late. Screens count, not files, because with large letters fewer fit.
- **The label** follows the sorting and says what is beside the finger, not what is at the top. Where the order says nothing, as in a search, there is none.
- **A tap on the title** goes to the top, the next one back. Only where there is somewhere to go.
- **Not built**: a strip of letters (only fits names, and takes room from them) and headings for months.

**Open in Files**: the viewer of the locked folder also for other pictures, films and music. Asked for because a phone without Gallery opened them in the app of its maker. Only in the menu: such apps can edit, this one only shows.

**Favorites** instead of stars.

- **Files too**, and many at once. They could only be folders before, one at a time.
- **A tab with a star**, only when there are favorites. The folders are no longer on top of the first page: they could not be selected there, and each one moved the list down. The word is spoken by screen readers.
- **Gone files** are not forgotten at once, because "Undo" and the bin can bring them back. They are only not shown. What is locked away is forgotten.
- **Not built**: groups and colours (tags again), an order of one's own, favorites in archives and in folders of other apps.

**Selecting by dragging** chose too much. The tabs of the first page went away when selecting began, so the list jumped up by a row under the finger, and the smallest movement counted. Now the tabs stay, dragging begins after 24 dp, the edges only scroll in their
own direction, and the row it began with is known by its file and not by its number.

**Eleventh audit, 31 December 2026,** of this round and of the fixes after the tenth audit. No way to lose a file, and the locked folder is as safe as before. Two problems that mattered, both fixed:

- If only a part of a folder could be locked away, the names of favorites in it stayed in the settings, and in the file that "Save settings" makes. Now each name goes at once with its file.
- A favorite that can't be read, for example because its folder is a file now, ended the app when the tab was opened.

Small ones, fixed too: the label could stay on the screen if the list got another height while the line was dragged, dragging looked through all rows for each movement, the line covered a part of the squares while selecting, and favorites that were
deleted for good were never forgotten.

Known and left: a favorite that is moved into an archive or a folder of another app stays known, though not shown, so that "Undo" brings it back as one. Where the line is, a tap on the last 28 dp of a row does nothing.

## Tenth round, 31 December 2026

**The locked folder**, after the owner tried it.

- **It locks at once** when the app is left, not after a minute. Who locks something expects it to be locked, and removing the app from the list of recent apps doesn't always end it. The minute is only left for a file that was opened with another app, which
  could not read it otherwise. Turning the phone is not leaving.
- **"Lock away" goes on after the password.** Before, it only opened the folder, and what was selected had to be locked away a second time.

**Pictures and videos open inside Files** with a tap, wished by the owner, as the viewer is there. This takes back a decision of the first rounds. "Open with" is in the menu for editing. GIFs still go to another app, because they would stand still here. Music
too: the player here stops when the app is left. Videos in archives as well, as a copy of all of it would be needed first.

**Twelfth audit, 31 December 2026,** of this round and of the fixes after the eleventh audit. No way to lose a file or a text, and nothing stays readable after locking. The one that mattered, fixed: if "Lock away" had to wait for other work and the app was
left, the folder closed and the files were not locked away. Now the folder closes at once in any case, and only the waiting work keeps the key until it is done. Before, somebody who opened the app during such work could also have looked inside.

Small ones, fixed too: a file given to another app counted from the wrong moment, names could stay in memory after locking, a password that was still being checked while the app was left opened the folder in the background, screenshots were possible in
one rare order of pages, films with sound but no picture say so now, ".ts" files go to other apps again, and a favorite was forgotten although the bin could not delete its file.

Known and left then: a moving WebP picture stood still here.

## Eleventh round, 1 January 2027

Looked through MiXplorer once more, and Amaze. Almost nothing there fits, so this round finishes what the tenth began. Four mistakes that Amaze fixed lately were looked for here (a folder copied into itself, a failed rename that loses the file, old small
pictures, sorting lost with a new name). Files has none of them.

- **Delete, favorite, share and details while looking at a picture or a video.** The page asks the storage what is really gone, so "Undo" brings a picture back into it. In archives there is no delete: a ZIP is changed as a whole.
- **Videos**: two taps jump 10 seconds, a film goes on where it was stopped, and it turns sideways although the phone doesn't. Where a film was stopped is kept as for PDFs: it follows a new name, and is forgotten when the file is locked away. For films of the
  locked folder nothing is kept.
- **Moving GIF and WebP pictures.** Drawn in the closed-off process as all others, which sends one picture after the other, at most a million dots each. So a made-up GIF still can't reach the app.
- **Settings in seven sections**, wished by the owner: looks, folders, copying, privacy, backups, closed folders, about. "More" is gone. "Last changes" has its switch there too, and "Notifications" says if they are on.
- **Offered and not chosen**: "Hide from gallery" for a folder.
- **Not built**: network and clouds (no internet permission), dragging between two folders, EPUB, packing strength for ZIP, a manager for apps, a viewer for databases.

**Thirteenth audit, 1 January 2027,** of this round. No way to lose a file, and nothing of the locked folder stays readable or remembered. Four small ones, all fixed: a slow film could begin to play behind "Details", the button to turn back was gone if the
next film could not be played, "Deleted" was said although another window had deleted the locked file already, and large GIFs were drawn up to 100 times in a second, now 30 at most (small ones 50). The fixes after the twelfth audit were not part of it.

## Steps

Moving and deleting come early, because a mistake there is the worst this app can make. Everything later builds on that part.

0. **Key**: the signing key goes into the secrets of `t0ma5/Files`. Done.
1. **Look around**: project, look (dark and light), GitHub workflow with the check that the app can't go online, access to all files, folders, path row,
   sorting, small pictures, hidden files, stars, opening a file in another app, installing an APK, settings with About.
2. **Change**: select, new folder and file, rename, copy, move, bin with undo, conflicts, progress in the background. **First test on a real phone,
   with copies of files.**
3. **Every day**: Recent, search, share, "Save to Files" from other apps, choosing a file for other apps, details with checksums, text editor.
4. **Archives**: look into ZIP, 7z, tar, RAR and others, take out all or some, make ZIP (also with a password), 7z and tar.
5. **Places**: SD card, USB drives, folders of other apps (Nextcloud, DAVx5, Termux and others).
6. **Tools**: two folders at once, many names at once, used space, large files, duplicates.
7. **Secrets**: age encryption, then the locked folder. **Second test on a real phone.**
8. **Closed folders**: `Android/data` and `Android/obb` with Shizuku, then root. **Third test on a real phone.**
9. **Release**: icon, README with pictures, first release for others.

After step 3 it can replace the file manager for daily use.

The settings page grows: each setting comes with the step it belongs to.

## Pages

| Page | What is there |
|---|---|
| Files | Title row with search, plus and menu. Tabs: Folders, Recent, and a star when there are favorites. A tap on the title goes to the top and back |
| Folders | Opens in the main folder of the phone. Cards and other places first, then folders, then files. Rows: small square picture, name, at the right the date, below it the size or the number of things in it. Long press selects |
| Inside a folder | Back arrow, name as title. Below it the path as a row that scrolls, each part can be pressed. Back goes one folder up |
| Recent | What was added or changed in the last 30 days, by day: "Today", "Yesterday". Kinds as tabs. Without hidden files. "Show in folder" in the menu of a file |
| Favorites | Folders, then files, by name, and where each one is. On a missing card: "Not connected" |
| Search | In the place of the title row. Below the folder that is open, or everywhere. Results come while it is still looking. Filter: kind, size, date, inside texts |
| Selecting | Cross, "3 selected", then Copy, Move, Share, Delete. The menu has the rest: Rename, Compress, Encrypt, Make checksum file, Open in Files, Details, Favorite, Add to home screen, Select all, Select range |
| Choose a folder | The same list with only folders, "Copy here" at the bottom, a plus for a new one. The last three folders first |
| Tabs | A row with the names of the open folders, only with two or more. On its side: two next to each other with a thin line. "Copy to the other" with two, "Copy to another tab" with more |
| Bring back | What is only in the backup. All of it or some comes back |
| Last changes | By day: what was moved, copied, renamed, deleted or restored, and where it is now. "Clear the list" |
| Compare folders | What is different, only in the first, only in the second. Copy what is missing |
| Archive | Looks like a folder. "Extract all", or select some. ZIP: the plus adds files and folders, selected ones can be renamed and deleted |
| Text | The text, search, save. CSV as a table. Word files only as text. "Save changes?" when leaving. Files over 500 kB can only be read |
| Details | Place, size, dates, kind. For pictures, videos and music what is known about them. Checksums (SHA-256, SHA-512, SHA-1, MD5) when pressed, with a field to paste one and compare |
| Check files | What a checksum file says about the files beside it: different, not readable, good, not here |
| Used space | Free and used, by kind, the largest files, the largest folders, what has grown |
| PDF | Pages below each other, "3 of 12", go to a page. Two fingers or a double tap zoom |
| Picture | One picture, swipe for the next one in the folder. A tap hides the row above it |
| Clean up | Old downloads, APK files of installed apps, empty folders |
| Backups | The remembered pairs and when they were whole. One of them: what is new, changed, or newer there |
| Duplicates | As in Gallery: groups, the oldest stays, nothing is chosen for the user |
| Locked folder | Asks who it is first, then a list like any other |
| Bin | The newest first, with the days that are left. Restore, delete for good, empty |
| Settings | Folders first, hidden files, small pictures, two lines for long names, sorting, start folder, bin (30 days), locked folder, Shizuku and root, light theme, export and import of settings, licences, About |

Main menu: Select, Sort by, Compare folders (with two tabs or more), New tab, Close tab, Close other tabs, Backup (on the first page), Used space, Bin, Last changes (on the first page), Settings. Places and the locked folder are rows above the main folder, only if there are any.

The square in a row shows the picture for photos, videos, PDFs, music and APKs. For other files it shows the ending in small capitals ("TXT", "ZIP"), for
folders a line icon. No colors for kinds of files.

A tap on a photo opens Gallery, on a video or song the app that is set for it. Files gets no viewer of its own.

## How the hard parts work

**No file may be lost.** This comes before everything else. Rules for copying and moving (`data/Transfer.kt`), each with a test:

- A copy gets a temporary name first, is written to the end, its size is checked, then it gets its real name. A copy that was cut off never looks like a whole file.
- Moving on the same storage is only a change of name. To another storage it is copied, checked, and only then the old one goes.
- "Replace" puts the old file into the bin. So replacing can be undone too.
- The source is opened before the target is touched. Material Files can lose a file when it is saved over itself (pull request 1676).
- Refused with a sentence: a folder into itself, not enough space, a file over 4 GB on a drive with FAT32, a name that the drive doesn't allow.
- "photo.jpg" to "Photo.jpg" works (pull request 1700 there).
- Links are never followed while deleting. The link goes, not what it points to.
- Dates of files stay, also from archives, or Gallery would sort photos wrongly.
- After moving folders inside folders nothing empty is left behind (Fossify, issue 102).
- Cancel and errors leave what is done, remove the half file, and say how far it came: "37 done, 3 not", with the reason.

**The same name is there already.** One box: Replace, Keep both, Skip, and "The same for all". Folders are joined, and the question comes for the files in them.

**Long work** runs in a foreground service (`dataSync`) with a notification. Android 15 and up stops such services after 6 hours a day. The app
then says what is done.

**The bin** is a hidden folder on each storage (`.files-bin`), so deleting is only a change of name and works at once for whole folders. Each entry has a small
file with the old place and the day. The bin therefore survives removing the app. After 30 days things go, looked at when the app starts. A `.nomedia` file keeps
the photos in it out of galleries; our Gallery would show them if "Folders hidden by apps" is on, so it needs a small exception.
Where there is no bin (folders of other apps, `Android/data`, some USB drives) the app asks first: "Delete 3 files for good?"

**Access.** Without "access to all files" a file manager can do almost nothing on Android 11 and up. The first page then has one sentence and one button that opens the right
page of Android. Gallery already asks for the same access.

**Four kinds of places, one list.** The pages only know `Place`: list, open, write, rename, delete, and what is possible there. Behind it:

| Place | How | Step |
|---|---|---|
| Phone and SD card | `java.nio.file` | 1 |
| Archive, only for reading. ZIP can be changed as a whole | libarchive, `ZipEdit.kt` | 4 |
| Folders of other apps, USB drives | Android's document providers | 5 |
| Closed folders | A small service with the rights of Shizuku or root | 8 |

It is there from step 1, or steps 4, 5 and 8 would mean writing the list again.

**USB drives.** By Android's source only fixed disks and SD cards are visible as normal folders. USB drives go through Android's own page, where the user
chooses the drive once. Each drive is remembered on its own: Fossify mixes up two drives (issue 53).

**Archives** use libarchive, by the author of Material Files. Fossify uses zip4j and fails with some ZIP files (issue 87). An archive comes from strangers, so:

- Names with `..` or a full path never leave the chosen folder, links in it neither.
- The app stops when it gets far larger than it says, or the storage is nearly full.
- Names that aren't Unicode are guessed.
- 7z and RAR files with a password: tried in step 4. If the library can't, the app says so instead of writing empty files.

**age.** Files ending in `.age` open with a password or a key, and any file can be made into one, by kage (Kotlin, Apache-2.0). The same format as Sage, page and wsage, and tests
open files made by them. "Encrypt" keeps the original unless "Delete the original" is checked. It says honestly that what is deleted can sometimes be brought back from storage.

**The locked folder.** The usual way keeps the key only in the phone and the files inside the app. Then removing the app, or a broken phone, loses everything. So here:

- The folder is in the normal storage and holds only `.age` files. Their names are encrypted as well.
- The first time, the app makes a key and asks for a password. The key is in the folder as `key.age`, locked with that password.
- The fingerprint opens a copy of the key that Android guards. If Android throws that copy away, because of a new finger for example, the password still works.
- Who forgets the password and loses the phone loses the files. The app says that before the first file goes in.
- Copying the folder to a computer is a backup. Sage opens it there with the password.
- Files are opened in pieces, without writing a readable copy to the storage. Other apps get the open file only for as long as it takes.
- Others can still see that the folder exists, how many files it has and how large they are, and could delete it.
- It locks after a minute in the background. No screenshots while it is open.

**Shizuku and root.** Both start the same small service, which does only what `Place` can do.

- Shizuku must be installed and started again after each restart of the phone. If it isn't running, the closed folder shows one sentence and "Open Shizuku".
- On a rooted phone Shizuku can also run with root rights and starts by itself. Direct root (libsu) is for people who don't want Shizuku.
- `Android/data`: what the app copies there must belong to the right app afterwards, or that app can't read it. This is the main thing to try in step 8.
- System folders can only be read, until "Allow changes" is turned on. That goes off again when the app is closed.
- Never asked for at the start. Only where it is needed, or in the settings.

**Other apps.** Files takes shared files ("Save to Files", also many at once), offers files to apps that ask for one, and opens folders, archives and text.
Android's own window for choosing files can't be replaced by any app. The README says so.

**Installing APKs** needs a permission (`REQUEST_INSTALL_PACKAGES`), and Android asks once whether Files may do it. Android's installer does the work.

**Speed.** A folder with 10,000 files is on the page at once with its names; sizes, dates and pictures follow for what can be seen. Fossify is reported slow and unstable
there (issues 45 and 157).

## Technology

- The versions of Gallery: Kotlin 2.5.0, AGP 9.5.3, Compose BOM 2026.12.00, `minSdk` 30, `targetSdk` 37, one module, no Hilt, no Room. To be looked up again when the work starts.
- Added, each only in its step:

| Library | For | Licence | Step |
|---|---|---|---|
| `me.zhanghai.android.libarchive` 1.1.7 | Archives. Native, 4.7 MB for all kinds of phones, only arm64 goes in | Apache-2.0 | 4 |
| `kage` 0.8.0 | age | Apache-2.0 | 7 |
| Shizuku API | Closed folders | MIT | 8 |
| `libsu` | Root | Apache-2.0 | 8 |

- Not added: Coil (Android makes small pictures itself), Media3, anything for the network.
- Native code must fit phones with 16 kB memory pages. The virtual phone in the workflow has such pages.
- Permissions: all files, install packages, notifications, foreground service (data sync), fingerprint. `INTERNET` and `ACCESS_NETWORK_STATE` are removed in the manifest, and the
  workflow fails if they come back.
- Taken from the sister apps:

| What | From |
|---|---|
| `Theme`, `Controls`, `Parts`, `Lists`, `Messages` (undo, job row, notice) | The skill, compared with Messages |
| Asking for access to all files, app lock, duplicates, large files, many names at once | Gallery |
| Search without accents (`Letters.kt`) | Messages |
| Workflow, `RELEASE.md`, manifest without internet, check of the signature | Messages |

- `data/` for places, copying, bin, archives and settings, `ui/` for the pages, `closed/` for Shizuku and root.
- The workflow only starts by hand, as in Messages. Its check for `READ_SMS` becomes one for `MANAGE_EXTERNAL_STORAGE`.

## Tests

- Copying, moving, bin and archives run on real temporary folders, without a pretend phone. They are the most important tests here.
- Each rule under "No file may be lost" has a test that breaks off in the middle: storage full, source gone, cancelled, app killed.
- Archives made by other programs, with bad names, wrong sizes and passwords. `.age` files made by Sage.
- On a virtual phone (Android 16, memory pages of 16 kB, x86_64) on GitHub: 7z, ZIP, tar.gz, tar.xz, tar.bz2 and both kinds of RAR, passwords, broken and encrypted
  archives, starting the app with access to all files, its service for long work, and the ciphers of the locked folder. About five minutes. The RAR files come from the tests of
  libarchive. Only the version for these tests is made for x86_64, the release has only arm64.
- The release version, which is made smaller, is used by a script on the same virtual phone (`.github/use.py`): folders, a text, archives, the locked folder also after a
  restart, used space, duplicates, clean up, a backup, locking away from another app, an app in two parts, a PDF, Markdown, a locked PDF and picture, folders that stay open, Shizuku and root without either. It found that Android's own hidden files were called duplicates.
- Robolectric for the pages. Screenshots in dark and light, at normal and largest font, 360 dp wide.

## Only a real phone can show

- Access to all files, installing an APK, USB drives, folders of other apps, Shizuku, root, fingerprint.
- What OnePlus does with long work in the background.
- Speed with a full phone, and of the locked folder with long videos.
- SD cards, if no phone at hand has a slot for one.

**By hand, before each version that changes copying, the bin or the locked folder**, with copies of files:

1. Copy a folder of a few GB, turn the screen off, look at the result. Cancel another one in the middle.
2. Move a folder with folders in it to another place and back. Dates are the same, nothing empty is left.
3. Delete a folder, undo. Delete it again, restore it from the bin.
4. Replace a file, undo.
5. Check a backup on a drive for damage, pull the drive out during a second check, go on with it, bring a deleted folder back from it.
6. The same with an encrypted backup. Open one of its files on a computer with age.
7. Lock a video, play it, remove the app, install it again, open it with the password.

## Most wanted features

Looked at on 28 December 2026: the 60 open issues with the most votes at Fossify (of 101) and the top of the list at Material Files, and the open pull requests of
both. Votes are thumbs up.

**Fossify File Manager:**

| Wish | Votes | Issue | Here |
|---|---|---|---|
| Recycle bin | 38 | 89 | Step 2 |
| Remote storage through document providers | 33 | 50 | Step 5 |
| `Android/data` and `Android/obb` | 8 | 16 | Step 8 |
| Previews of JPEG XL | 5 | 400 | No. Gallery shows them, and it needs another native library |
| Favorite folders in a tab | 4 | 117 | Step 1, as stars on top of the list |
| Two panels | 4 | 17 | Step 6 |
| Look into archives without extracting | 3 | 92 | Step 4 |
| More kinds of archives | 3 | 59 | Step 4 |
| SFTP, Samba | 3 | 480 | Only through other apps |
| Find duplicates | 2 | 19 | Step 6 |
| Slow in large folders | 2 | 157 | Step 1 |
| Nested folders left after moving | 2 | 102 | Step 2 |
| Files between main and work profile | 2 | 116 | No. Android allows it only through its share menu |
| Turn off animations | 2 | 411 | Nearly none here, and Android's own setting counts |
| SD card on its own | 2 | 508 | Step 5, as a place |
| Thumbnails of PDFs | 1 | 406 | Step 1 |
| Ask before leaving an edited file | 1 | 487 | Step 3 |
| "Save as" for several shared files | 1 | 345 | Step 3 |
| Export and import of settings | 1 | 155 | Step 9 |
| Compare checksums | 1 | 404 | Step 3 |
| Install XAPK files | 1 | 452 | Done, without the data files of games |
| Long names in two lines | 0 | 451 | Step 1 |

**Material Files**, what isn't in the list above:

| Wish | Votes | Issue | Here |
|---|---|---|---|
| Recycle bin | 43 | 276 | Step 2 |
| Compact view | 21 | 236 | Rows without pictures are lower. No setting at first |
| NFS, rclone, Google Drive, S3 | 20 and less | 286, 215, 930, 1325 | Only through other apps |
| Two panels, tabs | 16, 11, 10 | 181, 747, 993 | Step 6 with two folders, tabs in the seventh round |
| Open in Termux | 12 | 901 | Later, only if missed |
| Make a symbolic link | 11 | 702 | No. The normal storage of Android has none |
| Recent files | 9 | 146 | Step 3 |
| Many names at once | 9 | 278 | Step 6 |
| Encrypt files | 8 | 267 | Step 7 |
| Save shared files | 6 | 976 | Step 3 |
| Search in the text of files | 5 | 373 | Done, in the filter of the search |
| Select many by dragging | 5 | 369, 481 | Step 2 |
| Manage apps | 5 | 192 | No. That is another app |

## Left out

SMB, SFTP, FTP, WebDAV and an FTP server, colors and themes, a task manager, tags, ads, statistics. If network folders are missed later, a small
second app can offer them to Android, and Files shows them as a place, without going online itself.

## Licence

AGPL-3.0 like the sister apps. Material Files and Fossify are GPL-3.0: parts that follow their code stay GPL-3.0 and are named in the code and in the app, with the text of
the licence in `docs/`. Their names, icons and pictures are not used. Montserrat: OFL.

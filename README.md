# Files

Minimalist file manager for Android 11+ on phones with arm64. No internet permission, no Google Play services, no ads, no tracking.

![Three phones: the folders of the phone, three open folders as tabs, and a long list with the line for fast scrolling](docs/pictures/files.png)

![Three phones: a search that found words inside texts, a backup with what is new and changed, and the locked folder](docs/pictures/more.png)

<sub>Real screens of the app. The files are made up.</sub>

**[Download the newest version](https://github.com/t0ma5/Files/releases)**: the file that ends in `.apk`. Android asks once whether your browser may install apps.

It has been in use on a real phone since its first release. Programs test every version, also the finished app on a virtual phone with Android 16. Mistakes are still possible, so keep a second copy of what matters to you.

## What it does

- **Folders and Recent**: your folders, and what is new in the last 30 days, by day and by kind. The path is a row where each part can be pressed.
- **Favorites**: files and folders, one or many at once, with "Favorite" in the menu of what you selected. They have a tab with a star, and a small star after the name in every list.
- **Scroll fast**: long lists have a thin line at the right edge. Drag it, and a label shows the letter, the month, the size or the kind, as the list is sorted. A tap on the title goes to the top, the next one back to where you were.
- **Copy, move, rename, delete** with undo. Long jobs go on when you leave the app, and say how far they are. If some files fail, you see which ones and why, and can try those again.
- **The same name is there already?** Replace, keep both or skip, once or for all. What you replace goes to the bin.
- **Bin**: keeps deleted files and whole folders for 30 days, on the phone and on an SD card. It shows how much space it takes.
- **Search** in all folders or below the open one, without minding accents. By kind, only large files, only the last week. "Also inside texts" in the filter looks into text files up to 2 MB and shows the line.
- **Archives**: ZIP, 7z, tar, RAR and others open like folders. Take out all or some, or several archives at once, each into a folder of its own. Make ZIP, also with a password, 7z and tar.gz. **Change ZIP files**: add, delete and rename in them, with undo. See below.
- **Text**: read, search and change texts. Letters, line ends and everything you didn't touch stay as they were.
- **Markdown** as it is meant to look, with headings, lists and tables. "Formatted" in the menu turns it off, to change the text.
- **CSV files as a table**, and **the text of Word and LibreOffice files** (DOCX, DOCM, ODT): headings, lists and tables, without the look of the page. **Excel files** (XLSX, XLSM) show their sheets as tables, only the values. If you have no office app, a tap opens them like this, otherwise "Open in Files" in the menu.
- **PDF**: read, zoom, search, go to a page, and copy the text of a page. It opens where you stopped. Also for PDFs from other apps, in archives and in the locked folder. See below.
- **Print** PDFs and texts, through Android's own print page. That page can also save a text as a PDF.
- **Pictures** open inside Files, also in archives and in the locked folder: swipe to the next one, and zoom. GIF and WebP pictures move. At the bottom: favorite, share, details and delete, with undo, and the next picture is there. "Open with" in the menu gives a picture to another app, for example to edit it.
- **Videos** play inside Files too. Tap twice at the right or left to jump 10 seconds. A video goes on where you stopped, and the button at the top turns it sideways, even if your phone doesn’t turn by itself. Favorite, details and delete are in the menu. Videos in archives open in the app you have for them. **Music** opens there as well, or here with "Open in Files" in the menu of a selected file. Music of the locked folder always plays here.
- **Tabs**: as many open folders as you like. "New tab" is in the menu, and "Open in new tab" in the menu of a selected folder. Copy and move from one tab to another. With the phone on its side, two of them are next to each other.
- **Compare folders**: what is only in one of the two, and what is different, for example between a folder and its backup. Copy what is missing with one press. Open both in tabs, then "Compare folders" in the menu.
- **Backup** of a folder to another folder, an SD card or a USB drive. New and changed files are copied, nothing is ever deleted there. The pairs are remembered, so the next time is one press. **Check for damage** finds files that went bad on the drive, and **Bring back** copies what is missing to the phone. A backup can be **encrypted**, so nobody can open the files if the drive is lost. See below.
- **Rename** changes only the name, so the extension (".mp4") can't be lost by mistake. "Extension" below the field shows all of it.
- **Last changes**: what you moved, copied, renamed and deleted here, and where it went. In the menu of the first page. Only names are written down, and only on the phone. You can clear the list or turn it off.
- **Many names at once**: with numbers, find and replace, or by content: photos and videos get the time they were taken, songs the artist and title. You see the new names before.
- **A renamed or moved folder keeps everything**: its place in the favorites, its sorting, its backup, its icon on the home screen, and the page where you stopped in a PDF.
- **Share without location**: photos go out without the place where they were taken. The original stays as it is. See below.
- **Used space**: what takes how much, the largest files and folders, which folders have **grown** since last time, and **duplicates**. One of each group always stays. Hidden files are only compared if they are shown.
- **Clean up**: old downloads, APK files of apps that are installed already, and empty folders. You choose, and it goes to the bin.
- **Checksums** (SHA-256, SHA-512, SHA-1, MD5): compare a download with the one on its page, check all files of a `SHA256SUMS` file, or make such a file. See below.
- **Details** with size and dates. Photos: when, with which camera, and whether the place is in them. APK files: the version, the one that is installed, whether both come from the same maker, and what the app can ask you for.
- **Encryption**: makes and opens [age](https://age-encryption.org) files, with a password or for a key.
- **Locked folder**: encrypted files that only your password or your fingerprint opens. You can also write texts in it. "Lock away in Files" is also in the share menu of other apps. See below.
- **Folders of other apps**: Nextcloud, Termux, USB drives and everything else that offers its files to Android. "Add a place" is in the plus menu.
- **`Android/data` and `Android/obb`**, with Shizuku or root. See below.
- **For other apps**: "Save to Files" in the share menu, also for a piece of text, choosing a file, opening texts, PDFs, archives and folders.
- **Open as text**: any file, whatever its name ends with.
- **Apps in several parts**: XAPK, APKS and APKM files. Android itself checks and installs them.
- **Sorting** for all folders, or only for the open one.
- **Home screen**: an icon that opens a folder. Hold the icon of Files for Search, Recent and the locked folder.
- **Where you left off**: after Android has ended the app in the background, the same tabs are open again. With "Open where I left off" in the settings, always.
- **Settings** in sections: looks, folders, copying, privacy, backups, closed folders and about. They can be saved to a file and loaded again.

## Good to know

- A file gets its real name only when it is whole, and its size is compared before the original goes. A copy that was cut off never looks like a finished one. If the app is ended in the middle, a hidden file `.files-part-…` can stay. Files shows it after two days with "Show hidden files" and never deletes it by itself.
- The bin is a hidden folder, `.files-bin`, on each storage. It survives removing the app, and its files take space until they are deleted for good. It is not the bin of your gallery app: what you delete here doesn't show up there.
- Folders of other apps and `Android/data` have no bin. There the app asks before it deletes, because it can't be undone. They also decide the dates and names of files, and a copy that was cut off there can look like a finished one.
- "Share without location" works with JPEG, PNG and WebP. If one of the chosen photos is of another kind, such as HEIC, the app says so and shares nothing. The copy keeps the date and the camera. The names of files stay, so look at those yourself. HDR photos lose their extra brightness, and motion photos their film.
- Names by content need a date or a title in the file. Pictures from chats mostly have none and keep their names.
- Many cards and drives (FAT32) can't hold files over 4 GB. If Android says so, the app tells you at the start, leaves those files out and copies the rest.
- "Grown" compares with the sizes from about a month ago, or with the oldest it has. They are written down when you open "Used space", so the first time there is nothing to compare with.
- "Last changes" only knows what was done in this app, and the last 300 times. Files that you lock away are taken out of the list.
- Where you stopped is remembered for videos of a minute or more, for the last ones you watched. Never for those in the locked folder. Seen to the end, a video begins anew.
- A favorite follows when you rename or move it in Files. If another app moves it, it is gone from the favorites, because Android doesn't say where it went. On a card that is not in the phone it waits, as "Not connected".
- An open folder shows new files by itself after a moment, if it is on the phone or a card.
- "Details" of an APK file only knows installed apps that have an icon in the list of apps.
- "Compare folders" takes files with the same name, size and date for the same. If only the date is different, it reads both. It never deletes anything.
- With two tabs, "Back" on the first page closes the second one. With three or more it leaves the app, and the tabs stay.
- Locked archives: ZIP opens with its password. Encrypted 7z and RAR files can't be opened here, and the app says so.
- Android stops long work after six hours a day. What was copied until then stays, the rest is still in its old place.
- Network folders and clouds only work through an app that offers them to Android. This app never goes online.
- "Clean up" looks which apps are installed, to find their APK files. That stays on the phone, as everything does.
- Apps in several parts: some games also have data files (OBB). Files can't put those in their place and says so before it installs. Files with a "toc.pb" inside are for developers and are refused.
- Android's own window for choosing a file can't be replaced by any app.
- Texts over 500 kB can only be read here. Old kinds of writing other than UTF-8 are guessed, and a text is not saved if one of its letters wouldn't fit.
- "Check for updates" in the settings opens the releases in your browser.

## Changing ZIP files

Open a ZIP file like a folder. The plus adds files or a new folder, and what you select can be renamed or deleted. "Copy to another tab" works too, when a ZIP file is open in that tab.

- **The old file is never written to.** Files makes a new one beside it, reads it again, and only then changes the two. What you didn't touch is copied as it is, to the last byte.
- **The old ZIP goes to the bin**, and "Undo" brings it back. So each change of a 2 GB file takes 2 GB until you empty the bin. If there is too little space, the app says so and changes nothing.
- **With a password**: deleting and renaming work without it. To add files you type it, and they are locked with it too. The names in such a ZIP can be read by everybody, as always with ZIP.
- **Only simple ZIP files** (.zip and .cbz) on the phone, a card or a drive. Those in several parts, with something in front or behind, or with hidden names are left alone. 7z, tar and RAR can only be read. So can app and office files, which are ZIP files inside, because a change could break them.

## Checksums

A checksum shows if a file arrived complete and unchanged. It is only proof that the file is real if the checksum comes from a place you trust.

- **One file**: select it, then "Details" and "Work out checksums". Paste what the download page shows into "Compare with". `sha256:ab12…`, a line with the name of the file or a whole list are fine too.
- **Many files**: tap a checksum file, such as `SHA256SUMS` or `file.iso.sha256`. Files reads what is named in it and shows which files are good, different, not readable or not here. "Not here" is normal if you downloaded only one of many. Only files in the same folder, and in folders below it, are looked at.
- **Make one**: select a folder or some files, then "Make checksum file" in the menu. For a folder, `SHA256SUMS` is written into it, so you can copy both to a drive and check them there. On a computer, `sha256sum -c SHA256SUMS` does the same.

## Backups

"Backup" is in the menu of the first page. Choose a folder, and where its backup goes.

- Only from the first folder to the second. Files that you delete in the first one stay in the backup.
- The old version of a changed file goes to the bin of the phone or the card. USB drives and folders of other apps have no bin: there the app asks first, and the old version is gone for good.
- If a file is newer in the backup than in the original, it is left alone, unless you say otherwise.
- **Check after copying** reads every copy again and compares it with the original, after everything is copied. A wrong copy is removed and listed, with "Try again", and the version that was there before comes back. Android may answer from its memory instead of the drive, mostly with small backups. To be sure, take the drive out, put it in again, and use "Compare folders" on a few files. The switch is also in the settings, for normal copying.
- It never runs by itself. When a backup is 30 days old, a line on the first page says so. No notification, and the settings can turn it off.
- **Check for damage**, in the menu of a backup, reads all of it and remembers a checksum of each file. The first time it only remembers. From the second time on it finds files that nobody changed but that are different now, files that can't be read, and files that are missing. If the original is still good, "Copy again" repairs them. It takes as long as reading the whole drive. If it is stopped, by you, by Android after six hours, or because the drive was pulled out, the next check goes on from there. After a month it begins anew. A file that you change yourself with another app counts as changed, not as damaged, as long as its date or size changes too.
- **Bring back** copies what is only in the backup to the phone, all or what you choose. Nothing on the phone is replaced. It can't know what you deleted on purpose, so look at the list. On a new phone: "Backup", then "Bring back", and choose the two folders.
- A copy to a USB drive that was cut off, for example because the drive was pulled out, can look newer than the original. It is then listed under "newer there". Let the app replace it.
- The locked folder can be backed up too. It stays encrypted.

### Encrypted backups

When you make a new backup, choose "Encrypted" and a password. It needs an empty folder. After that it works like any other backup, with one difference: the old version of a changed file never goes to a bin. The app asks before it replaces something.

- **If you lose the phone and the password, the backup is lost.** Nobody can bring it back. Write the password down, somewhere else than on the phone.
- **The names of files and folders can still be read**, also how large the files are and how many there are. What is in them can't.
- The phone keeps the key, in the private folder of the app, also when you forget the backup there. So only a new phone, or this one after the app was removed, asks for the password. "New password" in the menu of the backup gives it another one, also if you forgot the old one. Copies of the drive from before still open with the old password. If somebody else could know the old one, make a new backup instead.
- The key also lies in the backup, locked with your password, in two files: `files-backup-key.age` and `files-backup-key-copy.age`. Don't delete them. If one is damaged, the app writes it again. If both are the key of another backup, the app writes nothing there and asks for the password.
- Files that you put there yourself are not a part of the backup, and the app doesn't show them. Only don't put other `.age` files there: the app would take them for its own.
- Two things can't be in it, and are listed as not copied: a file `letter` beside a folder `letter.age`, and a file or folder at the top with the name of the key files.
- On a new phone: "Backup", then "Bring back", and choose the folder. It asks for the password.

You can open it without this app. On a computer with [age](https://github.com/FiloSottile/age), in the folder of the backup:

```
age -d -o key.txt files-backup-key.age
age -d -i key.txt -o map.pdf Travel/map.pdf.age
```

The first line asks for your password. All files at once, on Linux, on a Mac, or in Git Bash on Windows. The open files are written beside the encrypted ones, so do it in a copy:

```
find . -name "*.age" ! -name "files-backup-key*" -exec sh -c 'age -d -i key.txt -o "${1%.age}" "$1"' _ {} \;
```

Delete `key.txt` afterwards, as it opens everything.

## PDFs and pictures from strangers

A PDF or a picture can be made to attack the program that reads it, and a file manager can read everything on the phone. So Files draws the pages of PDFs, and the pictures in archives and in the locked folder, in a process of its own. Android gives that process no files, no network and no other apps, only the one file that is open. If it fails or hangs, the app goes on.

- Photos in HEIC are read by Android's own closed-off programs instead, as they can't be reached from there.
- The small pictures of photos and videos in the lists are still made by Android inside the app. Those of PDFs, and all in the locked folder, are not.
- Films and music of the locked folder are read by Android's own closed-off programs, as in every app that plays something.
- PDFs: only for reading. No forms, no links. The search and "Text of this page" need Android 15, or Android 12 to 14 with the updates of Google Play. Elsewhere they are not there. Scanned pages are pictures and have no text. One with a password opens with another app.
- Printing: Android's print page gets a copy of the file. What you print goes to the printer or its app, so nothing out of the locked folder can be printed.
- Excel files: numbers and dates look as in Excel in most cases, not always. Formulas show the value they had when the file was saved. Hidden sheets are left out.
- Moving pictures (GIF, WebP) are drawn there too, one after the other. Large ones look a little less sharp while they move.
- Markdown: pictures in it are not loaded, and HTML is shown as text. Links open in your browser, only when you press them.

## The locked folder

It is a normal folder on your phone, `Files locked`, full of [age](https://age-encryption.org) files. The names of the files and of the folders they came from are encrypted as well.

- **If you forget the password, the files are lost.** Nobody can bring them back.
- The fingerprint is only a shortcut. If Android throws it away, for example after a new finger was added, the password still works.
- Others can see that the folder is there, how many files it has and how large they are. They can also delete it.
- "Lock away" encrypts a file, reads it back, compares it and only then deletes the original. Deleted data can sometimes be brought back from a storage by experts.
- Pictures, PDFs, texts, films and music in it open inside Files. Nothing readable is written anywhere, also not the small pictures in the list. Other kinds of files, and everything you open with "Open with", go to another app, which sees them for that time and could keep a copy.
- Delete in the menu of an open picture or film asks first. There is no bin for locked files, so it can’t be undone.
- Films and music stop when you leave the app or the screen goes off. Otherwise the folder could not lock itself. While something plays, the screen stays on.
- It locks itself as soon as you leave the app or the screen goes off. Files that are just going in or out still get there, but nobody can look inside meanwhile. If you opened a file with another app, it stays open for a minute, and while that app plays a film out of it for up to three hours, or until you come back. No screenshots are possible while it is open.
- **Texts can be written in it**, with the plus, and changed. They are encrypted at once and read back before the old version goes. If you leave the app in the middle, the text is saved by itself, because the folder locks then. Your keyboard is another app and sees what you type. Files asks it not to learn from it, but can't force it.
- What the app knew about a folder that you lock away is forgotten: favorite, sorting, backup pair, and its lines in "Last changes". An icon on the home screen loses its name and stops working, but only you can remove it.
- Lock away a whole folder, and "Take out" brings it back with the folders in it. Empty folders are not kept.
- Files from the share menu of another app are copied. Their originals stay there, so delete them yourself.
- To make a backup, use "Backup", or copy the whole folder somewhere else.

You can open it without this app. On a computer with [age](https://github.com/FiloSottile/age), in a copy of the folder:

```
age -d -o key.txt key.age
age -d -i key.txt -o video.mp4 0123456789abcdef01234567.age
age -d -i key.txt 0123456789abcdef01234567.name.age
```

The first line asks for your password. The last one shows the name and the folder of a file. Delete `key.txt` afterwards, as it opens everything.

## Android/data, Android/obb and root

Android hides these two folders from all apps. Files can open them in two ways:

- **[Shizuku](https://shizuku.rikka.app)**: a free app that lends the rights of a computer connected by cable. No root needed. It must be started again after each restart of the phone.
- **Root**: on phones that have it, Files can ask for it itself. Nobody has tried this on a rooted phone yet.

Nothing is asked before you open such a folder and press the button. "Show system folders" in the settings adds the whole system. It can only be read, until you allow changes in the menu. Closing the app ends that.

## What it doesn't do

It is not a gallery and not a music player: no albums, no playlists, and no changing of pictures. No SMB, SFTP, FTP or WebDAV, no clouds, no themes in color.

The plan and the choices behind it are in [docs/PLAN.md](docs/PLAN.md).

## Build

Needs JDK 21 or newer and the Android SDK with platform 37.2.

```
./gradlew assembleDebug
```

GitHub runs the tests, some of them on a virtual phone, and builds a signed APK, only when it is started by hand, see [android.yml](.github/workflows/android.yml).

## Licence

[AGPL-3.0](LICENSE). Work of others in it keeps its own licence. The full list is in the app: Settings, Licences. Among it:

- Ideas and parts from [Material Files](https://github.com/zhanghai/MaterialFiles) and [Fossify File Manager](https://github.com/FossifyOrg/File-Manager), [GPL-3.0](docs/GPL-3.0.txt)
- commonmark-java, BSD-2-Clause
- libarchive-android, kage and libsu, Apache-2.0. libarchive, BSD. Shizuku API, MIT
- The font Montserrat, [SIL Open Font License](docs/OFL.txt), and the mark of GitHub from Octicons, MIT

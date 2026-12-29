# Files

Minimalist file manager for Android 11+ on phones with arm64. No internet permission, no Google Play services, no ads, no tracking.

**[Download the newest version](https://github.com/t0ma5/Files/releases)**: the file that ends in `.apk`. Android asks once whether your browser may install apps.

It is a test version. Programs tested it, also the finished app on a virtual phone with Android 16, but nobody has used it on a real phone yet. Until then, try it with copies of your files.

| Folders | Selecting | Recent |
|---|---|---|
| ![The main folder of the phone with its folders](docs/pictures/folders.png) | ![Two files are chosen, with copy, move, share and delete at the top](docs/pictures/selected.png) | ![New files by day, with small pictures](docs/pictures/recent.png) |
| **Search, light theme** | **Used space** | **Locked folder** |
| ![Files found while typing](docs/pictures/search-light.png) | ![How much each kind of file takes](docs/pictures/space.png) | ![A list of encrypted files](docs/pictures/locked.png) |
| **Compare folders** | **Inside texts** | **Something failed** |
| ![Two folders with what is different and what is missing](docs/pictures/compare.png) | ![A search that found words inside a text, with the line](docs/pictures/texts.png) | ![A box with the file that could not be copied, why, and Try again](docs/pictures/failed.png) |
| **Backup** | **Clean up** | **Sorting** |
| ![A folder and its backup, with what is new and what has changed](docs/pictures/backup.png) | ![Old downloads with their sizes](docs/pictures/clean-up.png) | ![Newest first, only for this folder](docs/pictures/sorting.png) |
| **PDF** | **Formatted Markdown** | |
| ![The first page of a PDF, with the number of pages](docs/pictures/pdf.png) | ![A recipe with headings, a list and a table](docs/pictures/markdown.png) | |

<sub>Screens of the real app, with made-up files. The page of the PDF is drawn by the test. The files are made up.</sub>

## What it does

- **Folders and Recent**: your folders with starred ones on top, and what is new in the last 30 days, by day and by kind. The path is a row where each part can be pressed.
- **Copy, move, rename, delete** with undo. Long jobs go on when you leave the app, and say how far they are. If some files fail, you see which ones and why, and can try those again.
- **The same name is there already?** Replace, keep both or skip, once or for all. What you replace goes to the bin.
- **Bin**: keeps deleted files and whole folders for 30 days, on the phone and on an SD card. It shows how much space it takes.
- **Search** in all folders or below the open one, without minding accents. By kind, only large files, only the last week. "Also inside texts" in the filter looks into text files up to 2 MB and shows the line.
- **Archives**: ZIP, 7z, tar, RAR and others open like folders. Take out all or some, or several archives at once, each into a folder of its own. Make ZIP, also with a password, 7z and tar.gz.
- **Text**: read, search and change texts. Letters, line ends and everything you didn't touch stay as they were.
- **Markdown** as it is meant to look, with headings, lists and tables. "Formatted" in the menu turns it off, to change the text.
- **PDF**: read, zoom, go to a page. It opens where you stopped. Also for PDFs from other apps, in archives and in the locked folder. See below.
- **Pictures** in archives and in the locked folder: swipe and zoom. All others open in your app for photos.
- **Two folders** at once, and "Copy to the other". Upright as two tabs, on its side next to each other.
- **Compare folders**: what is only in one of the two, and what is different, for example between a folder and its backup. Copy what is missing with one press. Open two folders, then "Compare folders" in the menu.
- **Backup** of a folder to another folder, an SD card or a USB drive. New and changed files are copied, nothing is ever deleted there. The pairs are remembered, so the next time is one press. See below.
- **Many names at once**: with numbers, or find and replace. You see the new names before.
- **Used space**: what takes how much, the largest files and folders, and **duplicates**. One of each group always stays. Hidden files are only compared if they are shown.
- **Clean up**: old downloads, APK files of apps that are installed already, and empty folders. You choose, and it goes to the bin.
- **Details** with size, dates, what is known about pictures, videos and songs, and checksums to compare a download with.
- **Encryption**: makes and opens [age](https://age-encryption.org) files, with a password or for a key.
- **Locked folder**: encrypted files that only your password or your fingerprint opens. "Lock away in Files" is also in the share menu of other apps. See below.
- **Folders of other apps**: Nextcloud, Termux, USB drives and everything else that offers its files to Android. "Add a place" is in the plus menu.
- **`Android/data` and `Android/obb`**, with Shizuku or root. See below.
- **For other apps**: "Save to Files" in the share menu, choosing a file, opening texts, PDFs, archives and folders.
- **Apps in several parts**: XAPK, APKS and APKM files. Android itself checks and installs them.
- **Sorting** for all folders, or only for the open one.
- **Home screen**: an icon that opens a folder. Hold the icon of Files for Search, Recent and the locked folder.
- **Where you left off**: after Android has ended the app in the background, the same one or two folders are open again. With "Open where I left off" in the settings, always.
- **Settings**: hidden files, folders first, small pictures, long names, first folder, light theme. They can be saved to a file and loaded again.

## Good to know

- A file gets its real name only when it is whole, and its size is compared before the original goes. A copy that was cut off never looks like a finished one. If the app is ended in the middle, a hidden file `.files-part-…` can stay. Files shows it after two days with "Show hidden files" and never deletes it by itself.
- The bin is a hidden folder, `.files-bin`, on each storage. It survives removing the app, and its files take space until they are deleted for good. It is not the bin of your gallery app: what you delete here doesn't show up there.
- Folders of other apps, `Android/data` and archives have no bin. There the app asks before it deletes, because it can't be undone. They also decide the dates and names of files, and a copy that was cut off there can look like a finished one.
- "Compare folders" takes files with the same name, size and date for the same. If only the date is different, it reads both. It never deletes anything.
- Locked archives: ZIP opens with its password. Encrypted 7z and RAR files can't be opened here, and the app says so.
- Android stops long work after six hours a day. What was copied until then stays, the rest is still in its old place.
- Network folders and clouds only work through an app that offers them to Android. This app never goes online.
- "Clean up" looks which apps are installed, to find their APK files. That stays on the phone, as everything does.
- Apps in several parts: some games also have data files (OBB). Files can't put those in their place and says so before it installs. Files with a "toc.pb" inside are for developers and are refused.
- Android's own window for choosing a file can't be replaced by any app.
- Texts over 500 kB can only be read here. Old kinds of writing other than UTF-8 are guessed, and a text is not saved if one of its letters wouldn't fit.
- "Check for updates" in the settings opens the releases in your browser.

## Backups

"Backup" is in the menu of the first page. Choose a folder, and where its backup goes.

- Only from the first folder to the second. Files that you delete in the first one stay in the backup.
- The old version of a changed file goes to the bin of the phone or the card. USB drives and folders of other apps have no bin: there the app asks first, and the old version is gone for good.
- If a file is newer in the backup than in the original, it is left alone, unless you say otherwise.
- **Check after copying** reads every copy again and compares it with the original, after everything is copied. A wrong copy is removed and listed, with "Try again", and the version that was there before comes back. Android may answer from its memory instead of the drive, mostly with small backups. To be sure, take the drive out, put it in again, and use "Compare folders" on a few files. The switch is also in the settings, for normal copying.
- It never runs by itself. The list says when everything was in the backup for the last time.
- A copy to a USB drive that was cut off, for example because the drive was pulled out, can look newer than the original. It is then listed under "newer there". Let the app replace it.
- The locked folder can be backed up too. It stays encrypted.

## PDFs and pictures from strangers

A PDF or a picture can be made to attack the program that reads it, and a file manager can read everything on the phone. So Files draws the pages of PDFs, and the pictures in archives and in the locked folder, in a process of its own. Android gives that process no files, no network and no other apps, only the one file that is open. If it fails or hangs, the app goes on.

- Photos in HEIC are read by Android's own closed-off programs instead, as they can't be reached from there.
- The small pictures of photos and videos in the lists are still made by Android inside the app. Those of PDFs are not.
- PDFs: only for reading. No search or copying of text, no forms, no links. One with a password opens with another app.
- Moving pictures (GIF, WebP) stand still.
- Markdown: pictures in it are not loaded, and HTML is shown as text. Links open in your browser, only when you press them.

## The locked folder

It is a normal folder on your phone, `Files locked`, full of [age](https://age-encryption.org) files. The names of the files and of the folders they came from are encrypted as well.

- **If you forget the password, the files are lost.** Nobody can bring them back.
- The fingerprint is only a shortcut. If Android throws it away, for example after a new finger was added, the password still works.
- Others can see that the folder is there, how many files it has and how large they are. They can also delete it.
- "Lock away" encrypts a file, reads it back, compares it and only then deletes the original. Deleted data can sometimes be brought back from a storage by experts.
- Pictures, PDFs and texts in it are shown inside Files. Films, music and other files open in another app, which sees them for that time and could keep a copy.
- It locks itself a minute after you leave the app. While another app plays a film out of it, it stays open for up to three hours, or until you come back. No screenshots are possible while it is open.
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

No viewer for videos, and none for pictures on the phone: those open in the app you have for them. No SMB, SFTP, FTP or WebDAV, no clouds, no themes in color.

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

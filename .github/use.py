# Uses the release version on the emulator like a person: reads the screen, presses, types. The other tests run with the
# debug version, which is not made smaller, so they can't see if too much was taken out.
# python3 .github/use.py <apk> <folder with archives> <folder for the report>
import pathlib
import os
import re
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ElementTree
import zipfile

APP = "files.app"
PASSWORD = "correcthorse9"
apk, samples, report = (pathlib.Path(one) for one in sys.argv[1:4])
report.mkdir(parents=True, exist_ok=True)


def adb(*words, check=True):
    done = subprocess.run(["adb", *words], capture_output=True, timeout=120)
    if check and done.returncode:
        raise SystemExit(f"adb {' '.join(words)}: {done.stdout.decode()} {done.stderr.decode()}")
    return done.stdout.decode(errors="replace")


def shell(command, check=True):
    return adb("shell", command, check=check)


def screen():
    shell("uiautomator dump /data/local/tmp/screen.xml", check=False)
    text = shell("cat /data/local/tmp/screen.xml", check=False)
    try:
        return [one.attrib for one in ElementTree.fromstring(text).iter("node")]
    except ElementTree.ParseError:
        return []


def words(node):
    return [node.get("text", "").lower(), node.get("content-desc", "").lower()]


def middle(node):
    left, top, right, bottom = map(int, re.findall("[0-9]+", node["bounds"]))
    return (left + right) // 2, (top + bottom) // 2


def alive():
    if not shell(f"pidof {APP}", check=False).strip():
        raise SystemExit("The app has ended")


# scroll: it may be further down
def find(text, part=False, scroll=False, seconds=30):
    text = text.lower()
    end = time.time() + seconds
    while True:
        nodes = screen()
        for node in nodes:
            if any(text in one if part else text == one for one in words(node)):
                return node
        alive()
        if time.time() > end:
            raise SystemExit(f"Not there: {text}. On the screen: {[one for node in nodes for one in words(node) if one]}")
        if scroll:
            shell("input swipe 500 1500 500 800 300")
        time.sleep(0.5)


def tap(text, **more):
    print("tap", text, flush=True)
    x, y = middle(find(text, **more))
    shell(f"input tap {x} {y}")


def hold(text):
    print("hold", text, flush=True)
    x, y = middle(find(text))
    shell(f"input swipe {x} {y} {x} {y} 1200")


def fill(which, text):
    end = time.time() + 30
    while True:
        fields = [node for node in screen() if node.get("class") == "android.widget.EditText"]
        if len(fields) > which:
            break
        if time.time() > end:
            raise SystemExit(f"No field {which}")
        time.sleep(0.5)
    x, y = middle(fields[which])
    shell(f"input tap {x} {y}")
    time.sleep(1)
    shell(f"input text {text}")


def enter():
    shell("input keyevent 66")


def back():
    time.sleep(1)
    shell("input keyevent 4")


def start():
    shell(f"am start -W -n {APP}/.MainActivity")


# The locked folder closes by itself when the app is left
def unlock():
    if any(node.get("class") == "android.widget.EditText" for node in screen()):
        fill(0, PASSWORD)
        enter()


# times: how many films have begun by now
def film_plays(times):
    # The buttons go away while it plays, and come back with a tap
    end = time.time() + 30
    while True:
        seen = [one for node in screen() for one in words(node)]
        if any("can’t play" in one for one in seen):
            raise SystemExit("The film doesn't play")
        if any(one in ("play", "pause", "show the buttons") for one in seen):
            break
        if time.time() > end:
            raise SystemExit(f"The film has no page: {[one for one in seen if one]}")
    log = adb("logcat", "-d", check=False)
    if sum("requestAudioFocus() from uid" in line and f"callingPack={APP}" in line for line in log.splitlines()) < times:
        raise SystemExit("The film never began")


# Two pictures in turns, each for half a second: all red, all green
def moving_gif(to):
    side = 64

    def picture(color):
        # No packing: each dot has its own three bits, and the table is forgotten before it could grow
        bits = []
        for i in range(side * side):
            if i % 2 == 0:
                bits += [0, 0, 1]
            bits += [color, 0, 0]
        bits += [1, 0, 1]
        bits += [0] * (-len(bits) % 8)
        data = bytes(sum(bit << n for n, bit in enumerate(bits[i:i + 8])) for i in range(0, len(bits), 8))
        size = side.to_bytes(2, "little")
        parts = b"".join(bytes([len(data[i:i + 255])]) + data[i:i + 255] for i in range(0, len(data), 255))
        return bytes([0x21, 0xF9, 4, 4, 50, 0, 0, 0, 0x2C, 0, 0, 0, 0]) + size + size + bytes([0, 2]) + parts + bytes([0])

    size = side.to_bytes(2, "little")
    head = b"GIF89a" + size + size + bytes([0x91, 0, 0]) + bytes([220, 20, 20, 20, 200, 20, 0, 0, 0, 0, 0, 0])
    again = bytes([0x21, 0xFF, 11]) + b"NETSCAPE2.0" + bytes([3, 1, 0, 0, 0])
    pathlib.Path("moving.gif").write_bytes(head + again + picture(0) + picture(1) + bytes([0x3B]))
    adb("push", "moving.gif", to)


# The dot in the middle of the screen
def middle_color():
    raw = subprocess.run(["adb", "exec-out", "screencap"], capture_output=True, check=True).stdout
    width, height = (int.from_bytes(raw[i:i + 4], "little") for i in (0, 4))
    start = len(raw) - width * height * 4 + (height // 2 * width + width // 2) * 4
    return tuple(raw[start:start + 3])


# An app in two parts, the second one for a language, as in a real XAPK
def app_in_parts(to):
    sdk = pathlib.Path(os.environ["ANDROID_HOME"])
    tools = sorted(one for one in (sdk / "build-tools").iterdir() if one.name[0].isdigit())[-1]
    platform = sorted((sdk / "platforms").glob("android-3*/android.jar"))[-1]
    folder = pathlib.Path(tempfile.mkdtemp())
    parts = {
        "base.apk": '<application android:hasCode="false" android:label="Parts"/>',
        "config.fi.apk": '<application android:hasCode="false"/>',
    }
    with zipfile.ZipFile(to, "w") as archive:
        for name, inside in parts.items():
            split = ' split="config.fi"' if name != "base.apk" else ""
            manifest = folder / "AndroidManifest.xml"
            manifest.write_text(
                f'<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="files.parts"{split} android:versionCode="1">'
                f'<uses-sdk android:minSdkVersion="30" android:targetSdkVersion="36"/>{inside}</manifest>'
            )
            made = folder / name
            subprocess.run([tools / "aapt2", "link", "--manifest", manifest, "-I", platform, "-o", made], check=True)
            key = pathlib.Path.home() / ".android/debug.keystore"
            subprocess.run([tools / "apksigner", "sign", "--ks", key, "--ks-pass", "pass:android", made], check=True)
            archive.write(made, name)


# Three pages, each with its number in large letters
def pdf(to, pages=3):
    things = ["<< /Type /Catalog /Pages 2 0 R >>", None, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>"]
    kids = []
    for i in range(pages):
        text = f"BT /F1 90 Tf 60 400 Td (Page {i + 1}) Tj ET"
        kids.append(f"{len(things) + 1} 0 R")
        things.append(f"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 420 594] /Resources << /Font << /F1 3 0 R >> >> /Contents {len(things) + 2} 0 R >>")
        things.append(f"<< /Length {len(text)} >>\nstream\n{text}\nendstream")
    things[1] = f"<< /Type /Pages /Kids [{' '.join(kids)}] /Count {pages} >>"
    out = b"%PDF-1.4\n"
    places = []
    for i, thing in enumerate(things):
        places.append(len(out))
        out += f"{i + 1} 0 obj\n{thing}\nendobj\n".encode()
    table = len(out)
    out += f"xref\n0 {len(things) + 1}\n0000000000 65535 f \n".encode()
    for place in places:
        out += f"{place:010} 00000 n \n".encode()
    out += f"trailer\n<< /Size {len(things) + 1} /Root 1 0 R >>\nstartxref\n{table}\n%%EOF\n".encode()
    pathlib.Path(to).write_bytes(out)


def use():
    adb("install", "-r", str(apk))
    shell(f"appops set {APP} MANAGE_EXTERNAL_STORAGE allow")
    shell("mkdir -p /sdcard/Documents")
    shell("echo 'Dear Anna' > /sdcard/Documents/letter.txt")
    shell("echo 'secret' > /sdcard/Documents/diary.txt")
    shell("screencap -p /sdcard/Documents/picture.png")
    for name in ("new.rar", "a.tar.xz", "photo.jpg"):
        adb("push", str(samples / name), f"/sdcard/Documents/{name}")
    adb("push", str(apk), "/sdcard/Download/own.apk")
    made = pathlib.Path(tempfile.mkdtemp())
    pdf(made / "paper.pdf")
    (made / "plan.md").write_text("# Our plan\n\nBuy **milk** &amp; bread\n")
    shell("mkdir -p /sdcard/Read /sdcard/Other")
    for name in ("paper.pdf", "plan.md"):
        adb("push", str(made / name), f"/sdcard/Read/{name}")
    shell("mkdir -p /sdcard/Keep /sdcard/Safe")
    shell("echo 'given' > /sdcard/Documents/given.txt")
    shell("content call --uri content://media --method scan_volume --arg external_primary", check=False)
    parts = pathlib.Path(tempfile.mkdtemp()) / "parts.xapk"
    app_in_parts(parts)
    adb("push", str(parts), "/sdcard/parts.xapk")
    shell(f"appops set {APP} REQUEST_INSTALL_PACKAGES allow")
    start()

    print("== Folders and texts", flush=True)
    tap("Documents")
    tap("letter.txt")
    find("Dear Anna", part=True)
    back()

    print("== Archives", flush=True)
    tap("new.rar")
    find("test.bin")
    back()
    tap("a.tar.xz")
    find("Äiti")
    back()
    hold("letter.txt")
    tap("Menu")
    tap("Compress")
    tap("7z")
    enter_or_press("Compress")
    find("letter.7z is ready")
    # It is still selected
    back()
    tap("letter.7z")
    find("letter.txt")
    back()

    print("== Changing a ZIP file", flush=True)
    hold("letter.txt")
    tap("Menu")
    tap("Compress")
    enter_or_press("Compress")
    find("letter.zip is ready")
    # It is still selected
    back()
    tap("letter.zip")
    find("letter.txt")
    tap("New")
    tap("Add files")
    tap("given.txt", scroll=True)
    tap("Add 1")
    find("1 added to letter.zip")
    hold("letter.txt")
    tap("Delete")
    find("1 deleted from letter.zip")
    inside = shell("unzip -l /sdcard/Documents/letter.zip")
    if "given.txt" not in inside or "letter.txt" in inside or shell("unzip -p /sdcard/Documents/letter.zip given.txt").strip() != "given":
        raise SystemExit("letter.zip is not what it should be: " + inside)
    back()

    print("== Checksum files", flush=True)
    hold("given.txt")
    tap("Menu")
    tap("Make checksum file", scroll=True)
    find("given.txt.sha256 is ready, with 1 file")
    checked = shell("cd /sdcard/Documents && sha256sum -c given.txt.sha256")
    if "given.txt: OK" not in checked:
        raise SystemExit("sha256sum doesn't like the list: " + checked)
    shell("cd /sdcard/Documents && echo one > changed.txt && sha512sum given.txt changed.txt > SHA512SUMS && echo more >> changed.txt")
    back()
    tap("Documents")
    tap("SHA512SUMS", scroll=True)
    find("1 file is good")
    find("1 file is not what the list says")
    back()
    shell("cd /sdcard/Documents && rm changed.txt SHA512SUMS given.txt.sha256")

    print("== Locked folder", flush=True)
    back()
    tap("Menu")
    tap("Settings")
    tap("Licences", scroll=True)
    tap("Close")
    shell("input swipe 500 700 500 1700 200")
    shell("input swipe 500 700 500 1700 200")
    tap("Locked folder", scroll=True)
    fill(0, PASSWORD)
    fill(1, PASSWORD)
    enter()
    find("Nothing locked away", seconds=60)
    back()
    back()
    tap("Documents")
    hold("diary.txt")
    tap("Menu")
    tap("Lock away")
    tap("Lock away")
    find("1 locked away")
    if "diary.txt" in shell("ls /sdcard/Documents"):
        raise SystemExit("diary.txt is still there")
    # Everything new, so the password must open what is on the storage
    shell(f"am force-stop {APP}")
    start()
    tap("Locked folder")
    fill(0, PASSWORD)
    enter()
    hold("diary.txt")
    tap("Take out")
    tap("Take out here")
    find("1 taken out")
    if shell("cat /sdcard/diary.txt").strip() != "secret":
        raise SystemExit("diary.txt is not what it was")
    back()

    print("== Tools", flush=True)
    tap("Menu")
    tap("Used space")
    tap("Duplicates")
    find("No duplicates")
    back()
    back()
    tap("Recent")
    find("letter.txt")

    print("== Clean up", flush=True)
    tap("Menu")
    tap("Used space")
    tap("Clean up", scroll=True)
    tap("Installed apps")
    find("own.apk")
    tap("Empty folders")
    back()
    back()

    print("== Backup", flush=True)
    tap("Folders")
    tap("Menu")
    tap("Backup")
    tap("New backup")
    tap("Documents")
    tap("Back up this folder")
    tap("Keep")
    tap("Back up here")
    tap("Continue")
    tap("Back up")
    find("Everything is backed up", seconds=60)
    if shell("cat /sdcard/Keep/letter.txt").strip() != "Dear Anna":
        raise SystemExit("letter.txt is not in the backup")
    back()

    print("== Encrypted backup", flush=True)
    tap("New")
    tap("New backup")
    tap("Documents")
    tap("Back up this folder")
    tap("Safe", scroll=True)
    tap("Back up here")
    tap("Encrypted")
    fill(0, PASSWORD)
    fill(1, PASSWORD)
    enter()
    find("Encrypted. The names can be read.", seconds=60)
    tap("Back up")
    find("Everything is backed up", seconds=90)
    if not shell("head -c 21 /sdcard/Safe/letter.txt.age").startswith("age-encryption.org/v1"):
        raise SystemExit("letter.txt is not encrypted")
    if "files-backup-key.age" not in shell("ls /sdcard/Safe"):
        raise SystemExit("The key is not in the backup")
    back()
    back()

    print("== Lock away from another app", flush=True)
    number = re.search("_id=([0-9]+)", shell("content query --uri content://media/external/file --projection _id --where \"_display_name='given.txt'\""))
    if not number:
        raise SystemExit("Android's index doesn't know given.txt")
    shell(f"am start -W -n {APP}/.LockAwayActivity -a android.intent.action.SEND -t text/plain --eu android.intent.extra.STREAM content://media/external/file/{number[1]}")
    if any("password" in one for node in screen() for one in words(node)):
        fill(0, PASSWORD)
        enter()
    find("Lock away 1 thing?")
    enter_or_press("Lock away")
    find("1 locked away")
    time.sleep(4)

    print("== Text from another app", flush=True)
    shell(f"am start -W -n {APP}/.OutsideActivity -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT 'Hello from the web'")
    tap("Save here")
    time.sleep(3)
    if shell("cat '/sdcard/Hello from the web.txt'").strip() != "Hello from the web":
        raise SystemExit("The shared text is not saved")

    print("== Shortcuts", flush=True)
    shell(f"am start -W -n {APP}/.MainActivity --es page recent")
    find("letter.txt")
    if "page:search" not in shell(f"dumpsys shortcut {APP}"):
        raise SystemExit("No shortcuts")

    print("== Details, and a photo without its location", flush=True)
    tap("Folders")
    tap("Download", scroll=True)
    hold("own.apk")
    tap("Menu")
    tap("Details")
    find("The same version")
    find("Fingerprint of the maker (SHA-256)", scroll=True)
    back()
    back()
    back()
    tap("Documents", scroll=True)
    hold("photo.jpg")
    tap("Menu")
    tap("Share without location")
    time.sleep(4)
    copies = shell(f"find /sdcard/Android/data/{APP}/cache/opened -name photo.jpg").split()
    if len(copies) != 1:
        raise SystemExit(f"No copy without location: {copies}")
    folder = pathlib.Path(tempfile.mkdtemp())
    adb("pull", copies[0], str(folder / "photo.jpg"))
    # The tag for the directory with the location, as both kinds of numbers write it
    clean = (folder / "photo.jpg").read_bytes()
    if clean[:2] != b"\xff\xd8" or b"Camera 7" not in clean or b"\x88\x25" in clean[:2000] or b"\x25\x88" in clean[:2000]:
        raise SystemExit("The copy is not what it should be")
    back()
    back()
    back()
    start()

    print("== App in parts", flush=True)
    tap("Folders")
    tap("parts.xapk", scroll=True)
    tap("Install")
    # Android asks by itself
    find("Parts")
    tap("Install")
    find("The app is installed", seconds=60)
    if shell("pm path files.parts").count("package:") != 2:
        raise SystemExit("Not both parts are there")

    print("== PDF and Markdown", flush=True)
    shell("cp /sdcard/Read/paper.pdf /sdcard/Read/secret.pdf")
    shell("cp /sdcard/Documents/picture.png /sdcard/Read/secret.png")
    start()
    tap("Read", scroll=True)
    tap("paper.pdf")
    find("Page 1 of 3")
    if not re.search("u[0-9]+_a?i[0-9]+ .*:pages", shell("ps -A -o USER,NAME")):
        raise SystemExit("The pages are not drawn in a process without rights")
    tap("Menu")
    tap("Go to page")
    fill(0, "3")
    enter()
    find("Page 3 of 3")
    (report / "pdf.png").write_bytes(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)
    tap("Menu")
    tap("Text of this page")
    find("Page 3", part=True)
    find("Copy all")
    back()
    tap("Menu")
    tap("Print")
    end = time.time() + 40
    while "com.android.printspooler" not in shell("dumpsys activity activities | grep -i resumed"):
        if time.time() > end:
            raise SystemExit("Android's print page doesn't open")
        time.sleep(1)
    time.sleep(6)
    (report / "print.png").write_bytes(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)
    back()
    find("Page 3 of 3")
    back()
    tap("plan.md")
    find("Our plan")
    find("Buy milk & bread")
    back()

    print("== Locked pictures", flush=True)
    hold("secret.pdf")
    tap("secret.png")
    tap("Menu")
    tap("Lock away")
    time.sleep(2)
    unlock()
    enter_or_press("Lock away")
    find("2 locked away")
    shell(f"am start -W -n {APP}/.MainActivity --es page locked")
    time.sleep(2)
    unlock()
    tap("secret.pdf")
    find("Page 1 of 3")
    back()
    tap("secret.png")
    time.sleep(3)
    # The name is on the row above too, so count: once as the title, once as the picture
    if sum("secret.png" in words(node) for node in screen()) < 2:
        raise SystemExit("The locked picture is not drawn")
    back()
    back()

    print("== Moving picture", flush=True)
    moving_gif("/sdcard/Read/moving.gif")
    start()
    tap("Read", scroll=True)
    tap("moving.gif")
    find("Favorite")
    colors = set()
    end = time.time() + 20
    while time.time() < end and not (any(c[0] > 150 > c[1] for c in colors) and any(c[1] > 150 > c[0] for c in colors)):
        colors.add(middle_color())
        time.sleep(0.2)
    else:
        if time.time() >= end:
            raise SystemExit(f"The GIF stands still: {colors}")
    tap("Delete")
    find("Undo")
    if "moving.gif" in shell("ls /sdcard/Read"):
        raise SystemExit("moving.gif is still there")
    back()

    print("== Locked film", flush=True)
    shell("screenrecord --time-limit 3 --size 480x800 /sdcard/Read/secret.mp4")
    start()
    tap("Read", scroll=True)
    # A normal film opens inside too
    tap("secret.mp4")
    film_plays(1)
    back()
    hold("secret.mp4")
    tap("Menu")
    tap("Lock away")
    time.sleep(2)
    unlock()
    enter_or_press("Lock away")
    find("1 locked away")
    shell(f"am start -W -n {APP}/.MainActivity --es page locked")
    time.sleep(2)
    unlock()
    tap("secret.mp4")
    film_plays(2)
    # Left for a moment: the password is needed again
    shell("input keyevent KEYCODE_HOME")
    time.sleep(3)
    start()
    time.sleep(3)
    if not any(node.get("class") == "android.widget.EditText" for node in screen()):
        raise SystemExit("The locked folder is still open")
    back()

    print("== Folders stay open", flush=True)
    tap("Menu")
    tap("Settings")
    tap("Open where I left off", scroll=True)
    back()
    tap("Read", scroll=True)
    tap("Menu")
    tap("New tab")
    tap("Other", scroll=True)
    time.sleep(2)
    shell(f"am force-stop {APP}")
    start()
    find("Other")
    tap("Read")
    find("paper.pdf")
    back()
    back()
    back()
    start()

    print("== Shizuku and root", flush=True)
    tap("Menu")
    tap("Settings")
    tap("Use Shizuku", scroll=True)
    find("Shizuku is not installed")
    tap("Use root", scroll=True)
    time.sleep(5)
    alive()


def enter_or_press(text):
    # The title of the box has the same words, the button is below it
    nodes = [node for node in screen() if text.lower() in words(node)]
    x, y = middle(max(nodes, key=lambda node: middle(node)[1]))
    shell(f"input tap {x} {y}")


shell("logcat -c", check=False)
good = False
try:
    use()
    good = True
finally:
    log = adb("logcat", "-d", check=False)
    (report / "log.txt").write_text(log, encoding="utf-8")
    (report / "screen.png").write_bytes(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)
    crashes = [line for line in log.splitlines() if "AndroidRuntime" in line and " E " in line]
    print("\n".join(crashes[:60]))
if crashes:
    raise SystemExit("It crashed")
print("All of it worked")

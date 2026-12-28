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


def use():
    adb("install", "-r", str(apk))
    shell(f"appops set {APP} MANAGE_EXTERNAL_STORAGE allow")
    shell("mkdir -p /sdcard/Documents")
    shell("echo 'Dear Anna' > /sdcard/Documents/letter.txt")
    shell("echo 'secret' > /sdcard/Documents/diary.txt")
    shell("screencap -p /sdcard/Documents/picture.png")
    for name in ("new.rar", "a.tar.xz"):
        adb("push", str(samples / name), f"/sdcard/Documents/{name}")
    adb("push", str(apk), "/sdcard/Download/own.apk")
    shell("mkdir -p /sdcard/Keep")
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
    tap("letter.7z")
    find("letter.txt")
    back()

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
    tap("Phone")
    tap("Keep")
    tap("Back up here")
    tap("Back up")
    find("Everything is backed up", seconds=60)
    if shell("cat /sdcard/Keep/letter.txt").strip() != "Dear Anna":
        raise SystemExit("letter.txt is not in the backup")
    back()
    back()

    print("== Lock away from another app", flush=True)
    number = re.search("_id=([0-9]+)", shell("content query --uri content://media/external/file --projection _id --where \"_display_name='given.txt'\""))
    if not number:
        raise SystemExit("Android's index doesn't know given.txt")
    shell(f"am start -W -n {APP}/.LockAwayActivity -a android.intent.action.SEND -t text/plain --eu android.intent.extra.STREAM content://media/external/file/{number[1]}")
    # Closed again, as the app was not left for a minute it may still be open
    if any("password" in one for node in screen() for one in words(node)):
        fill(0, PASSWORD)
        enter()
    find("Lock away 1 thing?")
    enter_or_press("Lock away")
    find("1 locked away")
    time.sleep(4)

    print("== Shortcuts", flush=True)
    shell(f"am start -W -n {APP}/.MainActivity --es page recent")
    find("letter.txt")
    if "page:search" not in shell(f"dumpsys shortcut {APP}"):
        raise SystemExit("No shortcuts")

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

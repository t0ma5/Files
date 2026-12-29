# Archives for the tests on the emulator. Nobody but WinRAR can make RAR files, so they come from the tests of libarchive.
# Runs on GitHub: python3 .github/samples.py <folder>
import binascii
import importlib.util
import io
import pathlib
import sys
import tarfile
import time
import urllib.request

# v3.8.12. A commit, so the files can't change.
COMMIT = "68acf70c1fb6e490e45bbd0c29590945c29a069d"
NAMES = {
    "test_read_format_rar.rar": "old.rar",
    "test_read_format_rar5_compressed.rar": "new.rar",
    "test_read_format_rar4_encrypted.rar": "encrypted-old.rar",
    "test_read_format_rar5_encrypted.rar": "encrypted-new.rar",
    "test_read_format_7zip_encryption.7z": "encrypted.7z",
}


def fetch(url):
    # The server is busy now and then
    for wait in (2, 5, 15, 30, 60, None):
        try:
            return urllib.request.urlopen(url, timeout=60).read()
        except OSError:
            if wait is None:
                raise
            time.sleep(wait)


to = pathlib.Path(sys.argv[1])
to.mkdir(parents=True, exist_ok=True)

# A photo as many phones make it
if importlib.util.find_spec("pillow_heif"):
    from PIL import Image
    import pillow_heif

    details = Image.Exif()
    details[0x0110] = "Camera 7"
    details.get_ifd(0x8769)[0x9003] = "2026:07:14 15:30:12"
    details.get_ifd(0x8825).update({1: "N", 2: (60.0, 10.0, 11.64), 3: "E", 4: (24.0, 56.0, 18.24)})
    Image.new("RGB", (400, 300), (30, 90, 160)).save(to / "photo.jpg", exif=details, quality=90)
    pillow_heif.from_pillow(Image.new("RGB", (800, 400), (220, 30, 30))).save(to / "photo.heic", quality=80)
for name, short in NAMES.items():
    url = f"https://raw.githubusercontent.com/libarchive/libarchive/{COMMIT}/libarchive/test/{name}.uu"
    lines = fetch(url).splitlines()
    start = next(i for i, line in enumerate(lines) if line.startswith(b"begin "))
    data = b""
    for line in lines[start + 1:]:
        if line.strip() == b"end":
            break
        try:
            data += binascii.a2b_uu(line)
        except binascii.Error:
            # Some programs fill the last line up
            data += binascii.a2b_uu(line[: (((line[0] - 32) & 63) * 4 + 5) // 3])
    (to / short).write_bytes(data)

for ending, kind in {"xz": "w:xz", "bz2": "w:bz2"}.items():
    with tarfile.open(to / f"a.tar.{ending}", kind) as archive:
        for path, text in {"Äiti/one.txt": "1", "../evil.txt": "x"}.items():
            about = tarfile.TarInfo(path)
            about.size = len(text)
            archive.addfile(about, io.BytesIO(text.encode()))

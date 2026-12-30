## New in VERSION

1. **Compare a checksum without a wrong alarm**: paste it as the download page shows it, such as `sha256:ab12…`, a line with the name of the file, or a whole list. Before, only the bare checksum was understood, and a good file was called "not the same". It is in "Details" of a file, under "Work out checksums".
2. **SHA-512** is there too. Large files are read once instead of three times, and you see how far it is and can cancel.
3. **Check a checksum file**: tap `SHA256SUMS` or `file.iso.sha256`, and Files shows which files are good, different, not readable or not here.
4. **Make a checksum file**: select a folder or some files, then "Make checksum file" in the menu. Useful before you copy to a drive. `sha256sum` on a computer understands it too.

For Android 11 and up, phones with arm64. Installs over the version before.

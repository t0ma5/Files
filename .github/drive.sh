#!/bin/sh
# Gives the virtual phone a FAT drive, as a USB stick has. Before the tests begin: Android ends every app that uses the storage at that moment.
set -e
adb shell sm set-virtual-disk true
disk=""
for i in $(seq 60); do
  disk=$(adb shell sm list-disks | tr -d '\r' | grep '^disk:' | head -n 1 || true)
  [ -n "$disk" ] && break
  sleep 1
done
[ -n "$disk" ] || { echo "No disk"; exit 1; }
adb shell sm partition "$disk" public
for i in $(seq 60); do
  if adb shell sm list-volumes public | grep -q ' mounted '; then
    adb shell sm list-volumes public
    adb shell cat /proc/mounts | grep media_rw || true
    # The phone's own storage comes back a moment later
    until adb shell ls /sdcard/ >/dev/null 2>&1; do sleep 1; done
    exit 0
  fi
  sleep 1
done
adb shell sm list-volumes all
exit 1

# Security

## Reporting a problem

Please report security problems privately, not in a public issue: use GitHub's
[private vulnerability reporting](../../security/advisories/new) for this repository, or write to
hello@merrimentlabs.com. Say what you found, how to reproduce it, and which version (Settings,
About) you tested. You will get an answer as soon as I can manage; this is a one-person project.

## What is in scope

Bookmend erases and writes USB drives, so the surface that matters most is what can make it
write, and what it writes:

- The update check. Apart from Google's download server, Bookmend contacts one address:
  `https://api.github.com/repos/jessejamesjohnston/bookmend/releases/latest`, an unauthenticated
  GET with no redirects followed, only when the person selects Check for updates or has turned on
  the weekly check (off by default) and its notification could be shown. Connecting and each read
  time out after 15 seconds, a 30-second deadline from the start is checked between reads of the
  answer's body, and at most 64 KB of it is read. There is no hard total. It reads only the release's tag to compare versions. The release
  page opens only when the person chooses View release (or the weekly notification); its address
  is built from the repository's own, never taken from the answer, and nothing is downloaded or
  installed.
- The images it writes. They come only from Google's public recovery catalogs on
  `dl.google.com`, and an entry pointing at any other host is dropped (`ImageHost`). Every
  catalog and image request goes through `ImageHost.connect`, which follows a redirect only to that same host and
  refuses any other before contacting it. Each
  download is checked against the checksum the catalog publishes before the write is reported as
  good (an entry published without one is refused before anything is downloaded), and every
  written byte is read back. A file the person picks instead is written only if it is shaped like
  a recovery image (`RecoveryImageFormat`: a GPT disk image, or a zip whose first `.bin` is one),
  checked when it is picked and again before the first sector is written. That shape is all the
  app can prove about a picked file, and the finished screen says no more than that. The drive is
  read back and compared with the bytes that were read, so a raw image must also give exactly the
  bytes its file reports, or the write stops; for a file that reports no size, the screen says the
  app can't tell it read all of it.
- `MainActivity`, which is exported because the launcher and the USB attach intent start it, and
  `ArriveActivity`, which is exported because Continue On starts it and which only passes two extras
  on to `MainActivity`: a device family and a catalog key. `MainActivity` reads the same two from
  any app that starts it. The key is only looked up in the filtered catalog, so it cannot name an
  image of its own. A handoff that arrives while a drive is being written is ignored.
- The USB attach filter, which matches USB mass storage only. Nothing is written until the
  person picks a drive, Android grants access to it, and the erase is confirmed: by a finished
  hold, or, when a setting that changes how touch works is on, by a button and then a dialog
  that names the drive, whose Cancel has the focus. Those settings are touch exploration;
  TalkBack (Google's or Samsung's), Switch Access, Voice Access and Samsung's Universal Switch;
  any accessibility service that asks for touch exploration or can perform gestures; dwell click
  (autoclick), including a device that won't say whether it is on; and a longer time to take
  action. The hold has no instant action.
  Reading a drive's size beforehand, with or without a tap, sends only READ CAPACITY; like the
  tap's read, the read without a tap claims the drive's USB interface for that moment, so a drive
  Android had mounted is taken from the system while it is read. That
  confirmation makes a permission (`WriteGrant`) that is kept in memory only and taken
  by one write or erase screen. The permission names the drive, not only its USB path: its vendor
  and product ids, its serial number when Android gives one, and the size the drive step read.
  Every open of a drive for writing or erasing (the first write, that screen's "Try again" after
  a failed check, its reset erase after "Stop and erase", and Erase a USB drive) goes through one
  check (`ConfirmedDrive`): the drive must never have been unplugged since the hold, whatever
  serial it reports, and the device at that path now must match. This rests on Android
  reporting the unplug: a drive swapped for a twin (same vendor, product, size and, if any,
  serial) before Android's unplug broadcast arrives can't be told apart. Unplugging the drive
  withdraws "Try again"; any other drive, or the same one plugged back in, needs a new hold on the
  drive step, where it is named. A screen Android rebuilds after closing Bookmend in the
  background has no permission, so it asks again instead of writing.
- The port reset, the one native code in the app (`src/main/jni/usbfs.c`, built with the NDK, no
  C++ runtime and no library). Some fast drives that the system ran in USB Attached SCSI mode
  stop answering the Bulk-Only protocol after the system lets go, until their port is reset, and
  Android's API offers apps no reset. The file issues exactly three usbfs requests on the
  descriptor of the connection Android opened for the app (`UsbDeviceConnection.getFileDescriptor`):
  release the interface without handing it back to the system's driver, reset the port, and claim
  the interface again, as libusb does. It opens and closes no descriptor, returns the kernel's
  errno, and a test checks it can issue no other request. The Kotlin side refuses a negative
  descriptor or an interface number outside a byte before anything reaches the kernel.
  - A reset is made only on a drive the person selected: a tap on its card, or the write or
    erase open of the drive they confirmed, never at launch, on plug-in or on a size read the app
    starts on its own (Android allows no access before the person grants it, and a reset takes the
    drive from the system, which may be using it). Only a drive with a UAS setting is reset, and
    it is reset before its first command; a reset that is refused or fails falls back to the path
    every other drive takes. A drive with a UAS setting isn't opened at all until it is selected.
    The descriptor belongs to that one device, so no other USB device can be reset.
  - Every open for writing or erasing checks the device at the held path again after connecting,
    since the open may have reset the port. A drive that came back as another device is an
    unplug Android reports, which refuses the open; nothing is written.
- The USB transport (`BotDevice`), which speaks to the drive. It is as tolerant of drives that
  bend the protocol as a mainstream operating system, only where tolerance can't cause a wrong
  write. Every connection's first command is READ CAPACITY: the transport refuses any other
  first command, and the status rules below rest on that.
  - A drive's status signature is learned only from a status that passes every other check
    (its own command's tag, a known status code), and required unchanged afterwards, as Linux
    does. A residue larger than the command's data is clamped, as Linux does.
  - A status carrying another command's tag is accepted only once the connection has completed
    a data-in phase in step (READ CAPACITY's own), only when it is the one status owed, only
    with the standard signature until one is learned, and only when the rest of it is well
    formed. The transport never sends a command before the last one's status is read, so such a
    status can only be that command's.
  - A command that fails in a way that may leave bytes in the pipes (a transfer that failed, a
    status that made no sense) is followed by the class's reset recovery: the drive's side of
    both pipes is reset, and then the phone's, by selecting the interface again, so the next
    command, on this connection or the next, starts clean. If that fails, two statuses are owed
    and a mismatched tag is refused, so a leftover status is never taken for a later command's.
  - A drive whose sectors aren't 512 bytes is refused, since a recovery image laid out for
    512-byte sectors couldn't start from it.
  - After a write, the drive is asked to flush its cache (waiting up to a minute) before the
    write is checked or called done. Only a medium or hardware error on that flush fails the
    write; a drive that answers that the command doesn't apply has its write checked by reading
    it back, as every write is. A flush that didn't complete (a stall, no answer, UNIT
    ATTENTION) is asked once more; if that isn't confirmed either, the write is still checked,
    and the done screen says the drive didn't confirm it finished saving and to wait a few
    seconds before unplugging it.
- `KeepAliveService`, the foreground service that holds the write, declared `exported="false"`.
- One exported component that an AndroidX library adds to the merged manifest: the profile
  installer's `ProfileInstallReceiver`, which requires `android.permission.DUMP`, a permission
  only the system and `adb` hold.
- Links the app hands to your browser (Settings, About): fixed https pages.
- Backups: none. Backup is off and the backup rules include nothing.

## Supported versions

Only the latest release gets fixes.

# Changelog

All notable changes to Bookmend are recorded here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions follow the app's
`versionName`. Builds made before 0.1.0 were private tests and were not published.

## [0.1.5] - 2027-01-01

### Added

- With a mouse or trackpad, resting the pointer on a button that has no words shows its name, with its keyboard shortcut
  when a keyboard is in use: Back, Start over, Settings, More options and Close.

### Changed

- Messages, settings and help lines are shorter and plainer. Nothing they describe has changed.
- Before an erase, Bookmend says you'll lose the files on the drive, and that recovery tools could still find some. It
  said everything is erased, but an erase clears the start and the end of the drive, not all of it.
- The recovery keys for a Chromebook tablet have a line of their own.
- With no email app on the device, Contact copies the address and says so. With no browser, a link says which page
  it couldn't open.
- In the dark theme, cards stand out more from the page.
- Outlined buttons, and the cards you choose a device, a version or a drive from, have an edge you can see.
- The back arrow stays in one place on every page, Settings included, and one page follows another with a shorter,
  calmer slide. Nothing slides when Android's animations are off.

### Fixed

- On some devices, Googlebooks with Google's Cadence among them, Bookmend took a window tool for an accessibility tool and
  asked for two taps instead of a hold before it erased a drive. Now it asks for the hold, and keeps the button and its
  question for people whose accessibility tool changes how touch works.
- Holding to erase takes the whole hold with Android's animations turned off or sped up; it could count a tap. A second
  press starts from the beginning.
- With two drives plugged in, a size read that ends late can't change which drive is about to be erased.
- After Android closes the app on the drive step, Bookmend finds the chosen version again, offers Try again when it
  can't, or goes back to the models. Before, holding to erase did nothing.
- The erase sheet and the erase screen scroll when the window is short or the text is large.
- When a drive fails to confirm that it saved everything and gives no readable reason, Bookmend says so.
- A choice sent from another device that couldn't load no longer takes over a later choice.
- The model list goes back to the search when the model it had open is no longer in the list.
- A drive that reports its errors in the newer of the two standard layouts has them read correctly.
- No page jumps up or down as Settings opens or closes.
- A model found by its hardware ID opens once, not again after Back and a rotation.
- Back from a notice gives the keyboard to the row that opened it.
- Closing a message with the keyboard returns to the row that asked for it, not always to the updates row.
- A new version found just as notifications are turned off is announced later, not counted as announced.
- The words on the hold button can be read all the way through the hold.
- The open-source notices open without a pause.
- A license opens at its top, and Back returns to its row in the list. Both could land somewhere in the middle.
- Turning off the weekly update check while one is running no longer lets that check show a notification.

## [0.1.4] - 2026-12-26

### Fixed

- Continue On (Android 17): sending your model choice to a device where Bookmend was already open also
  opened Bookmend's GitHub page in the browser, on top of the app. Now only Bookmend opens, on that
  choice. A device without Bookmend still gets the page. Update Bookmend on both devices: an older
  version doesn't take a choice from this one.
- If the file picker or a web page was open over Bookmend when a choice arrived, a second Bookmend
  window opened, which didn't know about a drive being written in the first. Now the choice goes to
  the window that is already open, and the picker or page closes. During a write the choice is
  ignored, as before.

## [0.1.3] - 2026-12-23

### Added

- When a write leaves a drive that needs erasing and nothing could tell you, because notifications are
  off or Android closed Bookmend during it, Bookmend says so the next time you open it, once, and
  offers Erase a USB drive.

### Changed

- While a drive is being written or checked, the percentage is the largest thing on the screen, with
  the time left under the bar. In a wide window it is larger still, so a write that takes minutes can
  be followed from across the room. A phone on its side keeps both on one line, above the button that
  stops the write.
- The write screen says "You can use other apps, and it keeps going". It said you can leave Bookmend,
  but swiping Bookmend out of Recents stops the write.

### Fixed

- Swiping Bookmend out of Recents during a write stopped the write, but its notification stayed and
  went on saying the drive was being written. Now it says the write is stopping, goes away once the
  write has stopped, and one notification says what the drive holds: nothing, a part of the image to
  erase before you use the drive, or the finished image with its check skipped. The same goes when
  Android closes the screen to free memory.
- If you start a second drive while the first write is still stopping, each keeps its own
  notification, and neither ends the other's.
- A download that arrives damaged says so, instead of blaming the drive.
- A download that fails part way through a write, damaged or lost, says that the drive may be partly
  written and offers Erase a USB drive.
- After a stop or an unplug, "may be partly written" appears only once some of the image was sent to
  the drive. Before, it also appeared while the write was still waiting for its first bytes. A picked
  file that can't be read before any of it was sent says that nothing was written.
- After notifications are allowed from the keyboard, focus lands on the Check weekly switch in
  Settings, or on the write's own button on the write screen, instead of on nothing.

## [0.1.2] - 2026-12-14

### Changed

- Every button with words on it is drawn at least 48 dp tall, as tall as the area that answers a
  tap. Buttons were drawn 40 dp tall.
- On the Device step, the Chromebook and Googlebook cards sit 8 dp apart, closer than before.
- In a wide window, the step label at the top (Device, then Drive) starts where the step's own
  content starts, on the Device step, the Chromebook search and the Drive step.
- On the write screen, when Bookmend's notifications are off and Android would still ask, the note
  offers Allow notifications, which asks again, as the updates row in Settings already did. It
  offers Open Settings once Android won't ask.
- Open-source notices says "Tap any to read its license".

### Fixed

- A hold to erase ends as soon as focus leaves the button (Tab to Cancel, for example) or
  Bookmend's window loses focus.
- A picked image file that gives no bytes when the write starts (a cloud file that comes back
  empty, for example) is refused with "Can't use that file", and nothing is sent to the drive.
  Before, a file with no stated size was reported as written, and one with a stated size was
  reported as possibly partly written, with an erase offered.
- After writing a ChromeOS Flex installer, the finished screen no longer shows the Chromebook
  recovery keys. Flex installs on a PC or a Mac, which has no such keys.
- When one of Google's catalogs can't be loaded, the shorter model list is not kept: choosing the
  family again loads every catalog again, instead of showing the short list until Bookmend is
  closed.
- The keyboard focus ring on full-width rows (Settings rows, the updates row, models in the list
  and the matches of a model name search) is drawn inside the row, so it is no longer cut off.
- The result of Erase a USB drive is announced by screen readers such as TalkBack.
- In Settings, after Not now or Don't allow is answered from the keyboard, focus lands on the
  note's button (Allow notifications or Open Settings) instead of on nothing.

## [0.1.1] - 2026-12-04

### Changed

- The weekly update check asks GitHub nothing while its notification can't be shown: notifications
  off for Bookmend, or only its App updates notifications turned off. A newer version found later is
  announced once they are back on.
- Turning on the weekly check and leaving Settings without Not now or Continue brings the
  notification sentence back on the next visit, while the switch is on and Android would still ask.
- While the weekly check is on and Bookmend's notifications are off, the note under the row now
  says so every time, not only once Android stops asking: with Allow notifications while Android would
  still ask, and Open Settings once it won't.
- The weekly update check waits for a network connection instead of failing offline until the next
  week, and its first check comes about a week after the switch is turned on, never at once. It
  needs the network-state permission, which Android grants without asking.
- The message bar stays up 6 seconds for a plain answer and 10 seconds when it offers an action
  such as View release (longer if you asked Android for more time to act), so it can be read and
  closed.

### Fixed

- A job scheduler that refuses the weekly check's schedule no longer stops Bookmend from opening.
- The weekly switch's end lines up with the other rows' trailing icons, instead of reaching about
  4 dp past them.
- With the message bar showing, its buttons (View release, then Close) are the next Tab stops after
  Check for updates, before the switch. The bar never takes focus when it appears, and closing it
  from the keyboard puts focus back on Check for updates.
- Bookmend decides that notifications were refused for good from Android's answer to its own
  request, not from a guess. Allowed and later taken back, or a first question closed with Back,
  Android still asks: Bookmend now shows the sentence and Allow notifications there, instead of Open
  Settings. This applies to the weekly check and to the notification question before a write.

## [0.1.0] - 2026-11-29

The first public release.

### Added

- Make a USB recovery drive for a Chromebook or Googlebook from Google's official images, on an
  Android phone, tablet or Googlebook, with no other computer.
- Find a Chromebook by the code its recovery screen shows, in the Chromebook step or the model
  list's search, or browse every model in Google's three public catalogs by manufacturer.
- Only USB storage is offered. Each drive shows its size (read at once where Android already
  allows it, and for a lone drive after one request that its card explains), a drive too small
  for the image is stopped before anything downloads, and erasing takes a deliberate hold, by
  touch or by holding Space or Enter. With TalkBack, Switch Access, Voice Access or another
  setting that changes how touch works, a button and a dialog that names the drive take the
  hold's place.
- The download is checked against the checksum Google publishes (a version published without
  one can't be chosen), and every byte written is read back from the drive and compared. A
  dropped connection resumes from the byte where it stopped.
- "Use an image file" writes a recovery image you already have, raw or zipped. The file must be
  shaped like a recovery image (a GPT disk image, or a zip whose first `.bin` is one, of at least
  1 GB); it is checked when picked and again before the first sector is written. A raw image
  must give exactly the bytes its file reports: one that ends early or runs long stops the write
  with the drive possibly partly written, and a file that reports no size is described as such.
  A file that can't be read is said to be the file's problem, not the drive's.
- The write screen shows what is happening, how far it has got and the time left, and stopping a
  write asks first. Once a download is under way, or a picked file is opening, a stop ends the
  write at once, even if the network or a cloud provider has stalled, and then erases the drive.
  A stop while a download is still making its first connection waits until that attempt gives
  up. If the erase can't finish, the screen says why, what the drive may hold, and offers the
  erase where it can help. A stop asked for as writing finishes is answered on the check: the
  drive is complete, so nothing is erased. Progress continues in a notification, promoted to a
  Live Update on Android 16 and newer. Before Android asks for the notification permission, the
  app says why.
- The finished screen shows the recovery steps for the device, with the right keys for a
  Chromebook or a Googlebook.
- Erase a USB drive on its own, from the overflow menu.
- Continue On (Android 17) hands the model choice to another device; it is off while a drive is
  being written.
- Layouts for phones, tablets and laptop windows, with the first screen fitting without
  scrolling; a visible focus ring, Escape to go back and Ctrl+comma for Settings; light and dark
  in the app's own navy and coral; reduced motion respected.
- Settings, About: the version, Merriment Labs, Source code, Privacy, Open-source notices,
  License, updates, Help and Contact. Selecting the updates row, Check for updates, asks
  GitHub's releases now; its switch (off by default) checks weekly, with a quiet notification
  when a newer version is out. The answer appears in a message at the bottom, with View release
  for a newer version; Bookmend never installs anything itself. The notices list is generated from the build.
- Catalog entries that point anywhere but `https://dl.google.com` are refused, and so is a
  redirect to any other host.
- Wording across the app follows one style, checked by a unit test that fails the build on a
  break.
- Fast USB drives that the system ran in USB Attached SCSI mode (an SSD's bridge, for example)
  are reset at their port when you select them, so they answer at once and can be written too.
  The reset is made only on the drive you selected, never on plug-in, and the drive is checked
  again before anything is written. A
  drive that still doesn't answer says so, and suggests a plain USB flash drive.
- A drive's size that couldn't be read says so, and selecting it reads again. The erase sheet
  opens only for a drive whose size was read.

[0.1.3]: https://github.com/jessejamesjohnston/bookmend/releases/tag/v0.1.3
[0.1.2]: https://github.com/jessejamesjohnston/bookmend/releases/tag/v0.1.2
[0.1.1]: https://github.com/jessejamesjohnston/bookmend/releases/tag/v0.1.1
[0.1.0]: https://github.com/jessejamesjohnston/bookmend/releases/tag/v0.1.0

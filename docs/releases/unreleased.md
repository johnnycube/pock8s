<!--
  Draft for the next release. Rename to v<version>.md when the release is cut; the site and the release workflow read
  only v*.md.
-->

## Added

- **Edit YAML on the YAML tab.** The YAML tab of an object's detail has **Edit YAML** at its top. It opens the same
  editor as the overview's and follows the same rules: greyed with the permission it needs, and absent for a kind whose
  API offers no `update`. On a narrow phone or with large text, the permission stands on its own line under the
  button. Not yet tried on an emulator or a device.

## Fixed

- **Security:** after more than 60 seconds in another app, a sensitive copy, such as a Secret's value, could stay on
  the clipboard under the unlock prompt and be cleared only after the unlock; leaving the prompt with Home then left
  it there (seen in 1 of 3 runs on an emulator). The unlock prompt asked to be shown as pock8s came back and took the
  front before pock8s could look at the clipboard. Now the prompt comes only once pock8s has looked and cleared its
  copy, and when the prompt closes, for any reason, pock8s tries a clear it could not do once more. It still never
  clears what it has not seen to be its own copy. So in split screen or a freeform window, a locked pock8s shows its
  unlock prompt only once you tap its window. Not yet tried on an emulator or a device.
- The "Copied" notice after copying YAML or a Secret's value, on a Secret's overview and in **Sealed values** on the
  apply screen, stayed on screen after the clipboard was cleared, also after a lock had cleared it. It now goes once
  the copy is off the clipboard, cleared or replaced, and when pock8s locks. Not yet tried on an emulator or a device.
- **Apply a manifest, Sealed values on a phone with the keyboard open.** The screen left a blank band the height of
  pock8s's dock between **Review** and the keyboard, and the opened list left the editor no line. Now the screen ends
  at the keyboard, and while the keyboard is open the list stays folded to its title and the target and object lines
  fold away; tapping the title closes the keyboard and opens the list. Not yet tried on an emulator or a device.
- **Apply a manifest, Sealed values at the largest font size.** A value you showed was cut until a swipe inside the
  list, and **Hide all** was several swipes away. Now the list grows so the value is whole beside its key's name, and
  **Hide all** stands in the list's title line; while the list is folded it is a lock icon there, and a screen reader
  hears how many values are shown. Not yet tried on an emulator or a device.
- **The QR scanner lets go of the camera the moment the scan ends.** It closed when it should, but Android released
  the camera only when it stopped the scanner's window, which after the power key can come seconds later while the
  display sleeps. Now the camera is released at once when a code is read, the scan is cancelled, pock8s locks, you
  leave pock8s or the screen goes off; the permission dialog and the notification shade keep the scan. The same as
  poctos's scanner. Not yet tried on an emulator or a device.
- **The YAML tab keeps your place after Edit YAML.** Back from the editor, the search was kept but the view jumped
  to the current match instead of the line you had scrolled to. Now it shows the line you left it at; only **Next**,
  **Previous** or a new search moves it to a match. Not yet tried on an emulator or a device.
- **The YAML viewer's line numbers at the largest font size** stood at the bottom of each tall line, so a number read
  as the next line's. They now stand on the first line of their YAML line, on one line. Not yet tried on an emulator
  or a device.

## Changed

- **The keyboard learns nothing from searches and filters.** The log's filter, the YAML tab's search, a list's filter,
  the command palette and the search of the cluster, namespace and kind pickers now ask the keyboard not to suggest
  or learn from what you type, as the YAML editor and its search already did: names, hosts and a Secret's keys are
  technical text a keyboard should not offer in other apps. Most keyboards follow that request. Not yet tried on an
  emulator or a device.

## Under the hood

- Descriptors: the format is checked key by key with the line of every problem, the JSON schema for authors is
  published with the source, and the Flux pack is read from its YAML file. No screen uses descriptors yet.

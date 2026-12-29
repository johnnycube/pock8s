<!--
  Draft for the next release. Rename to v<version>.md when the release is cut; the site and the release workflow read
  only v*.md.
-->

## New since 1.0.1

### Tablets and keyboards

- **The command palette above the keyboard.** On a tablet the palette went on under the soft keyboard: its last entries and the key hints
  could not be reached. It ends above the keyboard now and scrolls to its last entry. So do the pickers for cluster, namespace and kind
  and the questions before a change.
- **A shell takes your keys at once.** After **Open shell** the keys of a hardware keyboard go to the shell without a tap, and again after
  the palette or a question over it closes. Before, the first keys on a tablet could go to the app instead: a space opened Home.
  Without a hardware keyboard the soft keyboard comes up with the shell, and again when what lay over it closes. With a screen reader it
  does not: the reader stays on the title, a double tap on the terminal opens the keyboard, and the keys of a hardware keyboard still go
  to the shell.
- **Filters on a phone held sideways.** With the soft keyboard open you see the filter of a log whole, its switches beside it and the newest
  line below, also with large text. Before, the switches and every line lay under the keyboard. The title, the sources and the banners make
  room until the keyboard closes. The filter of a list and the search in the YAML make room in the same way; with
  large text a whole row of a list is still higher than the room that is left, and you see its name.

### Open from another app

- **A request while pock8s is on the screen.** When another app asked pock8s to open a cluster while pock8s was unlocked in front, nothing
  could be seen, depending on how pock8s had been started. The cluster, or the question about it, now appears every time.

### Breadcrumb

- **Names instead of code.** Above the text of a licence the breadcrumb read `LicenceText(entry=slf4j)`. It reads `slf4j` now, and the
  other pages of the settings have a plain name there too.

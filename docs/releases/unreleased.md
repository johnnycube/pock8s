<!--
  Draft for the next release. Rename to v<version>.md when the release is cut; the site and the release workflow read
  only v*.md.
-->

## New

- **Licences in the app.** **Licences** in the About section of Settings lists pock8s, its fonts and the libraries, each with its licence, and shows the full
  text of each, with the notices of pock8s and kube-kmp. The texts are part of the app; nothing is loaded from the network.
  On a tablet the text opens beside the list. The build checks the list against the libraries of the release, so a
  library cannot ship without an entry. See "Licences in the app" in the guide.

## Fixed

- **Copies leave out terminal control codes.** A log line can hold escape sequences that colour, retitle or hide
  text, and a carriage return that lets the rest of a line overwrite its start. pock8s 0.1.5 and earlier copied them
  as they were, so pasting a line into a terminal could act on them. Now every copy, from a Copy button or of text you
  select, leaves out the control characters other than tabs and line breaks; a carriage return on its own becomes a
  space. Text you select is also copied without the invisible marks pock8s draws around a value.
- **Selected text stays in pock8s.** The menu of selected text offered Translate and other apps that process text, and
  Android's smart selection sent long-pressed text to the system's text classifier. Both handed cluster data to
  another app, without the sensitive flag. The menu now offers **Copy** and **Select all**, in a text field also
  **Cut** and **Paste**, and smart selection is off.

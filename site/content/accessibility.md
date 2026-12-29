---
title: Accessibility
description: What pock8s and this website are built for, what is known not to work yet, and how to report a problem.
---

This page says what the app and this website are built for, what is known not to work, what was checked on a
phone and what was not, and where to report a problem. It claims no conformance level: no formal audit was done.

## The app

This is about pock8s {{< version >}}.

### Built for

- **Status is never shown by colour alone.** Each of the six states, Ready, Progressing, Warning, Failed, Suspended
  and Unknown, has its own shape, and text stands beside it: the word of the state, or the reason the server gives,
  such as `CrashLoopBackOff`.
- **Font size.** All text follows the font size you set in Android. Status glyphs, most icons beside text and the icons in
  buttons grow with it, and so do the rail and the breadcrumb of a wide window. On a phone with large text Home writes
  "Read-only" and "TLS not verified" in words. With large text, names in lists, pickers and the command
  palette wrap, and a name you must type to confirm is always shown whole.
- **Screen readers.** A status badge announces the word of its state, also when it shows the server's reason.
  A row of a resource list has named actions for its details and its action sheet. The sort menu says which key the
  list is sorted by and in which direction, and a CPU or memory header without values says why it does not sort. Loading
  indicators have a description. The environment of a cluster is named wherever the screen shows only its coloured
  square: Home, the terminal, Activity and a delete that still waits. While a sheet, a picker, the command palette or a
  question is open, nothing behind or beside it is read, and a sheet is read from its title each time it opens. A write that still waits to
  be sent can be cancelled beside a screen's own sheet, such as the actions of a row, by touch and with a screen reader.
  With a keyboard, or under a picker, the palette or a question, close that first.
- **The demo cluster is named in words.** The word Demo stands beside its code or name, and a screen reader hears "Demo
  cluster" first where it reads the cluster's chip. A line above its screens says "Demo: a made-up cluster. Nothing
  leaves this device."; a screen reader reads it before the screen, and it is not announced. In the dock of a narrow phone
  the word gives way to that line when there is no room. In a window as low as a phone held sideways the line is left out,
  and the word stands in the dock.
- **Each control is said once.** What a screen reader says of a button, a chip or a field you can press is not followed by the
  text written on it. Where pock8s adds words to a label, they follow the text of the label, so that Voice Access can find
  the control by it. Some controls are named by what they are first: the chips of the cluster, the namespace and the kind
  ("Cluster LAB homelab"), the label filter, and **Actions** in the terminal ("Terminal actions").
- **Values in words.** A screen reader says "17 restarts, last 5 minutes ago", "0 of 1 ready", "age 63 minutes", "250
  millicores" and "980 mebibytes" where the screen shows `17 (5m31s ago)`, `0/1`, `63m`, `250m` and `980Mi`. Every other
  value of a list is said with the name of its column, such as "Node worker-1", also in a custom resource. The row a
  screen reader is on keeps the ages it had, so it is not read again each time they change. The same holds for the time
  left of a write window, how long a cluster takes to answer, and how often an event was seen.
- **Moving between screens.** A screen that opens gets the focus on its title, with a keyboard and with a screen reader,
  and Back returns it to the row or button you came from. That holds for a screen opened from the command palette or the
  rail too, and beside a list on a tablet a screen reader goes to the title of the detail you open. When a step replaces
  what is on a screen, such as the review of a kubeconfig, "1 cluster added" or the review of a change, the focus goes to
  the title of the new step. While **Edit YAML** or **Apply** checks your text, you stay in it with the cursor where it is,
  and typing ends the check. After a sheet closes, the focus and the screen reader are back on the control that opened it. A notice of pock8s is read where it stands: above the screens on a wide window and before
  them, below the screen on a phone. The titles of screens, lists, confirmations and failures are headings.
- **Forms.** The search and filter fields keep their name while they hold text, a choice of one among several is spoken as
  radio buttons, an error of a field in a cluster's forms or of a forward's port is announced, and a text that is too long is
  brought into view with its message.
- **Writes.** A confirmation is read from its title, then the box with the cluster, the namespace and the whole name of the
  object, and only then the button that confirms, which is one stop. A delete that waits says which object it deletes and
  when it goes out, and **Cancel** answers with "Delete of web stopped. Nothing was deleted." An action you may not use says
  its name first and then why.
- **Read as one.** A line of YAML is one stop with its number, and one that folds says whether it is expanded or collapsed. A
  change in a review says its path and "from 2 to 3". An event of an object is one stop. A masked value in the editor is called
  masked.
- **Announcements.** A filter says how many rows it leaves, once you stop typing. A list that may not or could not be read
  says so once, and **Refresh** on Home says that it starts and what it found. When a cluster is lost while you look at a
  list or an object, a screen reader hears it once, and once more when the cluster is back; on a list also
  when pock8s has given up and waits for **Retry**. The YAML editor and the port forward say by themselves what became of
  a check, a save or a forward. The YAML tab's search says how many matches there are, and **Retry** after a YAML that did
  not load says that it loads. Where a failure carries the server's words, only that it failed is announced; they are read
  when you reach them. The editor's conflict and problem parts are headings.
- **Terminal.** New output is announced once it stands still, after the word "Output": at most four lines, and how many
  there were. Output that keeps coming is said to be still coming, once. What is printed while a picker, the command
  palette, a question or **Actions** is open is not read out; when that has closed, one sentence says that there is new
  output, and its lines can be read. When the shell ends, a screen reader is on the reason. A program that fills the
  screen, such as `vi`, is not read out by itself; each line in view can be read by itself. A double tap on the terminal,
  or **Show keyboard** under **Actions**, opens the keyboard, and Ctrl+Shift+Tab or Ctrl+Tab leaves the terminal. Two
  things hold output still: scrolling back keeps the view where it is, and the line a screen reader is on keeps its text.
- **Logs.** **Follow** is a chip that pauses and follows. A line that the keyboard or a screen reader is on pauses the log
  and stays in place while new lines arrive. The log is one stop for the Tab key. A source that stopped, a log that failed
  and the limit of sources are announced when they happen. While a picker or the command palette is open, such an
  announcement can be missed.
- **Confirming without holding.** Many writes on a production cluster, or behind a write window, ask you to hold a button for
  a second. In the settings of a cluster you can choose to [type the object's name](/docs/write-safety/#hold-or-type)
  instead. A screen reader's long press confirms a hold as before.
- **Time to act.** The wait before a delete, a [login in the browser](/docs/sign-in/#how-long-a-login-has), a request of
  another app to open a cluster and the messages with **Undo** follow **Time to take action** in Android's accessibility
  settings.
- **The environment in words.** The cluster picker, the palette and the cluster list write Production, Staging,
  Development or Lab beside the patterned square.
- **Touch targets.** The design system sets 48 dp as the smallest touch target. Rows of text you can tap, in a detail, its
  YAML and a log, are lower by default; **Settings > Rows and keys > Large** makes each of them, and every key of the
  terminal, at least 48 dp high, and every key of the terminal 48 dp wide as well.
- **Contrast.** Text has at least 4.5:1 against its background, also on a selected row, a selected chip and the tinted
  lines of a diff, and the edge of a chip, a text field or an outlined button at least 3:1. The same holds for the words on
  a button you hold, on both sides of the fill while it runs under them, and the stripes that mark production have at least
  3:1 against what lies between them. Tests measure a list of colour pairs, and some screens as they are drawn, in the
  three themes. A selected row also has a bar at its edge, and a selected chip a thicker edge. A disabled
  button or choice is fainter, because it takes no tap, and so are rows that are about to be replaced, see below.
- **What is old or not allowed is still readable.** The last known rows of a cluster that did not answer, on Home and in a
  list, are in the grey of small text, at least 4.5:1, and words say how old they are. An action the
  cluster does not let you make has the permission it needs under it in a row's actions; in a detail a lock before its name
  marks it, at least 3:1, and its name is as readable as that of the others.
- **Rows that are about to be replaced are faint on purpose.** While another namespace loads, a list keeps the
  rows of the one you just left, and **My access** keeps its rules while you refresh them. Their words have between 1.7:1 and
  3.2:1, less than all other text, so that they do not pass for the current data. You cannot tap or focus them. A bar runs
  over them until the new rows come, at least 3:1 against what is around it, and a screen reader is told what is loading
  instead of the old rows.
- **Terminal colours.** Text in the terminal has at least 4.5:1 against the ground it is drawn on, whatever colours the
  program chose, dimmed text included. Lines and blocks a program draws keep their colour.
- **Show all** says to a screen reader what it opens, such as the message of an event, and whether that is open now.
- **Copied** is said only of a copy that Android took. When it refuses one, pock8s says that.
- **Actions without colour.** A text action is underlined, and an action inside a row has an edge.
- **Reduced motion.** With animations turned off in Android, the activity bar and the spinner stand still and stay
  visible, on every screen and in every button.
- **Themes.** System (follows Android's dark theme setting), dark, light and true black, chosen in
  [Settings](/docs/settings/) and applied at once, the lock screen included. The choices there are radio buttons that
  a screen reader speaks with their meaning.
- **Typeface.** Atkinson Hyperlegible Next and Mono keep `0` and `O`, and `1`, `l` and `I`, apart.
- **Keyboard.** The focused control has a ring around it of at least 3:1 in every theme. With a hardware keyboard a few
  keys work outside text fields: `:` opens the command palette, `/` opens it with `/` to filter the list, `0` shows all
  namespaces, `l` opens the logs and Esc goes back. In a sheet Tab goes round, and Esc closes it. A button that waits for
  its request, such as **Unlock**, has the focus again when it can be pressed again.
  [Navigate](/docs/navigate/#keyboard) lists all of them.

### Known not to work yet

These are known from reading the code. Repairs are planned. No version is set for them.

- **The environment of a cluster is not written out on Home** on a phone held upright: it is a small patterned square
  without a word there. A screen reader is told the name.
- **Small touch targets.** With **Rows and keys** on Compact, which is the default, the rows of a detail and the lines of a
  log are lower than 48 dp, at about 24 dp, the YAML lines that fold are about 17 dp high, and the keys of the terminal
  are 40 dp wide.
- **Fixed times.** A write window, the time a Secret's values stay shown, the longest port-forward and the lock while in
  the background end after a fixed or chosen time and cannot be extended while they run. The first three can be started again.
- **Holding a button to reset the vault.** The reset after a lost key asks you to hold its button for a second. With a
  screen reader, its long press confirms. Without one there is no other way.

### Checked on a phone

The maintainer walked through the app on a phone and found nothing to fix. The walk covered:

- **TalkBack** through the core flows: Home, lists, the detail of an object, logs, **Edit YAML** or **Apply**, a write
  window and the terminal.
- **Large font sizes.**
- **Split screen and rotation.**
- **Voice Access.**

The maintainer also checked the app on a tablet.

### What these checks do not show

- The walk is one person's use of the app, not a formal audit, so no conformance level follows from it.
- It went through the core flows. Which of the single points under "Built for" came up in it is not recorded. What a
  screen reader is told is also checked by tests, and confirmations, sheets, adding a cluster, lists, the YAML tab, Edit
  YAML, Apply, the terminal and a lost cluster were heard with TalkBack on an emulator.
- The demo cluster is newer than the walk and was not part of it. What a screen reader is told there is checked by tests.
- No check is recorded with TalkBack on a tablet, with a hardware keyboard on a device or in freeform windows.
- Which build of the app was on the phone is not recorded. Of the release build one check on a device is recorded: with
  1.0.1 on a tablet, nothing lies under the taskbar.

## This website

### Built for

- **Keyboard.** Everything can be reached with the Tab key, in the order of the page, forwards and backwards. The
  focused element has an outline of at least 3:1 against what is around it, is not covered by the bar on top, and
  the outline stays in forced-colours mode.
- **Contrast.** Text has at least 4.5:1 against its background in the light and in the dark theme, large text at
  least 3:1. The site's build check measures this on every page when a browser is available.
- **Small screens and large text.** No page scrolls sideways at a width of 320 px, and none does at 200 % text
  size on a tablet or a desktop. Code blocks and the row of screenshots scroll inside themselves and can be reached
  with the keyboard.
- **Without JavaScript** every page can be read, and the footer links to every part of the site.
- **Images.** Screenshots have a text alternative. Status marks on the home page are a glyph with a word.
- **Links that open a new tab** say so to a screen reader. In the text they are also marked with an arrow.
- **Reduced motion** is respected.

### Known not to work yet

- The site has not been tested with a screen reader, and not on real phones or tablets. The checks so far are
  automated ones in Chromium and a walk through the pages with the keyboard.
- Without JavaScript the menu button on small screens, the search and the theme switch do nothing, and the site
  shows its light theme.
- Screenshots are pictures of the app. The text inside them does not grow with the text size; the text alternative
  and the caption say what they show.
- On a phone with the text size doubled, some pages of the guide scroll sideways: parts of them, such as the link
  to the next page, are wider than the screen. The home page does not.
{{% source-public %}}
- The GitHub icon in the bar on top opens a new tab and shows no arrow. A screen reader is told.
{{% /source-public %}}

## Report a problem

Use the contact on the [imprint page](https://johanneskueber.com/imprint/). Say what you tried, what happened, and
which device, Android version and assistive technology you use.

{{% source-public %}}
You can also open an issue in the project's repository:
[github.com/johnnycube/pock8s/issues](https://github.com/johnnycube/pock8s/issues).
{{% /source-public %}}

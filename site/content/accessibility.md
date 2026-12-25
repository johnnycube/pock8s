---
title: Accessibility
description: What pock8s and this website are built for, what is known not to work yet, and how to report a problem.
---

This page says what the app and this website are built for, what is known not to work, what has not been checked,
and where to report a problem. It claims no conformance level: the full accessibility pass of the app is still open.

## The app

This is about pock8s {{< version >}}.

### Built for

- **Status is never shown by colour alone.** Each of the six states, Ready, Progressing, Warning, Failed, Suspended
  and Unknown, has its own shape, and text stands beside it: the word of the state, or the reason the server gives,
  such as `CrashLoopBackOff`.
- **Font size.** All text follows the font size you set in Android. Status glyphs and the icons beside text in the lists,
  on Home, in the dock and on the cluster screens grow with it. With large text, names in lists, pickers and the command
  palette wrap, and a name you must type to confirm is always shown whole. Some parts around it do not grow yet; see below.
- **Screen readers.** A status badge announces the word of its state, also when it shows the server's reason.
  A row of a resource list has named actions for its details and its action sheet. The sort menu says which key the
  list is sorted by and in which direction, and a CPU or memory header without values says why it does not sort. Loading
  indicators have a description.
- **Announcements.** The YAML editor and the port forward say by themselves what became of a check, a save or a forward.
  Where a failure carries the server's words, only that it failed is announced; they are read when you reach them. The
  editor's conflict and problem parts are headings.
- **Touch targets.** The design system sets 48 dp as the smallest touch target.
- **Contrast.** Text has at least 4.5:1 against its background, also on a selected row, a selected chip and the tinted
  lines of a diff, and the edge of a chip, a text field or an outlined button at least 3:1. A test measures a list of
  colour pairs in the three themes; what is known to fall short is named below. A selected row also has a bar at its
  edge, and a selected chip a thicker edge.
- **Actions without colour.** A text action is underlined, and an action inside a row has an edge.
- **Reduced motion.** With animations turned off in Android, the activity bar and the spinner stand still and stay
  visible.
- **Themes.** System (follows Android's dark theme setting), dark, light and true black, chosen in
  [Settings](/docs/settings/) and applied at once, the lock screen included. The choices there are radio buttons that
  a screen reader speaks with their meaning.
- **Typeface.** Atkinson Hyperlegible Next and Mono keep `0` and `O`, and `1`, `l` and `I`, apart.
- **Keyboard.** With a hardware keyboard a few keys work outside text fields: `:` opens the command palette, `/`
  opens it with `/` to filter the list, `0` shows all namespaces, `l` opens the logs and Esc goes back.
  [Navigate](/docs/navigate/#keyboard) lists all of them.

### Known not to work yet

These are known from reading the code and from measuring the colours. Contrast is given as measured; the target is
4.5:1 for text and 3:1 for the parts of a control. Repairs are planned. No version is set for them; the
[Roadmap](/docs/roadmap/) lists the full accessibility pass for 1.0.

- **Sheets and pickers are not closed off for a screen reader.** The command palette, the pickers and the sheets
  are drawn over the screen, but TalkBack can still reach what lies behind them.
- **Fixed heights.** The breadcrumb and the tiles of the rail (56 dp for a cluster, 44 dp for a kind) on a tablet have a
  fixed height. They do not grow with the font size, so large text can be cut off.
- **The environment of a cluster.** In the cluster picker and in the palette it is a small patterned square
  without a name, on a phone and on a tablet alike, and a screen reader is told nothing. Home shows only the square
  on a phone held upright and names the environment beside it in any wider window. The cluster list names it only
  in the widest layout, a tablet held sideways. The cluster chip and the tiles of the rail tell a screen reader the
  environment.
- **Keyboard focus is hard to see.** The focused element has no outline, only a faint tint with 1.3:1 against what
  is around it.
- **The production band.** Its stripes have 2.9:1 against their own ground.
- **The hint on a button you hold.** The small line under the action's name has between 3.7:1 and 4.4:1 in the dark and
  the light theme. The name itself has more than 7:1 until the fill runs under it.
- **A cluster that did not answer.** Its row on Home is dimmed: the small text has 2.7:1 in light and 3.6:1 in dark.

### Not checked yet

- No walk-through with TalkBack has been done yet, neither on a phone nor on a tablet.
- Large font sizes, split screen and rotation have not been checked through all core flows.

Both are part of the accessibility, large font and tablet pass that is planned for 1.0; see the
[Roadmap](/docs/roadmap/).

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

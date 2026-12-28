---
title: Licences in the app
description: The fonts and libraries inside the pock8s app, where to open their licences in the app, and how the list is checked at every build.
weight: 11
---

pock8s is licensed under the Apache License 2.0, and its source is on
[GitHub](https://github.com/johnnycube/pock8s). It is provided as is, without warranty. It carries fonts and
libraries of other authors. The app lists them all with their licences and shows each full text, without a network.

## How to open it

Open **Settings**, then **Licences** under **About**. Back, the arrow or Esc leaves a text for the list, and the list for
the settings. On a phone and on a medium window the list and a text are shown one at a time. On a wide window, a tablet in
landscape for one, the list stays on the left and the text opens beside it; the row of the open text is marked. Tap
another row and its text replaces the first. The list keeps its place when a text closes, and a text opens at its top.

{{< screenshot src="feature-settings/licences-pane/expanded-dark.png" alt="The licence list on the left with Atkinson Hyperlegible Next marked, and the text of its SIL Open Font License on the right" caption="The list beside a text on a tablet" >}}

## What the list holds

- **This app**: pock8s itself, with its notice.
- **Fonts**: Atkinson Hyperlegible Next for text, and Atkinson Hyperlegible Mono for names, YAML and logs.
- **Libraries**: the open-source libraries that are in the app, among them kube-kmp, SQLCipher, OkHttp, Ktor and Compose
  Multiplatform. Where a library brings a notice, it is shown with its licence. OkHttp carries the Public Suffix List, which
  is under the Mozilla Public License 2.0; that text is listed with it. libyuv, which is part of the
  camera library, has its own row.

Each row says the name, what the part is for, and its licence. A tap opens the full text. An entry with several texts shows
them one after the other, each under its file name.

## Where the texts come from

Every text is a file inside the app. Nothing is loaded when you open one, and the app does not use the network for it. The
files are the ones the projects publish, unchanged. The list is checked at every build against the libraries the release
contains: the build fails when a library has no entry. If the list cannot be read, the screen says so and offers **Retry**.

The text is wrapped to the width of your screen. Tables and titles keep their lines. Words and order are those of the file.

## Large font and screen reader

At the largest font size the rows and the texts wrap and scroll; nothing is cut off. A screen reader reads each group and
each file name as a heading, and a row as its name, what it is and its licence.

{{< screenshot src="feature-settings/licences-text/large-font-light.png" alt="The licence texts of OkHttp at twice the font size on a narrow phone: every line wraps between words" caption="Twice the font size on a 320 dp wide phone" >}}

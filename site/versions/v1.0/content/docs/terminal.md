---
title: Terminal
description: "Open a shell in a running container from an Android phone: the permissions it needs, the confirmation, the key row, and copy and paste."
weight: 7
---

pock8s opens a shell in a running container, with a key row for the keys a phone keyboard lacks. A shell can change
anything the container's user can, so pock8s treats it as a write: it passes the same checks as every other change.

## Open a shell

- With **Shell** on the detail of a pod. A pod with one container opens its shell; a pod with several shows its
  **Containers** tab, where you pick one.
- With **Shell** on a container in a pod's **Containers** tab. Init containers have none: they have finished by the
  time anyone could type in them.

A shell needs the permissions `get pods/exec` and `create pods/exec` on that pod (every cluster asks for the first,
Kubernetes 1.35 and newer for the second as well). When pock8s knows that you lack one, **Shell** is shown disabled with that permission, and
**Copy check** copies a line for your cluster admin (see [Asking for a permission](../browse/#asking-for-a-permission)).

pock8s starts `/bin/sh` in the container and from there `bash` when the image has it. An image without `/bin/sh`, such
as a distroless one, has no shell to open, and pock8s says so.

In the [demo cluster](../demo/) the shell is a script inside pock8s, enough to try the keys. Nothing runs there.

## What a shell asks of you

How much a shell asks depends on the cluster ([Write window](../write-safety/)):

- On a cluster behind a write window, which today is every cluster (no setting changes that yet), the shell needs an
  open window. pock8s offers to open it, and then asks you to type the container's name, such as `api`, as for the
  riskiest changes. The container's name is shorter to type than the pod's, which Kubernetes often makes up
  (`api-7d9c8f6b5-x2kqz`); the confirmation still names the pod.
- On a Lab, Development or Staging cluster where exec does not count as a write (in the cluster's settings), the
  shell opens when you tap **Shell**. On a production cluster that setting changes nothing: a shell always needs the
  window and the container's name.

Every shell you open is recorded in the [action log](../write-safety/#the-action-log): when, on which cluster, which
pod and container, and whether it opened. What you type and what the container prints are never recorded.

{{< screenshot src="feature-terminal/terminal-confirm/compact-dark.png" alt="Open shell in ledger-0 on the production cluster PRD, namespace payments, with a field to type the container's name, app" caption="A shell on a production cluster" >}}

## The terminal

At the top a strip shows the cluster's code and colour and whether the shell runs, and under them the namespace, the
pod and the container, never cut short. **Actions** at its end holds **Copy screen**, **Show keyboard**, **Paste**, **Scroll up a page**
and **Scroll down a page** when there is somewhere to go, the text size, **Disconnect** and **Close**. Under the strip
is the terminal, and under that the key row.

- **Type** as soon as the shell runs: the soft keyboard comes up with it, and again when a picker, the command palette or a question
  over it closes. With a hardware keyboard it stays away. When you have hidden it, tap the terminal or use **Show keyboard** under
  **Actions**. It types into the shell. Autocorrect is off, and the
  keyboard is asked not to learn from what you type, to show no suggestions and to show keys only, as for a visible
  password, since a command can hold a password or a token. It is a request, and the keyboard decides
  ([what that asks](../edit/#the-editor)). With keys only, many keyboards leave out their microphone and their
  clipboard chip; use **Actions > Paste** to paste. A keyboard that still suggests words while you type may garble a
  line: in one check of an earlier build, `echo s11ok` reached the shell as `echechos11ok`. pock8s now keeps the line
  itself, so that a word is not sent twice, but this is not yet checked with such a keyboard on a device: look at what the
  shell echoes before you press Enter, above all on a production cluster. A hardware keyboard works too, with Ctrl, Alt, the arrows and the function keys,
  and types into the shell as soon as it runs, without a tap.
- **The key row** has two pages. The first has `ESC`, `TAB`, `CTRL`, `ALT` and the arrows; `…` turns to the second,
  with `|`, `/`, `-`, `~`, `HOME`, `END`, `PGUP` and `PGDN`. `CTRL` and `ALT` stay on both pages. With
  [large rows and keys](../settings/#rows-and-keys) every key is at least 48 dp in both directions, and the keys take a
  second line instead of scrolling.
- **Leave the terminal with a hardware keyboard**: Tab and Esc go to the program in the shell. Ctrl+Shift+Tab goes back to
  **Actions**, and Ctrl+Tab on to the next control: **Back to the prompt** while you look back, else the key row. While
  the keys go to the program, the terminal has a ring inside its edge. While pock8s asks about a paste, Esc is not
  the program's: it keeps the paste out.
- **Ctrl and Alt** hold for the next key and then let go: tap `CTRL`, then `c` on the keyboard, to send Ctrl-C. Tap
  them again to let go without a key.
- **Text size**: pinch the terminal, or use **Smaller text** and **Larger text** under **Actions**. The terminal takes as many columns and rows as fit and
  tells the shell, so programs such as `vi`, `less` and `top` fill the screen. It does the same when you turn the
  phone or change the size of the window.
- **Scroll back** by dragging the terminal down, with **Scroll up a page** under **Actions**, or with Shift and Page
  up on a hardware keyboard. The terminal keeps 5,000 lines. Programs that fill the screen, such as `vi` and `less`,
  have no lines to scroll back to. While you look back, new output does not move the view; that also holds it still for
  reading. **Back to the prompt**, or
  any key you type, brings you back.
- **Colours**: a program chooses its colours, and pock8s makes text lighter or darker where it would be hard to read
  on its background (less than 4.5:1), dimmed text included. Frames and bars keep the program's colour; pock8s draws them
  itself, so they look the same on every phone.

{{< screenshot src="feature-terminal/terminal-running/compact-dark.png" alt="A shell in shop/api-7d9c-x1/api: a listing with coloured names, and the key row with ESC, TAB, CTRL, ALT and the arrows" caption="A shell on a phone" >}}

With the keyboard open on a phone held sideways, the cluster, the state and the container stand in one line and **Actions** at the
end of the key row, so that lines of output stay in view. A confirmation takes the whole height then, and shows its target
again when you hide the keyboard.

## With a screen reader

When the shell opens, the screen reader is on the title, such as "Shell in api-1/api", and no keyboard comes up by itself. A double
tap on the terminal opens it. The keys of a hardware keyboard go to the shell from the first one on; only Tab goes to the next
control until you have typed. Each line in view can be read by itself; the one with the cursor says
so. New output is announced once it stands still, after the word "Output": up to four lines, and of more the last four
with how many there were. Output that keeps coming is said to be still coming, once. A program that fills the screen, such
as `vi`, is not read out; read its screen line by line. The line you are on keeps its text while new output arrives. What
the shell prints while a picker, the command palette, a question or **Actions** is open is not read out. When that has
closed, you hear once "New output in the terminal."; read its lines one by one. When the shell ends, for example with the
write window, the screen reader is on the reason. The maintainer used the terminal with TalkBack on a phone and
found nothing to fix; which of these cases came up is not recorded.

## Copy and paste

- **Copy screen** copies the lines on screen. pock8s treats them as possibly secret: they are hidden from the clipboard
  preview and taken off the clipboard after 60 seconds, as a copied log line is, see
  [The clipboard](../app-lock/#the-clipboard).
- **Paste** puts the clipboard into the shell. Text the keyboard puts in at once, such as a clipboard suggestion, a
  screen reader's Paste or dictation, goes the same way when it holds a line break or a control character. Control
  characters are removed first, so a paste cannot press keys of its own. When the text has more than one line, pock8s
  shows how many and the first six lines, with control characters as visible marks, and asks before it sends it,
  because a shell may run each line as a command. While it asks, nothing you type reaches
  the shell. **Keep it out**, Esc and Back drop the text, and the shell stays open. A longer text says **First 6 of 9
  lines** (for nine) above the preview; **Paste** sends all of it. Programs that ask for it get the text marked as a
  paste, so they do not run it line by line either.

A program in the container cannot write to your clipboard: pock8s refuses it and says so once. It cannot set a title,
open a link or draw anything outside the terminal.

## When the shell ends

The strip says how the shell ended. The terminal keeps the end of its output, above a card with **Close** and
**Reconnect**:

- **Exited with code 3**: the shell ended, for example with `exit 3`.
- **No shell**, with the reason: the container is not running, has no shell, the connection was lost, or the shell
  printed faster than pock8s could take in (more than 16 MB waiting). Print less at once then, for example with `tail`
  or `less`.
- **Closed**, with the reason: you left the terminal or tapped **Disconnect**, pock8s locked or went to the background,
  the write window closed or ran out, or the connection to the cluster closed.

pock8s never reconnects by itself, and only your tap opens a shell: when you come back to the terminal with Back, or
after Android closed pock8s, it shows the ended shell. **Reconnect**, or **Shell** on the pod again, opens a new shell,
with the same checks as the first. A shell does not
keep running in the background: it ends when you leave the terminal, when pock8s goes to the background, and when it
locks, on every cluster.

{{< screenshot src="feature-terminal/terminal-exited/compact-dark.png" alt="The terminal after the shell ended: Exited with code 3, with Close and Reconnect" caption="A shell that ended" >}}

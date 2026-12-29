---
title: Logs
description: Follow the logs of a container, a pod or a whole workload in pock8s, merged and tagged by source, with a line filter and the previous log.
weight: 7
---

pock8s shows the logs of one container, of all containers of a pod, or of all pods of a workload, merged and
followed live. Workloads are Deployments, StatefulSets, DaemonSets, ReplicaSets and Jobs.

## Open the logs

- In a pod's **Containers** tab, from a container.
- With the **Logs** action on the detail of a pod or a workload.
- With **Logs** in a row's long-press actions.
- With the palette verb `logs` (or `log`) on the object on screen.
- With the key `l` on a hardware keyboard.

Reading logs needs the permission `get pods/log`. When pock8s knows that you lack it, **Logs** is shown disabled
with that permission, before you tap it. The permission is what to ask your cluster admin for; **Copy check**
copies a line for the admin that checks your access (see
[Asking for a permission](../browse/#asking-for-a-permission)).

## Sources

Each container that feeds the view is a source. With more than one, each is shown as a chip with a colour and a
two-character tag, for example `A1`, and every line starts with the tag of its source. The log of a single container
has neither chips nor tags. **Sources** opens the list: hide or show a source there.

pock8s follows at most 12 sources at once. A larger workload shows how many it follows, and you choose which ones.
Pods that join or leave a workload are added or removed while you watch, with a marker line.

## Follow and pause

The view follows new lines. Scroll up to pause: a pill at the bottom says **Follow**, or how many lines have arrived
since, such as **12 new lines**. Tap it to jump back to the newest line and follow again. The **Follow** chip in the toolbar pauses
and follows too. The buffer keeps the last 5,000 lines, fewer when the lines are very long.

With a hardware keyboard the log is one stop for Tab: the arrows, Page up and Page down, Home and End move from line to
line, and Enter opens one. A line that the keyboard or a screen reader is on pauses the log and stays in place while
new lines arrive. A source that stopped, a log that failed and the limit of sources are announced when they happen.

If a stream breaks, pock8s reconnects by itself and marks the gap in the log. Meanwhile the chip of that source says
**Reconnecting**. A connection that dies without notice is usually found within about a minute. If a container writes
nothing for 5 minutes, pock8s also asks for its log again, without a word. When you leave the screen, the streams stop
a few seconds later; when you come back, they resume with a marker and a fresh tail.

The log of a pod that has finished, for example of a Job, is read once; pock8s does not reconnect to it. If its
container never started, the log is empty.

## Toolbar

| Control | Does |
| --- | --- |
| **Follow** | keeps the newest line in view; tap it to pause, and again to follow |
| Filter lines | shows only matching lines and highlights the matches; the keyboard is asked not to learn from what you type and to show no suggestions |
| **Wrap** | wraps long lines; on by default on phones, off on larger windows |
| **Time** | shows the timestamp of each line |
| **Previous** | shows the log of the previous container, the one before the last restart |
| **Copy** | copies the lines shown |

Very long lines are cut; the line sheet says where.

On a phone held sideways the on-screen keyboard leaves little height. While you type in the filter, the title, the sources and the
notes make room for the filter, the switches beside it and the newest line. With large text the switches scroll sideways.

## One line

Tap a line (lines are easier to hit with [large rows](../settings/#rows-and-keys)) to open it in a sheet with its source, its time in UTC and the full text. A line that is JSON is also
shown formatted. **Copy line** and **Copy JSON** copy it; to copy part of it, long-press the text and drag the handles.
Log lines can hold tokens and passwords, so every copy of log lines, a selection included, is sensitive and taken off
the clipboard after 60 seconds. Terminal control codes in a line are left out of the copy, and the menu of a selection
offers no other app, see [The clipboard](../app-lock/#the-clipboard).

{{< screenshot src="feature-logs/logs-line-sheet/compact-dark.png" alt="Log line sheet with source, time in UTC, the raw line and the formatted JSON, with Copy line and Copy JSON" caption="A JSON line, formatted" >}}

## When there is nothing to show

| You see | Means |
| --- | --- |
| Waiting for the container to start | The container has not started. The reason is shown, for example the scheduler's reason for a pod without a node. pock8s tries again with growing pauses. |
| No permission to read these logs | You lack `get pods/log` in the namespace. **Copy check for admin** copies a line for your cluster admin that checks your access. |
| No lines yet | The container has written nothing since the view opened. New lines appear as it writes them. |
| The log ended without lines | No line came from the sources shown before their logs ended. |
| No pods | No pod belongs to this workload right now. Their logs appear when pods start. |
| Every source is hidden | You turned off every source. **Sources** lets you choose one again. |
| No line matches | No line in the buffer matches the filter. **Clear the filter** shows every line again. |
| No previous container | The container has not restarted, or its node no longer has the old one, so there is no earlier log. **Show the current log** goes back. In a pod or workload where other containers have a previous log, a line above the log says so. |
| Previous log not available yet | The container crashed moments ago. Until its restart back-off is over, at most about a minute and a half, the node cannot hand out the previous log. pock8s asks again every few seconds for 2 minutes while the screen is open, then stops; **Retry** asks again, and so does returning to the screen. Until the container restarts, **Show the current log** shows what the crashed container wrote. |
| The log cannot be read: the node cannot hand out this container's log | The node's container runtime removed the container or does not answer. pock8s tries again a few times with growing pauses, then offers **Retry**. |

{{< screenshot src="feature-logs/logs-previous-not-yet/compact-dark.png" alt="Logs of the previous container: Previous log not available yet, the reason, that pock8s tries again for 2 minutes, with Retry and Show the current log" caption="Right after a crash" >}}

## Not yet

A regular expression filter and sharing a log as a file are not in this release.

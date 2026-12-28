---
title: Your own descriptors
description: Import a descriptor file into pock8s to add columns, a health rule, sections and relations to one kind, and what an imported file can never do.
linkTitle: Descriptors
weight: 11
---

A descriptor is a small file that makes one kind more comfortable: it adds columns to the kind's list, decides its
health, and adds sections and relations to its detail. pock8s ships descriptors for Flux, Argo CD, cert-manager,
CloudNativePG and Cilium ([Packs](../packs/)). You can import your own from a file. Every kind keeps working without
one; a descriptor only adds to the generic view.

An imported descriptor only changes what pock8s shows. Its actions never run: they are shown with the call they
would make, so you can read what a file asks for, and that is all.

## Open the list

Open the [settings](../settings/), then **Your descriptors**. The list shows every file you imported, each with its
state:

- **Trusted**: you confirmed the file, and its descriptors are at work.
- **Not trusted: changes nothing**: the file is stored, but you have not confirmed it yet. Tap **Review** to see the
  trust prompt again.

Below each file, every descriptor in it says what it does now: **In use**, **In use, in place of the built-in** one it
replaces, **Not used** because another of your descriptors describes the same kind, or **Not used, broken** with the
problem.

{{< screenshot src="feature-settings/descriptors/compact-dark.png" alt="Your descriptors: a trusted file whose descriptor is in use in place of the built-in Flux one and a second one not used for a conflict, and a file that is not trusted yet with Review and Remove" caption="Your descriptors on a phone" >}}

## Import a file

Tap **Import from file** and pick the file. It must be UTF-8 text, at most 256 KiB, with at most 16 descriptors, one
per kind, in YAML or JSON. pock8s checks the whole file first, with the same rules it loads descriptors with: a file
with a problem is not kept, and a list says each problem with its document and line. Fix them and import the file again.

A file that passes is kept as not trusted and opens the trust prompt. You can keep at most 32 files.

## The trust prompt

Nobody reviewed your file for you. The columns and the health it shows come from the file, not from the cluster: a
file can make something failing look healthy. The trust prompt shows what the file would do before it does anything:

- the file, its size and its SHA-256;
- for each descriptor: its name, the kind and versions it is for, the built-in descriptor it replaces (whose columns,
  health and actions are then off for that kind), its columns, whether it decides the health, its sections, relations
  and aliases;
- its actions, each with the exact call, under **Will not run**;
- an earlier file of yours that it replaces.

**Use descriptor** puts the file to work at once. **Cancel** removes it. Back closes the prompt and keeps the file as
not trusted; nothing of it is at work until you confirm it. If pock8s closes before you decide, the file is listed as
not trusted the next time, and **Review** opens its prompt again.

The decision belongs to exactly those bytes. A changed file is a new file with its own prompt; the earlier one stays at
work until you confirm the new one, which then takes its place. If what a file would do changed while its prompt was
open, for example because another file was confirmed meanwhile, the prompt says so and asks again: the focus moves to
that warning, and **Use descriptor** takes no tap for a second, so a tap meant for the old prompt does not confirm the
new one.

A file is shown by the first 16 digits of its SHA-256. If another of your files starts with the same 16 digits, the
prompt says so; compare the whole SHA-256 it shows below.

{{< screenshot src="feature-settings/descriptors-trust/compact-dark.png" alt="The trust prompt: a warning that the file was not reviewed, the file and its SHA-256, the earlier file it removes, and a descriptor that replaces the built-in Flux descriptor, with its columns, health, sections and two actions that will not run" caption="The trust prompt" >}}

## Where your descriptors show

Wherever one of your descriptors is at work, its badge says so, with **Yours:** and the first 16 digits of the file's SHA-256, and
**Replaces the built-in** when it does: under the filter of the kind's list, and at the top of the frame that holds its
sections and relations in an object's detail. That frame says they come from a descriptor file you imported. So health,
columns or sections that come from your file are never mistaken for the cluster's own or the app's.

A heading of your descriptor that looks like one of the app's sections, such as **Status** spelled with a Cyrillic
letter, **Labels** with a capital I or **Status:** with a colon, says **(descriptor)** after it. So does any heading of
yours with a character outside plain ASCII, an accent included, whatever it spells, because no check knows every letter
that looks like another.

{{< screenshot src="feature-detail/detail-descriptor-yours/compact-dark.png" alt="An object's detail with the frame of your descriptor: its badge says Yours with the file's SHA-256 and that it replaces the built-in widget-pack, and two section headings that only look like the app's, LabeIs and Condit1ons, say (descriptor)" caption="Your descriptor in an object's detail" >}}

A kind has at most one descriptor at work: one of yours over a built-in one, and a built-in one over the generic view.
A broken descriptor of yours is not skipped for the built-in one: the kind shows the generic view with the problem, so
you see that your file does not work.

## Remove a file

Tap **Remove** under a file and confirm. Its kinds go back to the built-in descriptor, or to the generic view, at once.
Nothing in any cluster changes.

## The security log

Every import, confirmation and removal writes a line to the app's [security log](../write-safety/#the-security-log) on
the phone, which pock8s does not show, with the file's SHA-256 and the names and kinds of its descriptors, never the
file's text. The line is written together with the change: a change that fails leaves no line, and a line that cannot
be written leaves no change.

If pock8s cannot read your files when it starts, it uses the built-in descriptors alone, and the list says so under
each trusted file: **Not used: your descriptor files could not be read at the last load**.

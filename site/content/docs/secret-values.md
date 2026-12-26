---
title: Show a Secret's value
description: Show and copy one value of a Kubernetes Secret in pock8s after you verify again, for two minutes, and what hides it again and what is logged.
weight: 7
---

pock8s masks a Secret's values everywhere: in lists, in the detail, in the YAML viewer, in the editor and its diff, and
in a manifest you apply. When you need one value, you can show it on the Secret's detail after you verify again with
your fingerprint, face or screen lock. The verification opens that one Secret for two minutes, and each value
is shown by its own tap.

This is the same on production and lab clusters. It needs `get` on the Secret, as `kubectl get secret` does: the API
server decides, pock8s only asks it.

## Show a value

1. Open the Secret and stay on its **Overview**. Under **Other fields**, each key of `data` and `stringData` reads
   "•••• hidden" with its length and has **Show** beside it. So does each annotation under **Annotations**: tools such
   as kapp keep a copy of the whole Secret in one, so pock8s hides the value of every annotation of a Secret.
   Only `last-applied-configuration` has no **Show**.
2. Tap **Show** on the value you need. The system asks for your fingerprint, face or screen lock. The prompt
   names the Secret, its namespace and the cluster.
3. After the verification, that one value is shown in place, below its key, and the line of the key says **shown**.
   Nothing opens on top of the page.
4. For two minutes after the prompt, **Show** on another key of the same Secret shows that value without asking again.
   Each value needs its own tap.

Above the values, a line says how many are shown and counts down: "Hidden in 1:42". The countdown does not extend the
two minutes; nothing does. Another Secret, or the same Secret on another cluster, needs its own verification.

Each value says what it is: text with its size, binary shown as base64 with its size, or empty. `data` values are
stored in base64; pock8s shows them decoded when they are text, and **Base64** shows the value as stored. pock8s reads
each value from the cluster when you tap **Show**, never from the page.

The page and the values can disagree, because the Secret can change while you look at it:

- A value read after a change the page has not shown yet says "Changed since the page was read: this is the value the
  cluster holds now". The page tells this by the value's length only, so a change to a value of the same length is not
  noticed at this point.
- When the page shows a newer version of the Secret, every value shown before it is hidden at once, and its row says
  "The Secret changed after this value was shown. Show again for the current value." The two minutes go on; **Show**
  reads the value again without a new verification. A value read before a change never stays on the screen as if it
  were the current one, whatever its length.

Keys and values are drawn as text: control, zero-width and direction characters, invisible fillers such as the blank
braille pattern, and variation selectors show as their code (`‹U+202E›`), so a value cannot reorder or hide what is
drawn around it. The one exception is a single emoji or text presentation selector right after an emoji, which only
picks how that emoji looks.

## When values are hidden again

Every value is hidden, and the next **Show** asks for a new verification, when:

- you tap **Hide all** (on a shown value or above the values) or press **Esc** on a keyboard,
- the two minutes since the prompt are over,
- pock8s locks or goes to the background, also when the screen turns off,
- you leave the Secret: back, another object, another tab of the detail, or another screen.

The page then says why: "Values hidden: the app locked or went to the background", "the two minutes are over", or
"Values hidden".

Nothing is shown when you cancel the prompt, when the app locks during it, when the Secret was deleted and made again
under its name (that is another Secret, which needs its own verification), when a key is no longer in the Secret, or
when the security log could not record the reveal.

## Copy a value

**Copy** below a shown value copies the whole value as it is shown (decoded text, or base64 for a binary value or
after **Base64**), exactly, and only when you tap it. The copy is marked as sensitive and taken off the clipboard after
60 seconds and when pock8s locks, see [The clipboard](../app-lock/#the-clipboard). The notice that says so goes when
the copy is off the clipboard, and when pock8s locks.

Other copies from pock8s leave out control characters and turn CR LF into LF, so a pasted log line cannot act in a
terminal. A Secret's value is a credential, and one changed character makes it a wrong one, so its copy keeps every
character. When a value holds control characters, CR LF, or invisible characters that the screen shows as a
`‹U+…›` marker (zero-width characters, characters that change the direction of text) or a variation selector, even the
one that only picks how an emoji looks, its row says so before you tap: "Contains control or invisible characters;
they are copied as they are." A tab does not count. **Base64** shows the value as stored, which has none.

The text of a value is not selectable, so **Copy** is the one way to the clipboard.

## Large values

The page draws at most the first 16,384 characters of a value and says so above it: "Shown in part: the first 16384
of 26400 characters". **Copy** and **Base64** stand above such a value, not below it. **Copy** takes the whole value up to 262,144 characters (256 Ki). Android hands a copy to the
system in one message of limited size, so a longer value is not copied at all, and its row says "Too large to copy"
instead of offering **Copy**. If the system refuses a copy all the same, pock8s says the value could not be copied, and
the clipboard is as it was.

## What is kept and logged

- The security log records one line per reveal: that values of the Secret `<namespace>/<name>` on that cluster were
  shown. It holds no key, no value and no hash of one.
- For a list of Secrets, a search and a Secret you open, pock8s keeps no value of `data`, `stringData` or an
  annotation without a reveal. The cluster sends them along with a Secret you open, and often with a list (in the
  annotation of `kubectl apply`, for example), and pock8s drops them as soon as it has read the answer. What the read
  itself leaves in memory stays until the memory is reused.
- A value is never written to disk, never in the app's saved state, never logged and never in an error. When the
  reveal ends, pock8s drops the value and overwrites the copy it holds; the copies that Android's text drawing and the
  read from the cluster leave in memory are not under its control and stay until the memory is reused. While pock8s is
  in the background, the reveal has ended.
- Every window of pock8s blocks screenshots, screen recording and the recent apps preview (`FLAG_SECURE`), also while
  a value is shown.
- A shown value is marked as a password and as sensitive data for accessibility services. On Android 14 and later,
  only accessibility tools get its text while it is shown: services that declare themselves such, as TalkBack does,
  so a screen reader reads it when you move to it; other accessibility services you allowed do not get it. Below
  Android 14, like the screen, every accessibility service you allowed gets its text while it is shown. pock8s
  announces only that values are shown or hidden, never a value or its key.

## Not yet

- The YAML viewer and the editor keep every value masked; you show values on the Overview only, and a manifest's
  sealed values under **Sealed values** on the [apply screen](../apply/#a-secret-in-the-manifest).
- The `last-applied-configuration` annotation stays masked: it repeats every value of the Secret.

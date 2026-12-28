# 0006: A typed text can answer a hold

Status: accepted (25 December 2026)

## Context

On a production cluster, and on every cluster behind a write window, a reversible or small write is confirmed by holding its
button for one second (spec, "Production guard rails"). A hold is there so that a stray touch sends nothing. Somebody who cannot
keep a finger or a key still for a second cannot give it: a tremor ends it, a switch or a voice control has no hold at all. Only a
screen reader had another way, its long press. The guard decides what a write needs, so another way to answer is a change of the
guard's rules. `CONTRIBUTING.md` asks for an issue before such a change. The repository had no public issues when this one was made,
so this record stands in for it.

## Decision

- Where the guard asks for a hold it also takes the typed text that it asks for at T3: the object's name, or the number of objects
  when there are several. A text that is typed exactly is harder to give by accident than a hold, so this answers for the hold.
- **The guard takes both answers on every cluster, whatever is chosen.** It never reads the choice. The choice only says which of
  the two the confirmation asks for, so a setting that is wrong, old or changed cannot make a write easier to confirm.
- Nothing else moves. A sheet that is only pressed takes no text. A write at T3 takes the typed text only and never a hold. The dry
  run, the receipt of a diff, the write window, the wait before a delete and the refusal of a covered tap stay as they are.
- The choice is made per cluster, beside its environment, and is Hold until somebody chooses. Typing is offered on every cluster
  and required by none, production included.
- It is stored in the cluster's settings document as `confirmation.hold`, `hold` or `type`. `PlanWrite` reads it when a
  write that asks for a hold is planned, and waits at most a second for the store to answer. A value that cannot be read, from a
  newer version or a damaged document, means typing, the answer that takes more care.
- Changing it asks for no fingerprint and writes no line in the security log, in both directions, because neither answer is the
  weaker one.

## Consequences

- Whoever chooses typing has the on-screen keyboard over a part of the confirmation, and a long name to type. The name stays
  whole and visible above the field.
- A sheet that asks for the text in place of a hold opens its field at once; only a write at T3 waits for the dry run first. An
  action of a pack waits for its dry run in both ways, as it did.
- The button of **Reset vault** is held too and has no other way yet. It is no write to a cluster, and the vault that is reset
  may be the reason no setting can be read.
- There is no choice for all clusters at once. One can come later as the default of the clusters where nobody chose; the document
  writes only what was chosen, so that needs no migration.

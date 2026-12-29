# 0009: One script makes a release, and the key comes from a secret store

Status: accepted (26 December 2026). It adds to [0008](0008-releases-signed-locally.md), and prepares Google Play, which begins with 1.0.0.

## Context

The maintainer's half of a release was a list of commands, and the release key lay on that computer all the time. The sibling app poctos
is released to Google Play too, and there two procedures could drift apart. pock8s follows it to Google Play with 1.0.0.

## Decision

- `scripts/release.sh` runs the maintainer's half: it checks the tag and what GitHub built, signs, and stops, so that the APK can be tried;
  the stage `publish` then makes the release public. What makes a release right stays in `tools/sign-release.py`.
- The key comes from the maintainer's OpenBao when it signs, into a folder in memory that goes when the step ends. Its certificate must be
  the one that the entry names and the one that this repository names. Publishing needs no key.
- The scripts and tools are those of poctos but for names, the half for Google Play included. One line, `NO_PLAY_BUNDLE` in
  `tools/sign-release.py`, can switch that half off: the script then says so and goes on with GitHub, and a bundle in the draft is refused.
  It was off until the build made a bundle.
- From 1.0.0 one release goes to both, from one tag and one build of GitHub's. The upload to Google Play comes first and GitHub last,
  because Google can refuse an upload and a public release cannot be taken back. GitHub waits for the upload only, not for Google's
  review: the version is public on Google Play when Google has approved it. The upload may use a service account of Google's, for testing
  tracks unless the maintainer names production and confirms it. No workflow gets a key or that account.

## Consequences

- A release depends on a server. `--local` signs with a keystore from a medium when it cannot be reached.
- The login to OpenBao becomes what has to be guarded: its token lies in a file and can fetch the key until it expires or is revoked.
- A change of the scripts or of `tools/sign-*.py` is made in both repositories.
- `scripts/fastlane` pins about a hundred gems, which the upload to Google Play runs. The folder is the same in both repositories.

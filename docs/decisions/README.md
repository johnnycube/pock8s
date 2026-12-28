# Decisions

Why some things are as they are. A record is short: what the question was, what was decided, and what follows from it. A decision
that changes gets a new record, and the old one says which. The decisions about the product are in the [spec](../spec.md),
"Summary and decision log", what is planned in the [roadmap](../ROADMAP.md).

| | Decision |
| --- | --- |
| [0001](0001-review-decisions.md) | The first release's scope, security rules and architecture |
| [0003](0003-android-network-security.md) | Android hardening: network security, local network access, windows, backups, the encrypted database |
| [0004](0004-terminal-emulator-core.md) | The terminal emulator core is pure Kotlin of our own, bounded against hostile output |
| [0005](0005-tools-without-plugins.md) | Checks run from pinned artifacts, not from Gradle plugins |
| [0006](0006-typed-answer-to-a-hold.md) | A typed text can answer a hold, chosen per cluster and never the weaker answer |
| [0007](0007-time-limits-follow-the-phone.md) | A login and a request to open a cluster wait as long as the phone's time to take action asks, within bounds |
| [0008](0008-releases-signed-locally.md) | GitHub builds a release, the maintainer signs it on their own computer |
| [0009](0009-one-release-script.md) | One script makes a release, and the key comes from a secret store |
| [0010](0010-demo-cluster.md) | The demo is one made-up cluster in every build, chosen by a fixed id and answered from memory |

There is no 0002. The number was not used, and the others keep theirs because the code cites them.

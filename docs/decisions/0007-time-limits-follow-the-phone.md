# 0007: Waits for a person follow the phone's time to take action

Status: accepted (25 December 2026)

## Context

Android has a setting for people who need longer to act, **Time to take action**, from ten seconds to two minutes. The wait before a
delete already followed it. A login in the browser had five minutes and another app's request to open a cluster one minute, for
everybody. Both limits also protect: while a login waits, the time in the background does not lock the app, and a request must not
open something long after somebody asked for it.

## Decision

- What waits for a person has a least time, and longer where the phone asks for it: the larger of the least time and the asked
  time multiplied by the number of actions the wait is for (`waitLimit`). At most two minutes are taken for one action, the longest
  choice Android offers, whatever the platform answers.
- **A login counts as four actions**: the account, the password, a second factor, the consent. It has five minutes,
  and up to eight with the longest choice. Below 75 seconds the setting changes nothing. A time that is no whole number of
  minutes is rounded up to one, so the message of a login that ran out names the time it had.
- **A request to open a cluster counts as one action**: one minute, up to two.
- The time is read once, when the wait begins, and holds for that wait. A change of the setting applies to the next one.
- **The lock counts the login's own limit.** `PendingLogins` hands out the limit, and `AppLock` asks it as the login starts, so the
  lock cannot be held off longer than the login runs, and a login is not locked away while it still has time. With two logins, the
  later end counts.
- A message that goes away by itself stays as long as the phone asks for a message of its kind.
- **Three times stay fixed**: the write window, the time a Secret's values are shown, and the longest port-forward. They bound what
  somebody else could do with an unlocked phone, and each can be started again.

## Consequences

- With the longest choice the app can stay unlocked in the background for eight minutes during a login, three more than before.
  Turning the screen off and locking the device still lock at once.
- While the setting is on **Default**, Android answers with the longest time an enabled accessibility service asks for. The bound of
  two minutes holds that as well.
- The message of a login that ran out names the time that login had, not a fixed five minutes.
- The identity provider's own limit for the login's code is not ours to change. Many accept it for about a minute.

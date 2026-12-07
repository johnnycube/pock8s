<!--
  Draft for the next release. Rename to v<version>.md when the release is cut; the site and the release workflow read
  only v*.md.
-->

## Fixed

- **The previous log of a container that just crashed says that it is not available yet.** For up to about a minute
  and a half after a crash the node cannot hand out the previous log. pock8s 0.1.4 and earlier showed the node's
  "unable to retrieve container logs for ..." as if the container had written it. The log screen now says "Previous
  log not available yet", why, and asks again by itself every few seconds for 2 minutes while you look at it;
  **Retry** asks again after that. Until the container restarts, **Show the current log** shows what the crashed
  container wrote. If the node cannot hand out the current log, the screen says so and offers **Retry**.

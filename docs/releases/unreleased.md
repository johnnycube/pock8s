<!--
  Draft for the next release. Rename to v<version>.md when the release is cut; the site and the release workflow read
  only v*.md.
-->

## Open a cluster from another app

- Another app can now ask pock8s to open one of your clusters by the address of its Kubernetes API server. poctos 0.5
  does this with **Open in pock8s**. When the request brings a locked pock8s to the front, one matching cluster opens
  after your unlock and a bar says that another app asked; several give you the choice, and none says so and does
  nothing else. Every other request asks first, and so does every request while an edit, a manifest, a shell, a
  port-forward, a cluster's settings, a sign-in or adding a cluster is open. Nothing opens while pock8s is not on the
  screen. Addresses of the phone itself (`localhost`, `127.0.0.1`, `::1`) are not read. The guide's page "Open from
  another app" says how.
- **Security:** this adds a third exported component, `OpenClusterActivity`. It needs no permission, takes no web links,
  reads one list of `https://` addresses and nothing else, sets no result, and keeps the request in memory for at most
  a minute; a lock drops it. It reads the addresses with a class loader that loads nothing, so no object of the other
  app is built in pock8s. It can do no more than the launcher: bring pock8s to the front behind its lock. The release
  manifest check now also refuses links (`BROWSABLE`) on any component but the sign-in link.
- Not yet tried on a device or together with poctos.

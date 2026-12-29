<!--
  Draft for the next release. Rename to v<version>.md when the release is cut; the site and the release workflow read
  only v*.md.
-->

## New since 1.0.0

### Google Play

- **The login link on Android 16 and older.** Google signs pock8s with a third key for these versions, and the website did not name its
  certificate. So Android did not open the pock8s link in an app from Google Play by itself. The website names it now, beside the two for
  Android 17 and newer. The [installation guide](https://pock8s.johanneskueber.com/docs/install/) has all three, for those who check who
  signed their install.
- **A new short description** in the stores: "Kubernetes on your phone: browse, logs, YAML and a shell, with guarded writes".

## Known problems

The known problems in the [notes of 1.0.0](https://github.com/johnnycube/pock8s/releases/tag/v1.0.0) are still there. One more is known:

- **Sign in through the pock8s link, with 1.0.0 from Google Play on Android 16 and older.** Android does not open the link in pock8s by
  itself until the website names the certificate that these versions see. Until then the browser shows "pock8s did not open": tap
  **Return to pock8s** there, or turn the link off in the cluster's settings and log in through the loopback address. The link is off unless
  you turned it on, and the APK from GitHub is not affected.

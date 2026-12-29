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

### Lists

- **The last rows above the keyboard.** While you type in the filter of a list, in the search of a YAML text or in the filter of a log,
  the rows now end above the keyboard. Before, the last ones lay under it, however far you scrolled. A log that follows shows its newest
  line there. The details beside a list on a tablet end above the keyboard too.
- **The last row clear of a floating taskbar.** On a tablet with gesture navigation, a slow swipe up brings a taskbar that floats over the
  app and covered half of the last row. In a large window lists have room below their last row now, so it scrolls clear of the bar.
  So do the settings, the licences, the pages of a cluster and the objects of a manifest.
- **The question of another app to open a cluster** has no blank strip under its buttons any more on a tablet with a taskbar.

## Known problems

The known problems in the [notes of 1.0.0](https://github.com/johnnycube/pock8s/releases/tag/v1.0.0) are still there. One more is known:

- **Sign in through the pock8s link, with 1.0.0 from Google Play on Android 16 and older.** Android does not open the link in pock8s by
  itself until the website names the certificate that these versions see. Until then the browser shows "pock8s did not open": tap
  **Return to pock8s** there, or turn the link off in the cluster's settings and log in through the loopback address. The link is off unless
  you turned it on, and the APK from GitHub is not affected.

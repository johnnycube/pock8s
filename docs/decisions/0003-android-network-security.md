# 0003: Android platform hardening, network security and database encryption wiring

Date: 5 December 2026. Status: accepted.

The question was what the Android shell must enforce so that the rules of [0001](0001-review-decisions.md) hold on a real device.
This record says what it enforces, how a user-approved `http://` homelab cluster can work
under a strict network security config, and how SQLCipher is wired. Code references are to `app-android`
and `build-logic` unless stated otherwise.

## minSdk 30

Decided in `0001`. `gradle/libs.versions.toml` sets `android-min-sdk = "30"` for every Android module. API 30
is the first level with `setUserAuthenticationParameters(timeout, AUTH_BIOMETRIC_STRONG | AUTH_DEVICE_CREDENTIAL)`
for per-use device credential authentication, which the vault needs. It also lets the shell use
`onActivityPreCreated` (API 29) without a version check.

## Network security config

`res/xml/network_security_config.xml`, referenced from the manifest:

- `base-config cleartextTrafficPermitted="false"`. No `domain-config`: cluster hosts are user data and unknown at
  build time, so a per-host exception cannot live in a resource.
- Trust anchors `system` only. No `user` source and no `debug-overrides`, in debug builds neither: a CA installed by a
  device administrator or a malicious profile can never intercept cluster or identity provider traffic.
- `PlatformConfigTest` pins the file, so a `domain-config` added while debugging fails the build.

What the trust anchors cover: only TLS connections that use the platform default `TrustManager`, which means
clusters on `SystemRoots` and the OIDC identity providers. A kubeconfig CA replaces the system roots for its cluster
only (`0001`) through that cluster's own `X509TrustManager` in the transport. The network security config is
not consulted for it and user CAs stay out of it because the trust manager is built from the kubeconfig bytes alone.
Pinning (`Pinned`, TOFU) is likewise done in the transport, not with `<pin-set>`, because pins are per cluster and
created at run time.

Certificate transparency enforcement in the network security config of newer Android releases is to be evaluated
when the transport exists; it only applies to system roots and must not affect private homelab CAs.

### How an opted-in `http://` homelab cluster works

Decided in `0001`: `http://` only after an explicit opt-in per cluster on the import review screen, with a permanent
badge, never on production, and never with credentials. Findings from the OkHttp 5.5.1 and Ktor 3.6.2 sources:

1. OkHttp enforces the policy. `RealRoutePlanner.planConnectToRoute` throws
   `UnknownServiceException("CLEARTEXT communication to <host> not permitted by network security policy")` for every
   plain-text route when `Platform.get().isCleartextTrafficPermitted(host)` is false. On Android that method is
   `NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted(hostname)` (`Android10Platform`,
   `AndroidPlatform`). `Platform` is a process-wide singleton (`resetForTests` is internal API), so there is no
   per-client override. The Ktor OkHttp engine inherits this, and so does `HttpURLConnection`.
2. The policy cannot change at run time. `NetworkSecurityPolicy` has no public setter and `domain-config` is a
   compiled resource; matching by IP range does not exist.
3. Loosening the base config (`cleartextTrafficPermitted="true"`) would allow cleartext to every host, including
   identity providers and every https cluster after a redirect. Rejected.
4. The Ktor CIO engine does not consult the policy. `ktor-client-cio` and `ktor-network` contain no reference to
   `NetworkSecurityPolicy` and open plain NIO socket channels; Android documents the flag as best effort that plain
   sockets do not honour. (A debug `StrictMode` policy with `detectCleartextNetwork().penaltyDeath()` would still
   kill the process; do not enable that penalty.)

Recommendation for `kube-kmp-transport` and `data-kube`:

- All `https://` clusters and all identity providers use the OkHttp engine. The strict policy stays a fail-closed
  second line: if any bug, redirect or misconfiguration sends one of these requests over `http://`, OkHttp refuses
  it. Configure `followSslRedirects(false)` as well.
- An `http://` cluster with the opt-in gets its own Ktor client on the CIO engine, created only from a domain value
  that proves the opt-in (for example a `Transport.PlainHttpAcknowledged(host, port)` case that the import review
  screen alone can build, mirroring `InsecureAcknowledged`). That client:
  - accepts requests only for the exact scheme, host and port of that cluster and fails anything else (an
    interceptor or a request validator, not convention);
  - never follows redirects (`followRedirects = false`);
  - has no `Authorization`, client certificate or cookie handling installed: no `CredentialSource` is attached to
    the cluster at all, which the domain rejects at import (typical setups are `kubectl proxy` or an anonymous
    read-only endpoint);
  - is created per `ClusterGraph` and closed with it.
- The domain invariant "production never allows insecure TLS or http" stays the authority; the SQL CHECK backs it.
- Instrumented test: a request to `http://` through the OkHttp-based client fails with the cleartext
  error, and the CIO client refuses a request to any host but its own.

## Local network permission (Android 17)

Android 17 adds local network protection
(developer.android.com/privacy-and-security/local-network-permission). For an app with `targetSdk` 37 on an
Android 17 device, every connection to the local network needs `android.permission.ACCESS_LOCAL_NETWORK`, a runtime
permission (protection level `dangerous`) in the `NEARBY_DEVICES` group. Without it the platform drops the traffic:
a TCP connect is not refused, it times out, which `kube-kmp` reports as a connect timeout and which would look like
a dead cluster. There is no manifest-only opt-out for an app that targets 37. Loopback is not local network, so the
OIDC loopback receiver on `127.0.0.1:8000`/`18000` keeps working. Local network means the broadcast-capable
interfaces (Wi-Fi, Ethernet), not cellular and not a VPN
(developer.android.com/privacy-and-security/local-network-definition).

How pock8s handles it:

- The manifest declares `ACCESS_LOCAL_NETWORK` and `ACCESS_NETWORK_STATE` (normal, install-time). The second one is
  only used to see whether a VPN carries an address.
- `CheckLocalNetwork` runs in the session gate (`DefaultClusterSessions.admit`, after consent, before the TOFU
  probe) and in `ProbeServer`, before any socket is opened. While the permission is missing and the host is on the
  local network it returns `KubeFailure.LocalNetworkDenied(server, permission)`. A connectivity failure that slips
  past it (a name that resolved differently a moment later) is explained the same way afterwards.
- `AndroidLocalNetworkAccess.isOnLocalNetwork` decides per host: loopback and addresses outside the local ranges
  never; a literal in the ranges of `LocalNetworkAddresses` (RFC 1918, `169.254/16`, `100.64/10`, multicast,
  `fe80::/10`, `fc00::/7`, `ff00::/8`) unless the active network is a VPN with a non-default route that matches it
  (WireGuard `AllowedIPs`, Tailscale subnet routes); `.local` names always, without resolving, because mDNS itself
  needs the permission; other names by resolving them (DNS to the configured resolver is not gated) with a 3 second
  limit. ULA is not named by the definition; it is treated as local because the cost of a wrong guess is a prompt,
  while the other guess would be a cluster that silently times out.
- The permission state: not required (before Android 17 or a lower target), granted, not asked, denied, denied
  permanently. The platform does not report "don't ask again" directly; `shouldShowRequestPermissionRationale` is
  true only between the first and the final denial, so the adapter remembers in private preferences that it saw it
  true once, and false after that means permanent.
- UX: the failure's text is the explanation ("pock8s needs local network access to reach clusters on your LAN") and
  its action, `FailureResolution.LOCAL_NETWORK`, is a "Grant access" button. The system dialog appears only after
  that tap, never by itself. After a denial the text says so and the button asks again; after the final denial the
  button reads "Open settings" and opens the app details page, and the app checks again when the user returns.
  After any answer `RequestLocalNetworkAccess` renews the clusters the gate refused, so their screens reconnect
  without a retry.
- Tests: `adb shell pm grant|revoke io.github.johnnycube.pock8s android.permission.ACCESS_LOCAL_NETWORK`
  switches the state on an emulator; `pm clear-permission-flags ... user-fixed` resets "don't ask again".
- Seen on the API 37 emulator (Google APIs image): without the permission a TCP connect from the app's uid to
  `10.0.2.2` times out while the shell's succeeds, and loopback is reached. The system dialog uses the Nearby devices
  wording ("find, connect to, and determine the relative position of nearby devices"), and the app settings list the
  permission under "Nearby devices"; the app's own explanation is what names the LAN. The second denial sets
  `USER_FIXED`, which the app reports as permanent and answers with "Open settings". A grant takes effect for the
  app's running process (a `run-as` shell without a running app process stayed blocked); a revoke kills the process.

## Window protection

- `SecureWindowPolicy` is registered in `Pock8sApplication.onCreate` with `registerActivityLifecycleCallbacks` and
  hardens every activity in `onActivityPreCreated`, before the first frame: `FLAG_SECURE` (screenshots, screen
  recording, casting to insecure displays, recents preview) and, on API 31+, `Window.setHideOverlayWindows(true)`.
  The manifest requests `HIDE_OVERLAY_WINDOWS` (normal permission, granted at install). Activities do nothing
  themselves. Compose dialogs and popups inherit `FLAG_SECURE` through their default `SecureFlagPolicy.Inherit`; a
  raw `android.app.Dialog` must call `SecureWindowPolicy.harden(window)`.
- Obscured touches: `ObscuredTouchGuard` in `ui-kit` (`ui/guard/ObscuredTouch.kt`, the flags read in `androidMain`,
  nothing refused elsewhere) refuses a tap when any event of the gesture carries `FLAG_WINDOW_IS_OBSCURED` or
  `FLAG_WINDOW_IS_PARTIALLY_OBSCURED`: it takes the release in the initial pass, so no click follows, while a drag that a
  scrolling parent took goes on. A hold to confirm refuses the whole gesture. It says above the control that another app
  is drawing over pock8s. The write confirmations and the hold to confirm have it built in; the button and the picker's
  row that open a write window, Show of a Secret's value, the trust screen's Pin and Accept, the login server's Allow, the
  descriptor's Use, Helm's Show values, the open-cluster question and every control that sends a write without a sheet are
  wrapped in it; `ObscuredTouchArchitectureTest` lists them and fails when one stands outside. The lock screen uses
  `Modifier.rejectObscuredTouches` with words of its own. It is deliberately not app-wide: a screen dimmer sets the same
  flags. So does another app's picture-in-picture window, wherever it lies on the screen and on every Android version,
  since `setHideOverlayWindows` does not hide it. The keyboard, the system bars and an accessibility service's overlay are
  trusted windows and set neither flag, on Android 11 too (read in the platform's `InputDispatcher` of Android 11 and 14,
  not tried on a device).
- Notifications (port-forward, alerts, later): channels are created with
  `lockscreenVisibility = Notification.VISIBILITY_PRIVATE`, every notification sets `VISIBILITY_PRIVATE` and a
  public version without cluster names, namespaces or object names. Nothing secret is put into a notification, a
  `PendingIntent` extra or a shortcut.
- Keyboard and clipboard hygiene: secret and token fields use password
  keyboard options with autocorrect off; copies that may hold a secret set `ClipDescription.EXTRA_IS_SENSITIVE` (API 33+,
  the same key before) and are cleared after 60 seconds and on lock while the clipboard still holds them (spec,
  "Security model"; `SensitiveClipboard` in `app-android`). Selected text and text field copies go through the same
  path (`ProvideClipboard`, `GuardedClipboard` in a platform window), and every copy loses the control characters a
  terminal acts on.

## Backups

`allowBackup="false"` stays. `data_extraction_rules.xml` (API 31+) excludes `root`, `file`, `database`, `sharedpref`,
`external` and the device-protected `device_root`, `device_file`, `device_database`, `device_sharedpref` from both
`cloud-backup` (with `disableIfNoEncryptionCapabilities`) and `device-transfer`. `backup_rules.xml` (API 30) excludes
the same nine domains. `PlatformConfigTest` checks both files.

## Release hygiene

- R8 (`proguard-rules.pro`): `-assumenosideeffects` removes every `android.util.Log` call, `-assumevalues` makes
  `Log.isLoggable` false so guarded blocks disappear. The release APK of this change contains no `android.util.Log`
  invocation (checked with `dexdump`). Ktor logging is never installed in release builds.
- A release build type with `isDebuggable` or `isJniDebuggable` fails configuration (`androidComponents.finalizeDsl`).
- `verifyReleaseManifest` (task class in `build-logic`, run by `check`, `assembleRelease` and `releaseApk`) reads the merged
  release manifest and fails if it is debuggable or `testOnly`, if it lacks `allowBackup="false"` or this network security
  config, if it allows cleartext traffic, if a component is exported that is not on the allow-list (`MainActivity`,
  `LoginLinkActivity` and `OpenClusterActivity`; components guarded by `android.permission.DUMP`, such as the androidx
  profile installer receiver, are accepted because only the system holds it), or if an exported activity lacks
  `android:taskAffinity=""`. A component whose `android:exported` is anything but a plain `false`, such as a resource,
  counts as exported. It also fails when the permissions the manifest asks for or declares, or the other apps it wants to
  see, are not exactly those of `ReleasePermissions` (docs/RELEASING.md, "The permissions").
- The OAuth redirect activity, `LoginLinkActivity`, is the second exported component. It is on
  `allowedExported` in `app-android/build.gradle.kts`, has `android:taskAffinity=""`,
  `android:excludeFromRecents="true"`, `android:noHistory="true"` and one `autoVerify` filter for exactly
  `https://pock8s.johanneskueber.com/oidc/callback`, and is written for a hostile
  sender: it reads only the data of a `VIEW` intent, logs nothing, and the library ends or completes only a waiting
  login whose one `state` matches, then checks `iss`. It brings the app to the front only when a login took the URL
  as its answer, so a forged intent cannot close the Custom Tab. `LoginLinkTest` pins the filter and that behaviour.
- The entry that opens a cluster for another app, `OpenClusterActivity`, is the
  third. It has no `android:permission`, `android:taskAffinity=""`, `noHistory`, `excludeFromRecents`, and one filter
  with the action `io.github.johnnycube.pock8s.action.OPEN_CLUSTER` and `DEFAULT`, no data and no `BROWSABLE`. It reads
  one string array, sets no result, starts `MainActivity` with the launcher's intent and finishes (spec, "Open from
  another app"). `verifyReleaseManifest` also fails when any component but `LoginLinkActivity` has a filter with
  `BROWSABLE` (`allowedBrowsable`), so no web page reaches the new entry. `OpenClusterTest` pins its shape and behaviour.

## Module dependency rule

`build-logic` is an included build with the plugin `pock8s.module-dependencies`, applied once in the root build
file. It adds `checkModuleDependencies` to every module and makes `check` depend on it, so new modules are covered
without editing their build files. The rule reads declared dependencies from the declaration configurations
(`*Api`, `*Implementation`, `*CompileOnly`, `*RuntimeOnly`) and ignores plugin tool configurations.

The table is the rule as first decided. Modules that came later, such as `terminal-core`, `data-helm` and `data-kube-writes`, have
rows of their own in `ModuleDependencyRules.kt`, which is what the build checks.

| Module | May depend on (production) |
| --- | --- |
| `domain` | no module; externals `kotlin-stdlib`, `kotlinx-coroutines-core`, Metro `runtime` |
| `domain-testing`, `navigation`, `descriptors` | `domain` |
| `ui-kit` | `domain`, `navigation` |
| `data-*` | `domain`; only `data-kube` may use `kube-kmp-*` |
| `feature-*` | `domain`, `ui-kit`, `navigation` |
| `ui-testing` | `domain`, `navigation`, `ui-kit` |
| `app-*` | every module except other shells, `domain-testing` and `ui-testing` |

Test configurations (names containing `test`) may also use `domain-testing` and `ui-testing`. Debug configurations of
the app (names starting with `debug`) may use `domain-testing`, which serves the demo clusters until `data-kube`
exists; release configurations may not. No module but `data-kube` may declare a
`kube-kmp-*` artifact, in any configuration, the app shell included. A module whose name fits no row fails the check.

Adding a module: name it after its layer (`data-…`, `feature-…`, `app-…`) and it is classified by prefix. A module of
a new kind needs a `ModuleKind` entry and a row in `allowedProjectKinds` in `ModuleDependencyRules.kt`, plus a unit
test. The planned `background` module of the spec is such a case and must be classified when it is created.
`ModuleDependenciesPluginTest` builds throwaway projects with Gradle TestKit and shows that a feature depending
on an adapter fails `check`, as do `kube-kmp` outside `data-kube` and an unclassified module. Konsist rules on
imports are still open; this check covers module edges only.

## Database encryption: SQLCipher wiring

Artifacts checked on Maven Central on 5 December 2026:

- `net.zetetic:sqlcipher-android:4.22.0` (latest stable on 27 December 2026, with SQLite 3.55.0). Depends on
  `androidx.sqlite:sqlite:2.7.0` at runtime.
- `app.cash.sqldelight:android-driver:2.4.1` (in the catalog). Depends on `androidx.sqlite:sqlite` and
  `sqlite-framework` 2.7.1, so both meet on `androidx.sqlite` 2.7.1, the latest stable.
- Do not use `net.zetetic:android-database-sqlcipher`; it is the deprecated predecessor.

Wiring, in the Android source set of `data-db` (`SqlCipherDatabases`):

```kotlin
// Once per process, before the first database access.
System.loadLibrary("sqlcipher")

// `key` comes from `DatabaseKeyStore`, see below.
val driver = AndroidSqliteDriver(
    schema = Pock8sDatabase.Schema,
    context = context,
    name = context.noBackupFilesDir.resolve("pock8s.db").absolutePath,
    factory = SupportOpenHelperFactory(rawKey(key)), // net.zetetic.database.sqlcipher
    callback = object : AndroidSqliteDriver.Callback(Pock8sDatabase.Schema) {
        override fun onConfigure(db: SupportSQLiteDatabase) {
            super.onConfigure(db)
            db.setForeignKeyConstraintsEnabled(true)
            db.query("PRAGMA secure_delete = ON").close()
        }
    },
)
```

- Key: 32 random bytes from `SecureRandom`, wrapped with an AES-256-GCM AndroidKeyStore key (StrongBox when
  available, else TEE, never software), `setUnlockedDeviceRequired(true)`, no per-use authentication; the wrapped
  blob lives in `noBackupFilesDir`. The key goes to SQLCipher as a raw key, the UTF-8 bytes of `x'<64 hex chars>'`,
  so SQLCipher skips its PBKDF2 step, which only makes sense for passphrases.
- `SupportOpenHelperFactory` keeps the byte array and uses it whenever the helper opens the database. So the factory and
  the driver live in `AppGraph` once, and the key exists once; the caller wipes its own copy.
- The file is named by an absolute path in `noBackupFilesDir`: SQLCipher's helper ignores `useNoBackupDirectory` and would put
  a relative name into the backed-up databases directory. `SqlCipherDatabasesTest` checks on a device where the file lands and
  that it is encrypted. Backups are off either way.
- WAL is not turned on. The three-argument constructor `SupportOpenHelperFactory(key, hook, enableWriteAheadLogging = true)` does
  it if the store ever needs concurrent readers. `SQLiteDatabaseHook.postKey` could set `PRAGMA cipher_memory_security = ON` if
  the cost is acceptable; measure first.
- R8: the AAR's consumer rules have to keep the JNI-called classes of `net.zetetic.database`; a `-keep` rule in
  `app-android` is for the case that a release build crashes on open.
- `PRAGMA cipher_integrity_check` is not run on open; a corrupted or wrong-key database surfaces as an exception on the first
  query. What the app does then, and when it may give the database up, is in the spec, "Persistence".
- Desktop and iOS keep their own drivers; key handling there is decided when those targets start.

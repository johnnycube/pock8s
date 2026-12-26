package io.github.johnnycube.pock8s.buildlogic

/**
 * What the merged release manifest may ask of Android and declare to it, each entry as [ReleaseManifestRules.declarations]
 * writes it, with the reason it is there. `verifyReleaseManifest` compares the list with the manifest in both directions: an
 * update of a library that brings a permission stops the build, and so does an entry that nothing needs any more. An entry that
 * changes here also changes in docs/RELEASING.md, "The permissions", which names the other places that tell users.
 */
object ReleasePermissions {
    val allowed: Map<String, String> = mapOf(
        "uses-permission android.permission.INTERNET" to
            "Connects to the clusters and identity providers of the user.",
        "uses-permission android.permission.ACCESS_LOCAL_NETWORK" to
            "Reaches clusters on the LAN from Android 17 on; asked when the user taps Grant access.",
        "uses-permission android.permission.ACCESS_NETWORK_STATE" to
            "Sees whether a VPN carries a LAN address, so that the local network is not asked for without need.",
        "uses-permission android.permission.HIDE_OVERLAY_WINDOWS" to
            "Keeps the windows of other apps from covering a confirmation.",
        "uses-permission android.permission.CAMERA" to
            "Scans a kubeconfig QR code; asked when the user picks that source.",
        "uses-permission android.permission.FOREGROUND_SERVICE" to
            "Keeps a port-forward running while another app is in front.",
        "uses-permission android.permission.FOREGROUND_SERVICE_SPECIAL_USE" to
            "The type of that service: no defined type fits a listener on 127.0.0.1.",
        "uses-permission android.permission.POST_NOTIFICATIONS" to
            "Shows the notification of a running port-forward, with Stop; asked after the first one starts.",
        "uses-permission android.permission.USE_BIOMETRIC" to
            "From androidx.biometric: unlocks the app and its vault.",
        "uses-permission android.permission.USE_FINGERPRINT" to
            "From androidx.biometric: the older name of USE_BIOMETRIC, for Android 8.1 and older.",
        "permission io.github.johnnycube.pock8s.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION protectionLevel=signature" to
            "From androidx.core: keeps other apps from sending to receivers that the app registers while it runs.",
        "uses-permission io.github.johnnycube.pock8s.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION" to
            "From androidx.core: the app holds the permission above itself.",
    )
}

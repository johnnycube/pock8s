package io.github.johnnycube.pock8s.domain.model

/** Whether the app's notifications can show: the forwards' notification is how a forward stays visible (M5-4). */
enum class NotificationPermission {
    /** They show. */
    GRANTED,

    /** Android 13 or newer and never asked: the system dialog can ask. */
    NOT_ASKED,

    /** Denied once: the system dialog can ask again. */
    DENIED,

    /** Denied for good: only the app's settings can allow it. */
    DENIED_PERMANENTLY,

    /** Allowed, but the user turned the app's notifications or the forwards' channel off in the settings. */
    BLOCKED,
    ;

    val visible: Boolean get() = this == GRANTED
}

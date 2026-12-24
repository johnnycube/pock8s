package io.github.johnnycube.pock8s.app.platform

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import io.github.johnnycube.pock8s.R
import io.github.johnnycube.pock8s.domain.forward.PortForwardEntry
import io.github.johnnycube.pock8s.domain.forward.PortForwardState
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.ui.text.UntrustedString

/**
 * The one ongoing notification while forwards run: on its own channel at low importance (no sound, no peek), a line
 * per forward with cluster code, namespace and pod, and both ports, the time since the oldest started as a chronometer,
 * and Stop (Stop all when several run). Tapping it opens the app, behind its lock.
 *
 * Every name in it comes from a cluster or the user's kubeconfig and is shown outside the app, where no
 * `UntrustedText` draws it: [ForwardNotificationText] cuts and escapes it first. On the lock screen only the public
 * version shows, the count without a name (`VISIBILITY_PRIVATE` with [publicVersion]): that something is reachable,
 * not which cluster or pod. Swiping it away (Android 14+) tells the service ([PortForwardService.ACTION_DISMISSED]).
 */
object ForwardNotifications {
    const val CHANNEL: String = "port-forwards"
    const val ID: Int = 4_210

    fun createChannel(context: Context) {
        val channel = NotificationChannel(CHANNEL, context.getString(R.string.forward_channel), NotificationManager.IMPORTANCE_LOW)
        channel.description = context.getString(R.string.forward_channel_description)
        channel.setShowBadge(false)
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    /** [codes] names each cluster as the dock does; [now] is the wall clock, for the chronometer's base. */
    fun build(context: Context, running: List<PortForwardEntry>, codes: Map<ClusterId, String>, now: Long): Notification {
        // Never "0 port-forwards running" (M5-4 review L4): with nothing running the service shows [stopping] or nothing.
        require(running.isNotEmpty()) { "no forward to show" }
        // A cluster whose code is not known yet is left out of its line until it is, never named by its internal id.
        val lines = running.map { ForwardNotificationText.line(it, codes[it.cluster]) }
        val title = title(context, running.size)
        val oldest = running.maxOfOrNull { it.since.elapsedNow().inWholeMilliseconds } ?: 0L
        val stop = PendingIntent.getService(
            context,
            0,
            // Explicit: this app's service only; the action is all it carries.
            Intent(PortForwardService.ACTION_STOP_ALL, null, context, PortForwardService::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { launch ->
            PendingIntent.getActivity(context, 0, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val dismissed = PendingIntent.getService(
            context,
            1,
            Intent(PortForwardService.ACTION_DISMISSED, null, context, PortForwardService::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopLabel = context.getString(if (running.size > 1) R.string.forward_stop_all else R.string.forward_stop)
        return Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_forward)
            .setContentTitle(title)
            .setContentText(lines.firstOrNull().orEmpty())
            .setStyle(Notification.InboxStyle().also { style -> lines.forEach(style::addLine) })
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setWhen(now - oldest)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion(context, title))
            .setDeleteIntent(dismissed)
            .apply {
                // Android 12 and newer may hold a service's notification back for ten seconds; a forward shows at once.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            }
            .apply { open?.let(::setContentIntent) }
            .addAction(Notification.Action.Builder(null, stopLabel, stop).build())
            .build()
    }

    /** The lock screen's version: the count, no cluster, namespace, pod or port. */
    private fun publicVersion(context: Context, title: String): Notification = Notification.Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.ic_stat_forward)
        .setContentTitle(title)
        .setCategory(Notification.CATEGORY_SERVICE)
        .build()

    /** What a service that was started but has nothing left to show puts up for the moment before it ends. */
    fun stopping(context: Context): Notification = Notification.Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.ic_stat_forward)
        .setContentTitle(context.getString(R.string.forward_stopping))
        .setCategory(Notification.CATEGORY_SERVICE)
        .setVisibility(Notification.VISIBILITY_PRIVATE)
        .build()

    private fun title(context: Context, count: Int): String =
        context.resources.getQuantityString(R.plurals.forward_title, count, count)
}

/** The text of one forward in the notification, from names that cannot be trusted. */
object ForwardNotificationText {
    /** A Kubernetes name has at most 63 characters (253 for a namespace's objects of some kinds): enough to tell. */
    const val MAX_NAME: Int = 63

    /**
     * [raw] with every character that changes direction, hides, or controls replaced by a visible `‹U+XXXX›`, as the
     * app draws it, and cut at [MAX_NAME] code points with an ellipsis, so a name cannot fake another line or reorder
     * the ports.
     */
    fun safe(raw: String): String {
        val text = UntrustedString.of(raw, MAX_NAME)
        return text.visibleText + if (text.omitted > 0) "…" else ""
    }

    /**
     * `8080 → 127.0.0.1:41000 · LAB shop/api-1`, the local port once it listens; without a code, no cluster before the
     * pod. The ports come first: Android cuts a line at its end, and a pod's name alone can fill it.
     */
    fun line(entry: PortForwardEntry, clusterCode: String?): String {
        val pod = entry.target.pod
        val local = (entry.state as? PortForwardState.Active)?.localPort?.toString() ?: "…"
        val cluster = clusterCode?.let { "${safe(it)} " }.orEmpty()
        return "${entry.target.podPort} → ${PortForwardEntry.LOOPBACK}:$local · " +
            "$cluster${safe(pod.namespace.orEmpty())}/${safe(pod.name)}"
    }
}

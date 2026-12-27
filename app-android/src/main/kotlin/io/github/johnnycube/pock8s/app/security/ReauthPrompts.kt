package io.github.johnnycube.pock8s.app.security

import android.content.Context
import io.github.johnnycube.pock8s.R
import io.github.johnnycube.pock8s.data.vault.AuthPrompt
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.guard.SecretReveals
import io.github.johnnycube.pock8s.domain.guard.WriteWindow
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import kotlinx.coroutines.CancellationException

/**
 * The text of the system's re-authentication prompt for each purpose. The prompt names what the user confirms: a reveal
 * of a Secret's values names the Secret, its namespace and the cluster (its name with its code when both fit, else the
 * code), so a prompt asked for one Secret cannot pass for another; a manifest's Secret on the apply screen says it is
 * the manifest's, so it cannot pass for the cluster's Secret of that name; a write window names the cluster and how long
 * it stays open.
 *
 * The system draws the prompt, not the app's `UntrustedText`, so text from the cluster and the user's own names go
 * through [plain]: no control, format (bidi, zero-width), separator, private-use, unassigned or combining character (a
 * mark stacked on the text could hide what it says), and at most [MAX_NAME] characters, cut in the middle so the start
 * and the end show.
 *
 * Looking the cluster up must not keep the prompt from showing: when the repository fails, the prompt says that the
 * cluster's name could not be read, never its internal id, and nothing but cancellation leaves [promptFor].
 */
internal class ReauthPrompts(private val context: Context, private val clusters: ClusterRepository) {
    suspend fun promptFor(purpose: ReauthPurpose): AuthPrompt = when (purpose) {
        is ReauthPurpose.OpenWriteWindow -> AuthPrompt(
            context.getString(R.string.prompt_write_window_title),
            subtitle = WriteWindow.DEFAULT_DURATION.inWholeMinutes.toInt().let { minutes ->
                val resources = context.resources
                clusterNamed(purpose.cluster)?.let {
                    resources.getQuantityString(R.plurals.prompt_write_window_subtitle, minutes, it, minutes)
                } ?: resources.getQuantityString(R.plurals.prompt_write_window_subtitle_unnamed, minutes, minutes)
            },
        )
        is ReauthPurpose.ChangeSecuritySettings -> AuthPrompt(context.getString(R.string.prompt_security_settings_title))
        is ReauthPurpose.LengthenLockTimeout -> AuthPrompt(context.getString(R.string.prompt_lock_timeout_title))
        is ReauthPurpose.UseClientKey -> AuthPrompt(
            context.getString(R.string.prompt_client_key_title),
            subtitle = clusterNamed(purpose.cluster) ?: context.getString(R.string.prompt_client_key_subtitle_unnamed),
        )
        is ReauthPurpose.RevealSecretValues -> AuthPrompt(
            // A manifest's sealed Secret: the values are the text the user entered, not the cluster's object.
            title = context.getString(
                if (purpose.uid.startsWith(
                        SecretReveals.SEALED_UID,
                    )
                ) {
                    R.string.prompt_reveal_manifest_title
                } else {
                    R.string.prompt_reveal_title
                },
                plain(purpose.ref.name),
            ),
            subtitle = plain(purpose.ref.namespace.orEmpty()).let { namespace ->
                clusterNamed(purpose.cluster)?.let { context.getString(R.string.prompt_reveal_subtitle, namespace, it) }
                    ?: context.getString(R.string.prompt_reveal_subtitle_unnamed, namespace)
            },
        )
    }

    /** Null when the cluster cannot be read or is gone; a reveal then opens nothing (`OpenSecretReveal`). */
    private suspend fun clusterNamed(id: ClusterId): String? {
        val profile = try {
            clusters.find(id)?.profile
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        profile ?: return null
        val code = plain(profile.code)
        val name = plain(profile.name)
        val both = context.getString(R.string.prompt_reveal_cluster, name, code)
        val fits = name.isNotEmpty() && name != code && both.codePointCount(0, both.length) <= MAX_NAME
        return if (fits) both else code
    }

    companion object {
        /** Kubernetes names are at most 253 characters; a prompt shows a line or two. */
        const val MAX_NAME = 63

        /**
         * [text] without what a system dialog could draw misleadingly, cut to [MAX_NAME] characters: the start and the end
         * with an ellipsis between them, since names often differ only at their end (`db-credentials-prod`).
         */
        fun plain(text: String): String {
            val kept = text.codePoints().filter(::shown).toArray()
            if (kept.size <= MAX_NAME) return String(kept, 0, kept.size)
            val head = (MAX_NAME - 1) / 2
            val tail = MAX_NAME - 1 - head
            return String(kept, 0, head) + "\u2026" + String(kept, kept.size - tail, tail)
        }

        /** Blanks that the categories below let through as letters or symbols; UntrustedString marks the same ones. */
        private val FILLERS = setOf(0x115F, 0x1160, 0x2800, 0x3164, 0xFFA0)

        private fun shown(code: Int): Boolean = code !in FILLERS && when (Character.getType(code).toByte()) {
            Character.CONTROL, Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR, Character.PRIVATE_USE,
            Character.SURROGATE, Character.UNASSIGNED, Character.NON_SPACING_MARK, Character.ENCLOSING_MARK,
            -> false
            else -> true
        }
    }
}

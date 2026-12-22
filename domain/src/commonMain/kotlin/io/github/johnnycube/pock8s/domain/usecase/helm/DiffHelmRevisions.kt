package io.github.johnnycube.pock8s.domain.usecase.helm

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.edit.DiffLine
import io.github.johnnycube.pock8s.domain.edit.LineDiff
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.HelmManifest
import io.github.johnnycube.pock8s.domain.model.HelmReleaseRead
import io.github.johnnycube.pock8s.domain.model.ManifestProblem

/** What comparing two revisions of a release gave ([DiffHelmRevisions]). */
sealed interface HelmRevisionDiff {
    /**
     * The line diff of the two sealed manifests, [from] before [to], its runs of equal lines folded, at most
     * [DiffHelmRevisions.MAX_LINES] lines; [truncated] more were cut. A Secret's values are sealed on both sides and read the
     * same, so a changed value of a Secret does not show; [sealedValues] says how many there were in either.
     */
    data class Shown(val from: Int, val to: Int, val lines: List<DiffLine>, val truncated: Int, val sealedValues: Int) : HelmRevisionDiff

    /** The manifest of [revision] was withheld whole by the seal, with why: nothing is compared. */
    data class Withheld(val revision: Int, val problem: ManifestProblem.Kind?) : HelmRevisionDiff

    /** [revision] could not be read: refused or failed, as its read says. */
    data class NotRead(val revision: Int, val read: HelmReleaseRead) : HelmRevisionDiff
}

/**
 * Compares the manifests of two revisions of a release (M7-5, `helm diff revision` in spirit): each revision is read as
 * [ReadHelmRelease] reads it, one after the other (the decoder's gate runs one decoding at a time), so both are sealed and
 * neither ever is in clear text here. Each seal has its own nonce, so the tokens are read alike before the lines are
 * compared: an unchanged Secret reads unchanged, and a changed value of a Secret does not show.
 *
 * Bounded: each manifest is at most what the seal takes (512 KiB), [LineDiff] stops searching at [LineDiff.MAX_EDITS] and
 * then shows the middle removed and added whole, and at most [MAX_LINES] lines of the folded diff are handed out. CPU work:
 * call it off the main thread.
 */
@Inject
class DiffHelmRevisions(private val readHelmRelease: ReadHelmRelease) {
    suspend operator fun invoke(cluster: ClusterId, namespace: String, release: String, from: Int, to: Int): HelmRevisionDiff {
        val before = when (val side = side(cluster, namespace, release, from)) {
            is Side.Text -> side
            is Side.Not -> return side.diff
        }
        val after = when (val side = side(cluster, namespace, release, to)) {
            is Side.Text -> side
            is Side.Not -> return side.diff
        }
        val all = LineDiff.folded(LineDiff.of(before.lines, after.lines))
        val shown = all.take(MAX_LINES)
        return HelmRevisionDiff.Shown(from, to, shown, all.size - shown.size, maxOf(before.sealed, after.sealed))
    }

    private sealed interface Side {
        class Text(val lines: List<String>, val sealed: Int) : Side

        class Not(val diff: HelmRevisionDiff) : Side
    }

    private suspend fun side(cluster: ClusterId, namespace: String, release: String, revision: Int): Side {
        val read = readHelmRelease(cluster, namespace, release, revision)
        val manifest = (read as? HelmReleaseRead.Read)?.release?.manifest ?: return Side.Not(HelmRevisionDiff.NotRead(revision, read))
        return when (manifest) {
            is HelmManifest.Withheld -> Side.Not(HelmRevisionDiff.Withheld(revision, manifest.problem))
            is HelmManifest.Sealed -> Side.Text(alike(manifest.text).lines(), manifest.sealedValues)
        }
    }

    companion object {
        /** Most lines of a folded diff handed to a screen. */
        const val MAX_LINES: Int = 3_000

        private const val OPEN = '\u27EA'
        private const val CLOSE = '\u27EB'
        private const val MARKER = "${OPEN}masked:"

        /** The one token every sealed value reads as in a diff: the form of a token, so a screen draws it as one. */
        const val ALIKE: String = "${MARKER}00000000000000000000000000000000:0$CLOSE"

        /** The longest token: the marker, 32 hex digits, a colon and up to nine digits, and the closing bracket. */
        private const val MAX_TOKEN = 8 + 32 + 1 + 9 + 1

        /**
         * [text] with every sealed value's token replaced by [ALIKE]: no regex, a scan for the marker and its closing
         * bracket within a token's length. A marker without one stays as it is.
         */
        fun alike(text: String): String {
            if (MARKER !in text) return text
            val out = StringBuilder(text.length)
            var from = 0
            while (true) {
                val at = text.indexOf(MARKER, from)
                if (at < 0) break
                val close = text.indexOf(CLOSE, at)
                if (close < 0 || close - at >= MAX_TOKEN) {
                    out.append(text, from, at + MARKER.length)
                    from = at + MARKER.length
                    continue
                }
                out.append(text, from, at).append(ALIKE)
                from = close + 1
            }
            out.append(text, from, text.length)
            return out.toString()
        }
    }
}

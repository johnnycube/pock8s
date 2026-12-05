package io.github.johnnycube.pock8s.domain.palette

/** How a typed word matched a candidate. Lower tiers rank first. */
enum class MatchTier { PREFIX, SUBSTRING, FUZZY }

/**
 * Where a typed word matched a candidate: [ranges] are the candidate's matched characters, for highlighting. [score]
 * orders matches within a tier, lower first: where a substring starts, how far a fuzzy match is spread.
 */
data class TextMatch(val tier: MatchTier, val ranges: List<IntRange>, val score: Int = 0) {
    companion object {
        /**
         * Case-insensitive. A prefix beats a substring, which beats the characters in order with gaps (the fuzzy match
         * k9s uses, so `ksys` finds `kube-system`). An empty [query] matches everything and highlights nothing. Null when
         * nothing matches.
         */
        fun of(query: String, candidate: String): TextMatch? {
            if (query.isEmpty()) return TextMatch(MatchTier.PREFIX, emptyList())
            if (candidate.startsWith(query, ignoreCase = true)) return TextMatch(MatchTier.PREFIX, listOf(query.indices))
            val at = candidate.indexOf(query, ignoreCase = true)
            if (at >= 0) return TextMatch(MatchTier.SUBSTRING, listOf(at until at + query.length), score = at)
            return fuzzy(query, candidate)
        }

        private fun fuzzy(query: String, candidate: String): TextMatch? {
            val positions = ArrayList<Int>(query.length)
            var from = 0
            for (char in query) {
                val found = (from until candidate.length).firstOrNull { candidate[it].equals(char, ignoreCase = true) } ?: return null
                positions += found
                from = found + 1
            }
            val ranges = mutableListOf<IntRange>()
            var start = positions.first()
            var previous = start
            positions.drop(1).forEach { position ->
                if (position != previous + 1) {
                    ranges += start..previous
                    start = position
                }
                previous = position
            }
            ranges += start..previous
            return TextMatch(MatchTier.FUZZY, ranges, score = positions.last() - positions.first())
        }
    }
}

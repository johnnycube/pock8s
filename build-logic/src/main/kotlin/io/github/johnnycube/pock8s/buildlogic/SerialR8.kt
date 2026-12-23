package io.github.johnnycube.pock8s.buildlogic

/**
 * `./gradlew build` runs R8 twice, for the release and the minified build type. CI's runner is small (2 cores, about
 * 7 GB, a 4 GB daemon that exits when it runs out of memory, see ci.yml), so the two runs must never share the daemon's
 * memory: app-android/build.gradle.kts makes [MINIFIED] run after [RELEASE]. The ordering finds the tasks by name, and
 * a name AGP changes would drop it without a word, so the build checks its planned tasks with [problem].
 */
object SerialR8 {
    const val RELEASE = "minifyReleaseWithR8"
    const val MINIFIED = "minifyMinifiedWithR8"

    /**
     * [planned] holds the tasks of app-android that the build runs, by name, each with the names of the tasks it must
     * run after. Null when at most one R8 task runs, or when the two are ordered; else why the build stops.
     */
    fun problem(planned: Map<String, Set<String>>): String? {
        val shrinking = planned.keys.filter { it.startsWith("minify") }.sorted()
        return when {
            shrinking.size < 2 -> null
            shrinking != listOf(MINIFIED, RELEASE) ->
                "This build runs the R8 tasks ${shrinking.joinToString()}, and app-android/build.gradle.kts orders only " +
                    "$RELEASE and $MINIFIED: order the ones it runs, so no two R8 runs share the memory of CI's daemon."
            RELEASE !in planned.getValue(MINIFIED) ->
                "$MINIFIED may run beside $RELEASE: it must run after it, so the two R8 runs never share the memory of CI's daemon."
            else -> null
        }
    }
}

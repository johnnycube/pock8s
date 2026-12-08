package io.github.johnnycube.pock8s.buildlogic

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SourceFolderRulesTest {
    private val gen = SourceFolderRules.GENERATED

    @Test
    fun theFoldersTheScansReadPass() {
        listOf("src/commonMain/kotlin/a/A.kt", "src/main/kotlin/a/A.kt", "src/jvmMain/java/A.java").forEach { assertNull(SourceFolderRules.skippedBecause(it, gen), it) }
    }

    @Test
    fun theFoldersTheScansSkipFail() {
        listOf(
            "src/sneakTest/kotlin/A.kt", "src/test/kotlin/A.kt", "src/androidTest/kotlin/A.kt", "src/testFixtures/kotlin/A.kt",
            "build/other/A.kt", "src/commonMain/kotlin/build/A.kt", ".gradle/A.kt", "build/generated/ksp/A.kt",
        ).forEach { assertEquals(true, SourceFolderRules.skippedBecause(it, gen) != null, it) }
    }

    @Test
    fun onlyTheKnownGeneratorsMayBuildIntoBuild() {
        assertNull(SourceFolderRules.skippedBecause("build/generated/compose/resourceGenerator/kotlin/x/Res.kt", gen))
        assertNull(SourceFolderRules.skippedBecause("build/generated/sqldelight/code/Db/commonMain/a/Q.kt", gen))
    }

    @Test
    fun aFileOutsideTheModuleFails() {
        val module = File("/tmp/m")
        assertEquals(1, SourceFolderRules.violations(module, listOf(File("/tmp/other/A.kt")), gen).size)
    }
}

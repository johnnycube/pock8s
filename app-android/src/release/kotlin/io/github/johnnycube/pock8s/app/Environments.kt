package io.github.johnnycube.pock8s.app

/** Release builds never see a fake: `domain-testing` is not on their classpath (build-logic enforces it). */
internal object Environments {
    fun create(): AppEnvironment = NoAdapterEnvironment()
}

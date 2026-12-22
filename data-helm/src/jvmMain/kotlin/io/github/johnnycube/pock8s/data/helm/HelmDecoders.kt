package io.github.johnnycube.pock8s.data.helm

import io.github.johnnycube.pock8s.domain.port.HelmDecoder

/** The decoder of the JVM and Android, inflating with java.util.zip. */
object HelmDecoders {
    fun jvm(): HelmDecoder = HelmReleaseDecoder(GzipInflate)
}

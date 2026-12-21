package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.informer.InformerOptions

/**
 * These options with other selectors and everything else kept. The library's options are no data class, so there is no
 * `copy`; a property kube-kmp adds later has to be passed on here too.
 */
internal fun InformerOptions.selecting(
    labelSelector: String? = this.labelSelector,
    fieldSelector: String? = this.fieldSelector,
): InformerOptions = InformerOptions(
    labelSelector = labelSelector,
    fieldSelector = fieldSelector,
    pageLimit = pageLimit,
    useWatchList = useWatchList,
    backoff = backoff,
    parkedRetry = parkedRetry,
    watchTimeoutSeconds = watchTimeoutSeconds,
)

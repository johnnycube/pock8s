package io.github.johnnycube.pock8s.domain.port

import kotlin.time.Duration

/**
 * What the person chose as the time for one action in the system's accessibility settings (Android: "Time to take action"),
 * zero for nothing chosen. Asked each time a wait begins and never kept, as the choice can change while the app runs. What a
 * wait makes of it is `waitLimit`'s, which also bounds it.
 */
fun interface TimeToAct {
    fun asked(): Duration
}

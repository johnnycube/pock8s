package io.github.johnnycube.pock8s.ui.action

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ObjectRef

const val LEFT_WRITES_TAG = "left-writes"

/**
 * What screens that are not on the display have open ([ConfirmedWrites.left]), as the shell shows it below every screen: the
 * countdowns with their Cancel first, then each write on its way and each outcome, in the words of the screen it came from.
 * [onOpen] shows the object of an unknown outcome as the cluster has it now; null offers no Check, where opening it would
 * close a screen that holds the user's input.
 */
@Composable
fun LeftWritesHost(
    writes: List<LeftWrites>,
    onEvent: (LeftWriteEvent) -> Unit,
    onOpen: ((ClusterId, ObjectRef) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    // Beside the writes: the last one goes with its countdown, and what is said of that must not.
    val stopped = rememberStoppedCountdown { id -> writes.firstOrNull { it.id == id }?.trace }
    if (writes.isEmpty()) return
    Column(
        modifier.testTag(LEFT_WRITES_TAG).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        writes.sortedByDescending { it.counting }.forEach { left ->
            key(left.id) {
                when (left) {
                    is LeftWrites.Standard -> ActionOutcomes(
                        left.state,
                        onEvent = { event ->
                            val checked = left.state.notice?.toCheck?.takeIf { event == ActionEvent.Check }
                            onEvent(LeftWriteEvent.Standard(left.id, event))
                            checked?.let { onOpen?.invoke(left.cluster, it) }
                        },
                        onStop = { stopped.pressed(it, left.trace, left.id) },
                        takesFocus = false,
                        canCheck = onOpen != null,
                    )
                    is LeftWrites.Pack -> PackOutcomes(
                        left.state,
                        onEvent = { onEvent(LeftWriteEvent.Pack(left.id, it)) },
                        onStop = { stopped.pressed(it, left.trace, left.id) },
                        onCheck = left.state.notice?.let { notice -> { onOpen?.invoke(left.cluster, notice.ref) } },
                        takesFocus = false,
                        canCheck = onOpen != null,
                    )
                }
            }
        }
    }
}

private val LeftWrites.trace: StoppedCountdown.Trace
    get() = when (this) {
        is LeftWrites.Standard -> state.trace
        is LeftWrites.Pack -> state.trace
    }

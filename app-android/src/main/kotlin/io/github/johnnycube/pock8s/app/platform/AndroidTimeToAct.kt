package io.github.johnnycube.pock8s.app.platform

import android.content.Context
import android.view.accessibility.AccessibilityManager
import io.github.johnnycube.pock8s.domain.port.TimeToAct
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * "Time to take action" of Android's accessibility settings, ten seconds to two minutes. While it is on Default, Android
 * answers with the longest time an enabled accessibility service asks for; `waitLimit` bounds both. Asked for controls
 * alone: with text or icons named too, Android would answer with its time for reading a message where that is longer. Read
 * each time, as the setting can change while the app runs.
 */
class AndroidTimeToAct(context: Context) : TimeToAct {
    private val manager = context.getSystemService(AccessibilityManager::class.java)

    override fun asked(): Duration = manager.getRecommendedTimeoutMillis(0, AccessibilityManager.FLAG_CONTENT_CONTROLS).milliseconds
}

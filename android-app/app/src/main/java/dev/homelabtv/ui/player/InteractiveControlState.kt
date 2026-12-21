package dev.homelabtv.ui.player

/** The individual, explicitly declined halves of one Back press. */
internal data class PendingBackPress(
    val downTime: Long,
    val deviceId: Int,
    val downDeclined: Boolean = false,
    val upDeclined: Boolean = false,
)

/**
 * Explicit control handoff, not a claim that we can detect Sony's overlay.
 * A fully declined Back press is a conservative signal that the tuner did
 * not use it. Restore local controls if explicitly handed off, or open the
 * local menu if the viewer was already using local controls.
 * Never turn asynchronously rejected navigation keys into channel changes.
 */
internal data class InteractiveControlState(
    val entryDownTime: Long? = null,
    private val pendingBack: PendingBackPress? = null,
    val restoredAfterDeclinedBack: Boolean = false,
    val localMenuRequested: Boolean = false,
) {
    val active: Boolean get() = entryDownTime != null

    fun enter(downTime: Long): InteractiveControlState = InteractiveControlState(downTime)

    fun rejectEntry(downTime: Long): InteractiveControlState =
        if (downTime == entryDownTime) InteractiveControlState() else this

    fun beginBack(downTime: Long, deviceId: Int): InteractiveControlState =
        copy(pendingBack = PendingBackPress(downTime, deviceId), localMenuRequested = false)

    // New navigation invalidates any unfinished asynchronous Back result.
    fun cancelPendingBack(): InteractiveControlState =
        if (pendingBack != null || localMenuRequested) {
            copy(pendingBack = null, localMenuRequested = false)
        } else {
            this
        }

    fun consumeLocalMenuRequest(): InteractiveControlState =
        if (localMenuRequested) copy(localMenuRequested = false) else this

    fun rejectBack(downTime: Long, deviceId: Int, release: Boolean): InteractiveControlState {
        val press = pendingBack ?: return this
        if (press.downTime != downTime || press.deviceId != deviceId) return this
        val updated = if (release) press.copy(upDeclined = true) else press.copy(downDeclined = true)
        return if (updated.downDeclined && updated.upDeclined) {
            if (active) InteractiveControlState(restoredAfterDeclinedBack = true)
            else InteractiveControlState(localMenuRequested = true)
        } else {
            copy(pendingBack = updated)
        }
    }

    // Short Back belongs to the broadcaster first, including an automatically
    // displayed overlay. A deliberate hold releases a handoff, or opens the
    // HomelabTV menu if controls were already local.
    fun afterBackRelease(heldMillis: Long, canceled: Boolean): InteractiveControlState =
        when {
            canceled -> cancelPendingBack()
            heldMillis >= 600L && active -> exit()
            heldMillis >= 600L && pendingBack != null -> InteractiveControlState(localMenuRequested = true)
            else -> this
        }

    fun exit(): InteractiveControlState = InteractiveControlState()
}

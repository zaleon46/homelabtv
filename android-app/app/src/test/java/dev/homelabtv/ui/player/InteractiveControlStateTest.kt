package dev.homelabtv.ui.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InteractiveControlStateTest {
    @Test
    fun entryAndExit() {
        val active = InteractiveControlState().enter(100)
        assertTrue(active.active)
        assertFalse(active.exit().active)
    }

    @Test
    fun rejectedEntryReturnsControlToGuide() {
        val active = InteractiveControlState().enter(100)
        assertFalse(active.rejectEntry(100).active)
    }

    @Test
    fun unrelatedOrStaleCallbackDoesNotCancelCurrentSession() {
        val active = InteractiveControlState().enter(100).exit().enter(200)
        assertTrue(active.rejectEntry(100).active)
        assertTrue(active.rejectEntry(300).active)
        assertFalse(active.rejectEntry(200).active)
    }

    @Test
    fun shortBackKeepsInteractiveControls() {
        val active = InteractiveControlState().enter(100)
        assertTrue(active.afterBackRelease(100, canceled = false).active)
        assertTrue(active.afterBackRelease(599, canceled = false).active)
    }

    @Test
    fun longBackReturnsControlToHomelabTv() {
        val active = InteractiveControlState().enter(100)
        assertFalse(active.afterBackRelease(600, canceled = false).active)
        assertFalse(active.afterBackRelease(1200, canceled = false).active)
    }

    @Test
    fun canceledBackDoesNotChangeControlMode() {
        val active = InteractiveControlState().enter(100)
        assertTrue(active.afterBackRelease(1200, canceled = true).active)
    }

    @Test
    fun repeatedShortBackPressesKeepInteractiveControls() {
        val active = InteractiveControlState().enter(100)
        assertTrue(
            active.afterBackRelease(100, canceled = false)
                .afterBackRelease(200, canceled = false).active
        )
    }

    @Test
    fun releaseDeclinedAloneDoesNotExit() {
        val active = InteractiveControlState().enter(100).beginBack(200, 1)
        assertTrue(active.rejectBack(200, 1, release = true).active)
        assertTrue(active.rejectBack(200, 1, release = false).active)
    }

    @Test
    fun bothHalvesOfSameBackRestoreControls() {
        val active = InteractiveControlState().enter(100).beginBack(200, 1)
        val returned = active.rejectBack(200, 1, release = false)
            .afterBackRelease(150, canceled = false)
            .rejectBack(200, 1, release = true)
        assertFalse(returned.active)
        assertTrue(returned.restoredAfterDeclinedBack)
    }

    @Test
    fun callbacksCanArriveInEitherOrder() {
        val active = InteractiveControlState().enter(100).beginBack(200, 1)
        assertFalse(
            active.rejectBack(200, 1, release = true)
                .rejectBack(200, 1, release = false).active
        )
    }

    @Test
    fun differentPressesAndDevicesCannotCombine() {
        val active = InteractiveControlState().enter(100).beginBack(200, 1)
            .rejectBack(200, 1, release = false)
        assertTrue(active.rejectBack(300, 1, release = true).active)
        assertTrue(active.rejectBack(200, 2, release = true).active)
        assertTrue(active.beginBack(300, 1).rejectBack(200, 1, release = true).active)
    }

    @Test
    fun canceledOrSupersededBackCannotRestoreControls() {
        val active = InteractiveControlState().enter(100).beginBack(200, 1)
            .rejectBack(200, 1, release = false)
        assertTrue(
            active.afterBackRelease(150, canceled = true)
                .rejectBack(200, 1, release = true).active
        )
        assertTrue(active.cancelPendingBack().rejectBack(200, 1, release = true).active)
    }

    @Test
    fun staleDeclinesAfterExitOrReentryAreIgnored() {
        val active = InteractiveControlState().enter(100).beginBack(200, 1)
            .rejectBack(200, 1, release = false)
        val exited = active.exit().rejectBack(200, 1, release = true)
        assertFalse(exited.restoredAfterDeclinedBack)
        val reentered = exited.enter(400).rejectBack(200, 1, release = true)
        assertTrue(reentered.active)
        assertFalse(reentered.restoredAfterDeclinedBack)
    }

    @Test
    fun localBackOpensMenuOnlyWhenBothHalvesAreDeclined() {
        val press = InteractiveControlState().beginBack(200, 1)
        val downDeclined = press.rejectBack(200, 1, release = false)
        assertFalse(downDeclined.localMenuRequested)
        assertFalse(press.rejectBack(200, 1, release = true).localMenuRequested)
        val returned = downDeclined.afterBackRelease(150, canceled = false)
            .rejectBack(200, 1, release = true)
        assertTrue(returned.localMenuRequested)
        assertFalse(returned.active)
        assertFalse(returned.restoredAfterDeclinedBack)
        assertFalse(returned.consumeLocalMenuRequest().localMenuRequested)
    }

    @Test
    fun localBackConsumedByBroadcasterDoesNotOpenMenu() {
        val press = InteractiveControlState().beginBack(200, 1)
        // A broadcaster frequently consumes the down event but declines up.
        val returned = press.afterBackRelease(150, canceled = false)
            .rejectBack(200, 1, release = true)
        assertFalse(returned.localMenuRequested)
        assertFalse(returned.active)
    }

    @Test
    fun localLongBackAlwaysProvidesMenuEscape() {
        val press = InteractiveControlState().beginBack(200, 1)
        val returned = press.afterBackRelease(600, canceled = false)
        assertTrue(returned.localMenuRequested)
        assertFalse(returned.consumeLocalMenuRequest().rejectBack(200, 1, release = true).localMenuRequested)
        assertFalse(InteractiveControlState().afterBackRelease(600, canceled = false).localMenuRequested)
        assertFalse(InteractiveControlState().enter(100).beginBack(200, 1)
            .afterBackRelease(600, canceled = false).localMenuRequested)
    }

    @Test
    fun staleLocalBackResultsCannotOpenMenu() {
        val press = InteractiveControlState().beginBack(200, 1)
            .rejectBack(200, 1, release = false)
        assertFalse(press.cancelPendingBack().rejectBack(200, 1, release = true).localMenuRequested)
        assertFalse(press.afterBackRelease(150, canceled = true)
            .rejectBack(200, 1, release = true).localMenuRequested)
        assertFalse(press.beginBack(300, 1).rejectBack(200, 1, release = true).localMenuRequested)
        assertFalse(press.rejectBack(200, 2, release = true).localMenuRequested)
        assertFalse(press.exit().rejectBack(200, 1, release = true).localMenuRequested)
        assertFalse(press.enter(300).rejectBack(200, 1, release = true).localMenuRequested)
    }

}

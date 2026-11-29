package com.zalom3ui.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DataSaverTest {
    @Test fun offByDefaultNeverHolds() {
        assertFalse(shouldHoldBack(saverOn = false, metered = true))
        assertTrue(mayUseNetwork(saverOn = false, metered = true, tapped = false))
    }

    @Test fun onAndUnmeteredLoadsAsUsual() {
        assertFalse(shouldHoldBack(saverOn = true, metered = false))
        assertTrue(mayUseNetwork(saverOn = true, metered = false, tapped = false))
    }

    @Test fun onAndMeteredWaitsForTap() {
        assertTrue(shouldHoldBack(saverOn = true, metered = true))
        assertFalse(mayUseNetwork(saverOn = true, metered = true, tapped = false))
        assertTrue(mayUseNetwork(saverOn = true, metered = true, tapped = true))
    }

    @Test fun defaultStateHoldsNothing() {
        assertFalse(DataSaverState().holdBack)
        assertTrue(DataSaverState(enabled = true, metered = true).holdBack)
    }
}

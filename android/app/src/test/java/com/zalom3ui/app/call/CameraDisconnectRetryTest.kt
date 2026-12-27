package com.zalom3ui.app.call

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraDisconnectRetryTest {

    @Test
    fun retriesUpToMaxWhileRunning() {
        assertTrue(shouldRetryCameraDisconnect(attempt = 0, running = true))
        assertTrue(shouldRetryCameraDisconnect(attempt = 1, running = true))
        assertFalse(shouldRetryCameraDisconnect(attempt = MAX_DISCONNECT_RETRIES, running = true))
        assertFalse(shouldRetryCameraDisconnect(attempt = MAX_DISCONNECT_RETRIES + 1, running = true))
    }

    @Test
    fun neverRetriesWhenStopped() {
        assertFalse(shouldRetryCameraDisconnect(attempt = 0, running = false))
        assertFalse(shouldRetryCameraDisconnect(attempt = 1, running = false))
    }
}

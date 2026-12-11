/*
 * Copyright 2026 Zeppelin Bend Pty Ltd
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.zepben.testutils.integration

import com.zepben.testutils.junit.SystemLogExtension
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class EventuallyTest {

    companion object {
        @JvmField
        @RegisterExtension
        val systemOut: SystemLogExtension = SystemLogExtension.SYSTEM_OUT.captureLog().muteOnSuccess()
    }

    private val interval = 1.milliseconds

    @Test
    fun `returns the first non-null result`() = runBlocking {
        var attempts = 0
        val result = eventually(5.seconds, interval) { (++attempts).takeIf { it == 3 } }

        assertEquals(3, result)
    }

    @Test
    fun `keeps polling through transient failures`() = runBlocking {
        var attempts = 0
        val result = eventually(5.seconds, interval) {
            if (++attempts < 3) throw IOException("connection refused")
            "done"
        }

        assertEquals("done", result)
    }

    @Test
    fun `fails immediately on other exceptions`() {
        var attempts = 0
        assertThrows(IllegalStateException::class.java) {
            runBlocking { eventually(5.seconds, interval) { attempts++; error("fatal") } }
        }
        assertEquals(1, attempts)
    }

    @Test
    fun `times out with progress and the last transient failure`() {
        val failure = IOException("connection refused")
        val timeout = assertThrows(AssertionError::class.java) {
            runBlocking { eventually(50.milliseconds, interval, progress = { "still starting" }) { throw failure } }
        }

        assertTrue(timeout.message!!.contains("still starting"), timeout.message)
        assertEquals(failure, timeout.cause)
    }

    @Test
    fun `nonpositive intervals are rejected before the first attempt`() {
        for (invalid in listOf(Duration.ZERO, -interval)) {
            var attempts = 0
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { eventually(5.seconds, invalid) { attempts++; Unit } }
            }
            assertEquals(0, attempts)
        }
    }

    @Test
    fun `a caller can retry an otherwise fatal exception`() = runBlocking {
        var attempts = 0
        val result = eventually(5.seconds, interval, retryOn = { it is IllegalStateException }) {
            if (++attempts == 1) error("not ready")
            "done"
        }
        assertEquals("done", result)
        assertEquals(2, attempts)
    }

    @Test
    fun `progress failure cannot replace the timeout`() {
        val connection = IOException("connection lost")
        val progress = IllegalStateException("cannot read progress")
        val timeout = assertThrows(AssertionError::class.java) {
            runBlocking { eventually(50.milliseconds, interval, progress = { throw progress }) { throw connection } }
        }
        assertTrue(timeout.message!!.contains("Timed out"), timeout.message)
        assertEquals(connection, timeout.cause)
        assertEquals(listOf(progress), timeout.suppressed.toList())
    }

    @Test
    fun `never retries cancellation`() {
        val cancellation = CancellationException("cancelled")
        var attempts = 0
        val thrown = assertThrows(CancellationException::class.java) {
            runBlocking { eventually(5.seconds, interval) { attempts++; throw cancellation } }
        }
        assertEquals("cancelled", thrown.message)
        assertEquals(1, attempts)
    }
}

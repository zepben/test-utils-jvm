/*
 * Copyright 2026 Zeppelin Bend Pty Ltd
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.zepben.testutils.integration

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Calls [attempt] until it returns a non-null value, waiting a positive [interval] between attempts, and returns that
 * value.
 *
 * Exceptions accepted by [retryOn] (by default, [IOException]) are treated like `null`. Any other
 * exception fails immediately. After [timeout], throws an [AssertionError] built from [progress]. Its cause is the
 * final attempt's exception, if that attempt threw. If [progress] throws, the [AssertionError] says so and carries
 * that exception as suppressed. Blocking I/O may outlast the polling deadline; bound it at the transport. [progress]
 * runs outside that deadline.
 *
 * Use real time when polling a deployed service: virtual time can exhaust the deadline before the service responds.
 */
suspend fun <T : Any> eventually(
    timeout: Duration,
    interval: Duration = 2.seconds,
    progress: () -> String = { "condition not met" },
    retryOn: (Exception) -> Boolean = { it is IOException },
    attempt: suspend () -> T?,
): T {
    require(interval.isPositive()) { "Polling interval must be positive: $interval" }
    var lastFailure: Exception? = null

    suspend fun poll(): T? = try {
        attempt().also { lastFailure = null }
    } catch (ex: CancellationException) {
        // The timeout below cancels a running attempt. Never mistake that for a transient failure.
        throw ex
    } catch (ex: Exception) {
        if (!retryOn(ex)) throw ex
        lastFailure = ex
        null
    }

    return withTimeoutOrNull(timeout) {
        var result = poll()
        while (result == null) {
            delay(interval)
            result = poll()
        }
        result
    } ?: run {
        val details = try {
            progress()
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Throwable) {
            // Fatal errors propagate; a failing progress report must not hide the timeout.
            if (ex !is Exception && ex !is AssertionError) throw ex
            throw AssertionError("Timed out after $timeout: could not read progress", lastFailure)
                .apply { addSuppressed(ex) }
        }
        throw AssertionError("Timed out after $timeout: $details", lastFailure)
    }
}

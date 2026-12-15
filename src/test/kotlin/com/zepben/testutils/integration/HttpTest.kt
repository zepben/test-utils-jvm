/*
 * Copyright 2026 Zeppelin Bend Pty Ltd
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.zepben.testutils.integration

import com.zepben.testutils.junit.SystemLogExtension
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import kotlin.time.Duration.Companion.seconds

class HttpTest {

    companion object {
        @JvmField
        @RegisterExtension
        val systemOut: SystemLogExtension = SystemLogExtension.SYSTEM_OUT.captureLog().muteOnSuccess()
    }

    @Test
    fun `treats 5xx and 429 as not yet ready`() = runBlocking {
        val statuses =
            ArrayDeque(listOf(HttpStatusCode.ServiceUnavailable, HttpStatusCode.TooManyRequests, HttpStatusCode.OK))
        val http = integrationHttpClient(MockEngine { respond("", statuses.removeFirst()) }) { expectSuccess = false }

        http.awaitSuccessfulGet("http://app.invalid/ready", 30.seconds)

        assertTrue(statuses.isEmpty())
    }

    @Test
    fun `treats other client errors as fatal`() {
        val http = integrationHttpClient(MockEngine { respond("", HttpStatusCode.NotFound) })

        assertThrows(ClientRequestException::class.java) {
            runBlocking { http.awaitSuccessfulGet("http://app.invalid/ready", 5.seconds) }
        }
    }

    @Test
    fun `the HTTP client applies the caller's configuration after its defaults`() = runBlocking {
        val http = integrationHttpClient(MockEngine { respond("missing", HttpStatusCode.NotFound) }) {
            expectSuccess = false
        }

        assertEquals("missing", http.get("http://app.invalid/missing").bodyAsText())
    }
}

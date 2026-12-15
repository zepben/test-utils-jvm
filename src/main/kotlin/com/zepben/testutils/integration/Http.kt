/*
 * Copyright 2026 Zeppelin Bend Pty Ltd
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.zepben.testutils.integration

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.ResponseException
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logging
import io.ktor.client.request.get
import java.io.IOException
import kotlin.time.Duration

/**
 * An HTTP client for talking to a deployed application.
 *
 * Non-2xx responses throw (`expectSuccess`), unless [configure] overrides that default. Each request and response line
 * is logged through SLF4J (`io.ktor.client.HttpClient`, INFO), so a failed test shows what it sent; [IntegrationTest]
 * hides the log when a test passes if the logging backend writes to standard output.
 */
fun integrationHttpClient(
    configure: HttpClientConfig<*>.() -> Unit = {},
): HttpClient = HttpClient(CIO) {
    integrationDefaults()
    configure()
}

/** Uses a caller-owned [engine], for example a `MockEngine` in unit tests. */
fun integrationHttpClient(
    engine: HttpClientEngine,
    configure: HttpClientConfig<*>.() -> Unit = {},
): HttpClient = HttpClient(engine) {
    integrationDefaults()
    configure()
}

private fun HttpClientConfig<*>.integrationDefaults() {
    expectSuccess = true
    install(HttpTimeout) {
        requestTimeoutMillis = 60_000L
        connectTimeoutMillis = 10_000L
        socketTimeoutMillis = 60_000L
    }
    install(Logging) {
        level = LogLevel.INFO
    }
}

/** Waits until GET [url] succeeds. Transient HTTP failures mean "not yet". */
suspend fun HttpClient.awaitSuccessfulGet(url: String, timeout: Duration) {
    eventually(timeout, progress = { "GET $url did not succeed" }, retryOn = ::isTransientHttpFailure) {
        // The client default, repeated per request in case the caller's configure block turned it off.
        get(url) { expectSuccess = true }
    }
}

/** Network errors and retryable HTTP statuses. */
fun isTransientHttpFailure(ex: Exception): Boolean =
    ex is IOException || (ex is ResponseException && ex.response.status.value.isRetryableHttpStatus())

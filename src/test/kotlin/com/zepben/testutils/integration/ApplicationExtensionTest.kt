/*
 * Copyright 2026 Zeppelin Bend Pty Ltd
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.zepben.testutils.integration

import com.zepben.testutils.junit.SystemLogExtension
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtensionContext
import org.junit.jupiter.api.extension.ParameterContext
import org.junit.jupiter.api.extension.RegisterExtension
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.time.Instant
import java.util.function.Function

class ApplicationExtensionTest {

    companion object {
        @JvmField
        @RegisterExtension
        val systemOut: SystemLogExtension = SystemLogExtension.SYSTEM_OUT.captureLog().muteOnSuccess()
    }

    private val values = mutableMapOf<Any, Any>()
    private val root = mockk<ExtensionContext>()
    private val store = mockk<ExtensionContext.Store>()
    private val context = mockk<ExtensionContext>()
    private val environment =
        EnvironmentDescription(EnvironmentDescription.Kubernetes("unused", "unused", "integration"))
    private val client = TestClient()
    private var connections = 0
    private var preparations = 0
    private var setupFailure: Throwable? = null
    private var diagnostics: () -> String = { "pod logs" }
    private val stderr = ByteArrayOutputStream()
    private val originalStderr = System.err

    private fun extension() = object : ApplicationExtension<TestClient>(TestClient::class) {
        override fun connect(environment: EnvironmentDescription): TestClient {
            connections++
            return client
        }

        override suspend fun prepare(environment: EnvironmentDescription, client: TestClient) {
            preparations++
            setupFailure?.let { throw it }
        }

        override fun setupDiagnostics(environment: EnvironmentDescription, since: Instant): String = diagnostics()
    }

    @BeforeEach
    fun configureStore() {
        mockkObject(EnvironmentDescription.Companion)
        every { EnvironmentDescription.load(any()) } returns environment
        every { context.root } returns root
        every { root.getStore(any()) } returns store
        every {
            store.getOrComputeIfAbsent(any<Any>(), any<Function<Any, Any>>(), any<Class<Any>>())
        } answers {
            val key = firstArg<Any>()
            values.getOrPut(key) { secondArg<Function<Any, Any>>().apply(key) }
        }
        System.setErr(PrintStream(stderr, true))
    }

    @AfterEach
    fun cleanup() {
        System.setErr(originalStderr)
        unmockkObject(EnvironmentDescription.Companion)
    }

    @Test
    fun `constructor injection and class setup share one prepared client across extension instances`() {
        val parameter = mockk<ParameterContext>()
        every { parameter.parameter } returns Recipient::class.java.constructors.single().parameters.single()
        assertTrue(extension().supportsParameter(parameter, context))
        assertSame(client, extension().resolveParameter(parameter, context))
        extension().beforeAll(context)
        extension().beforeAll(context)
        assertEquals(1, connections)
        assertEquals(1, preparations)

        (values.values.single() as ExtensionContext.Store.CloseableResource).close()
        assertEquals(1, client.closes)
    }

    @Test
    fun `failed setup is retained, prints its diagnostics to stderr, and closes its client only once`() {
        val failure = IllegalStateException("setup failed")
        setupFailure = failure
        repeat(2) {
            assertSame(failure, assertThrows(IllegalStateException::class.java) { extension().beforeAll(context) })
        }
        assertEquals(1, connections)
        assertEquals(1, preparations)
        assertEquals(1, client.closes)
        assertEquals("pod logs", stderr.toString().trim())
        (values.values.single() as ExtensionContext.Store.CloseableResource).close()
        assertEquals(1, client.closes)
    }

    @Test
    fun `diagnostics and close failures do not replace setup failure`() {
        val failure = IllegalStateException("setup failed")
        val diagnosticsFailure = IllegalStateException("cluster unreachable")
        val closeFailure = IllegalArgumentException("close failed")
        setupFailure = failure
        diagnostics = { throw diagnosticsFailure }
        client.failure = closeFailure
        assertSame(failure, assertThrows(IllegalStateException::class.java) { extension().beforeAll(context) })
        assertEquals(listOf(diagnosticsFailure, closeFailure), failure.suppressed.toList())
    }

    class TestClient : AutoCloseable {
        var closes = 0
        var failure: Throwable? = null
        override fun close() {
            closes++
            failure?.let { throw it }
        }
    }

    // Only provides a real constructor parameter of type TestClient.
    class Recipient(client: TestClient)
}

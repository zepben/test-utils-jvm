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
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtensionContext
import org.junit.jupiter.api.extension.RegisterExtension
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.util.Optional

class MutedSystemOutTest {

    companion object {
        @JvmField
        @RegisterExtension
        val systemOut: SystemLogExtension = SystemLogExtension.SYSTEM_OUT.captureLog().muteOnSuccess()
    }

    private val shown = ByteArrayOutputStream()
    private val console = PrintStream(shown, true)
    private lateinit var outer: PrintStream
    private val stored = mutableMapOf<Any, Any>()
    private val store = mockk<ExtensionContext.Store> {
        every { put(any(), any()) } answers { stored[firstArg()] = secondArg() }
        every { remove(any(), any<Class<Any>>()) } answers { stored.remove(firstArg()) }
    }

    private fun context(failure: Throwable?) = mockk<ExtensionContext> {
        every { getStore(any()) } returns store
        every { executionException } returns Optional.ofNullable(failure)
    }

    @BeforeEach
    fun useConsole() {
        outer = System.out
        System.setOut(console)
    }

    @AfterEach
    fun restoreConsole() {
        System.setOut(outer)
    }

    private fun runTest(failure: Throwable?) {
        val muted = MutedSystemOut()
        muted.beforeEach(context(failure))
        println("written by the test")
        muted.afterEach(context(failure))
    }

    @Test
    fun `a passing test's output is hidden`() {
        runTest(failure = null)

        assertEquals("", shown.toString())
        assertSame(console, System.out)
    }

    @Test
    fun `a failing test's output is shown after it`() {
        runTest(failure = AssertionError("failed"))

        assertEquals("written by the test", shown.toString().trim())
        assertSame(console, System.out)
    }

    @Test
    fun `output outside a test is shown as it happens`() {
        println("written by setup")
        runTest(failure = null)

        assertEquals("written by setup", shown.toString().trim())
    }
}

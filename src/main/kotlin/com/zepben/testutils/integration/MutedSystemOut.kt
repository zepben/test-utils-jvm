/*
 * Copyright 2026 Zeppelin Bend Pty Ltd
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.zepben.testutils.integration

import org.junit.jupiter.api.extension.AfterEachCallback
import org.junit.jupiter.api.extension.BeforeEachCallback
import org.junit.jupiter.api.extension.ExtensionContext
import java.io.ByteArrayOutputStream
import java.io.PrintStream

/**
 * Hides what a test writes to `System.out`, including request logs, unless the test fails. Applied by
 * [IntegrationTest].
 *
 * Captures the test method and its `@BeforeEach` and `@AfterEach` methods. Output from `beforeAll`, such as waiting
 * for readiness, is always shown, so a long setup shows its progress and a failed one keeps its log. This is why
 * integration tests don't use `SystemLogExtension`, which mutes from the moment the test class is initialised.
 * `System.out` is shared, so tests using this must not run in parallel.
 */
class MutedSystemOut : BeforeEachCallback, AfterEachCallback {

    override fun beforeEach(context: ExtensionContext) {
        val capture = Capture(System.out, ByteArrayOutputStream())
        context.getStore(NAMESPACE).put(Capture::class, capture)
        System.setOut(PrintStream(capture.output, true))
    }

    override fun afterEach(context: ExtensionContext) {
        val capture = context.getStore(NAMESPACE).remove(Capture::class, Capture::class.java)
        System.setOut(capture.original)
        if (context.executionException.isPresent) capture.output.writeTo(capture.original)
    }

    private class Capture(val original: PrintStream, val output: ByteArrayOutputStream)

    private companion object {
        val NAMESPACE: ExtensionContext.Namespace = ExtensionContext.Namespace.create(MutedSystemOut::class.java)
    }
}

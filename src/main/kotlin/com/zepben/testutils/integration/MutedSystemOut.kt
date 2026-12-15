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
 * Captures `System.out` during each test, including `@BeforeEach` and `@AfterEach`, and replays it only on failure.
 *
 * Unlike calling `SystemLogExtension.muteOnSuccess()` during class initialisation, this leaves `@BeforeAll`
 * output visible so developers can follow long-running setup.
 *
 * Tests using this extension must not run concurrently because `System.out` is process-wide.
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

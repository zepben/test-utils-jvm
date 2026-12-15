/*
 * Copyright 2026 Zeppelin Bend Pty Ltd
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.zepben.testutils.integration

import java.io.ByteArrayOutputStream
import java.io.PrintStream

/** What [block] writes to stderr. Stderr is restored afterwards, even if [block] throws. */
internal inline fun captureStderr(block: () -> Unit): String {
    val original = System.err
    val captured = ByteArrayOutputStream()
    System.setErr(PrintStream(captured, true))
    try {
        block()
    } finally {
        System.setErr(original)
    }
    return captured.toString()
}

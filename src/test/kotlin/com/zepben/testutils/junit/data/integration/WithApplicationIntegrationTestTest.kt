/*
 * Copyright 2026 Zeppelin Bend Pty Ltd
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.zepben.testutils.junit.data.integration

import com.zepben.testutils.integration.IntegrationTest
import org.junit.jupiter.api.Test

/** Stands in for an application's own annotation, which carries [IntegrationTest]. */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@IntegrationTest
internal annotation class ApplicationIntegrationTest

// Used via the class loader in `TestClassValidator`. Muted through the application's annotation.
@Suppress("unused")
@ApplicationIntegrationTest
internal class WithApplicationIntegrationTestTest {

    @Test
    internal fun `mark as test class`() {
    }

}

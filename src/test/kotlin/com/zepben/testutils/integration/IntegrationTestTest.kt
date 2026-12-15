/*
 * Copyright 2026 Zeppelin Bend Pty Ltd
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.zepben.testutils.integration

import com.zepben.testutils.junit.SystemLogExtension
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.api.extension.RegisterExtension
import org.junit.jupiter.api.parallel.ResourceAccessMode
import org.junit.jupiter.api.parallel.ResourceLock
import org.junit.jupiter.api.parallel.Resources
import org.junit.platform.commons.support.AnnotationSupport

class IntegrationTestTest {

    companion object {
        @JvmField
        @RegisterExtension
        val systemOut: SystemLogExtension = SystemLogExtension.SYSTEM_OUT.captureLog().muteOnSuccess()
    }

    @Target(AnnotationTarget.CLASS)
    @Retention(AnnotationRetention.RUNTIME)
    @IntegrationTest
    annotation class AppIntegrationTest

    @AppIntegrationTest
    class AppTests

    @Test
    fun `an application's annotation tags its classes integration, locks standard output and mutes passing tests`() {
        val tests = AppTests::class.java
        val tags = AnnotationSupport.findRepeatableAnnotations(tests, Tag::class.java).map { it.value }
        assertEquals(listOf("integration"), tags)
        val locks = AnnotationSupport.findRepeatableAnnotations(tests, ResourceLock::class.java)
            .map { it.value to it.mode }
        assertEquals(listOf(Resources.SYSTEM_OUT to ResourceAccessMode.READ_WRITE), locks)
        assertEquals(
            listOf(MutedSystemOut::class),
            AnnotationSupport.findRepeatableAnnotations(tests, ExtendWith::class.java).flatMap { it.value.toList() },
        )
    }
}

/*
 * Copyright 2026 Zeppelin Bend Pty Ltd
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.zepben.testutils.integration

import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

/**
 * Marks a test class that runs against a deployed Environment.
 *
 * Filter on the `integration` tag in Maven or IntelliJ. Do not run test classes concurrently:
 * [MutedSystemOut] captures the process-wide `System.out` during each test, but not during `beforeAll`.
 *
 * Use it directly, or on an application's own annotation that adds its [ApplicationExtension]. `TestClassValidator`
 * accepts these classes without a `SystemLogExtension`, and rejects one that has both.
 */
@Target(AnnotationTarget.ANNOTATION_CLASS, AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@Tag("integration")
@Execution(ExecutionMode.SAME_THREAD)
@ExtendWith(MutedSystemOut::class)
annotation class IntegrationTest

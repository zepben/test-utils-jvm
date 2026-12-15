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
import org.junit.jupiter.api.parallel.ResourceLock
import org.junit.jupiter.api.parallel.Resources

/**
 * Marks a test class that runs against a deployed Environment.
 *
 * Use it directly or on an application's own annotation that adds its [ApplicationExtension].
 * Select these tests with the `integration` tag in Maven or IntelliJ.
 *
 * Do not register a `SystemLogExtension`; [MutedSystemOut] handles output suppression.
 * The lock runs integration test classes one at a time: [MutedSystemOut] redirects the process-wide `System.out`.
 */
@Target(AnnotationTarget.ANNOTATION_CLASS, AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@Tag("integration")
@ResourceLock(Resources.SYSTEM_OUT)
@ExtendWith(MutedSystemOut::class)
annotation class IntegrationTest

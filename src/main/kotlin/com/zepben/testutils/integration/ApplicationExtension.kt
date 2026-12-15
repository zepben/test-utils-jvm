/*
 * Copyright 2026 Zeppelin Bend Pty Ltd
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.zepben.testutils.integration

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.extension.BeforeAllCallback
import org.junit.jupiter.api.extension.ExtensionContext
import org.junit.jupiter.api.extension.ExtensionContext.Store.CloseableResource
import org.junit.jupiter.api.extension.ParameterContext
import org.junit.jupiter.api.extension.ParameterResolver
import java.time.Instant
import kotlin.reflect.KClass

/**
 * Connects tests to an application and sets up its preconditions once per JUnit run.
 *
 * The client lives in the root store, so every test class gets the same one, whether through its constructor, a test
 * method parameter or `beforeAll`. A failed setup is kept too: later classes rethrow it instead of trying again. JUnit
 * closes the client when the run ends.
 *
 * Apply a subclass with an annotation that carries both `@ExtendWith` and [IntegrationTest]:
 * ```
 * @Target(AnnotationTarget.CLASS)
 * @Retention(AnnotationRetention.RUNTIME)
 * @IntegrationTest
 * @ExtendWith(EwbExtension::class)
 * annotation class EwbIntegrationTest
 * ```
 */
abstract class ApplicationExtension<C : AutoCloseable>(
    private val clientType: KClass<C>,
) : BeforeAllCallback, ParameterResolver {

    /** Runs once per JUnit run. The extension closes the client when the run ends, or when [prepare] fails. */
    protected abstract fun connect(environment: EnvironmentDescription): C

    /** Runs once, after [connect]. If it throws, [setupDiagnostics] is printed to stderr and the client is closed. */
    protected abstract suspend fun prepare(environment: EnvironmentDescription, client: C)

    /**
     * What to print when [prepare] fails, starting at [since]: by default the Environment's pod logs. Printed to
     * stderr, which needs no logging configuration and is never muted. zep-dev prints diagnostics only when
     * provisioning fails; applications first started in [prepare] need their own.
     */
    protected open fun setupDiagnostics(environment: EnvironmentDescription, since: Instant): String =
        Diagnostics(environment).setup("${javaClass.simpleName} setup", since)

    override fun beforeAll(context: ExtensionContext) {
        client(context)
    }

    override fun supportsParameter(parameterContext: ParameterContext, extensionContext: ExtensionContext): Boolean =
        parameterContext.parameter.type == clientType.java

    override fun resolveParameter(parameterContext: ParameterContext, extensionContext: ExtensionContext): Any =
        client(extensionContext)

    /**
     * The run's prepared client, for a subclass's own callbacks such as `beforeEach`. The first call connects and
     * prepares; if setup failed, every call rethrows that failure.
     */
    protected fun client(context: ExtensionContext): C {
        val connection = context.root.getStore(ExtensionContext.Namespace.create(javaClass))
            .getOrComputeIfAbsent(clientType, { Connection(runCatching { open() }) }, Connection::class.java)
        return clientType.java.cast(connection.result.getOrThrow())
    }

    private fun open(): C {
        val environment = EnvironmentDescription.load()
        val started = Instant.now()
        val client = connect(environment)
        try {
            runBlocking { prepare(environment, client) }
        } catch (failure: Throwable) {
            runCatching { System.err.println(setupDiagnostics(environment, started)) }
                .exceptionOrNull()?.let(failure::addSuppressed)
            runCatching { client.close() }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
        return client
    }

    // JUnit before 5.13 only closes store values that implement CloseableResource.
    private class Connection(val result: Result<AutoCloseable>) : CloseableResource {
        override fun close() {
            result.getOrNull()?.close()
        }
    }
}

/*
 * Copyright 2026 Zeppelin Bend Pty Ltd
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.zepben.testutils.integration

import com.zepben.testutils.junit.SystemLogExtension
import io.kubernetes.client.openapi.ApiException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class EnvironmentDescriptionTest {

    companion object {
        @JvmField
        @RegisterExtension
        val systemOut: SystemLogExtension = SystemLogExtension.SYSTEM_OUT.captureLog().muteOnSuccess()
    }

    @TempDir
    lateinit var directory: Path

    // As printed by `zep-dev environment describe`. `future` stands in for a field added later; loading must ignore it.
    private val description = """{
        "name": "integration",
        "kubernetes": {
            "kubeconfig": "/missing/kubeconfig", "context": "kind-integration", "namespace": "integration"
        },
        "addresses": {
            "integration": {"app-nodeport": {"http": "127.0.0.1:19191"}},
            "elsewhere": {"other-nodeport": {"5432": "127.0.0.1:15432"}}
        },
        "future": true
    }"""

    private fun load(content: String): EnvironmentDescription {
        val path = directory.resolve("environment.json")
        Files.writeString(path, content)
        return EnvironmentDescription.load(path.toString())
    }

    private fun environment(context: String) =
        EnvironmentDescription(
            EnvironmentDescription.Kubernetes(writeKubeconfig(directory).toString(), context, "integration"),
        )

    @Test
    fun `reads published addresses, ignoring fields the tests do not read`() {
        val environment = load(description)
        assertEquals("127.0.0.1:19191", environment.address("app-nodeport", "http"))
        assertEquals("127.0.0.1:15432", environment.address("other-nodeport", "5432", namespace = "elsewhere"))
    }

    @Test
    fun `records the directory it was loaded from`() {
        assertEquals(directory, load(description).descriptionDirectory)
        assertNull(environment(ENVIRONMENT_CONTEXT).descriptionDirectory)
    }

    @Test
    fun `requires an absolute readable description containing valid JSON`() {
        assertThrows(IllegalArgumentException::class.java) { EnvironmentDescription.load(null) }
        assertThrows(IllegalArgumentException::class.java) { EnvironmentDescription.load("") }
        val relative = assertThrows(IllegalArgumentException::class.java) { EnvironmentDescription.load("relative.json") }
        assertEquals("INTEGRATION_ENVIRONMENT must be absolute: relative.json", relative.message)
        val missing = directory.resolve("missing.json").toString()
        assertThrows(IllegalArgumentException::class.java) { EnvironmentDescription.load(missing) }
        assertThrows(IllegalArgumentException::class.java) { load("{") }
    }

    @Test
    fun `requires the address to be published`() {
        val environment = load(description)
        assertThrows(IllegalArgumentException::class.java) { environment.address("app-nodeport", "grpc") }
        assertThrows(IllegalArgumentException::class.java) { environment.address("app", "http") }
        assertThrows(IllegalArgumentException::class.java) { environment.address("other-nodeport", "5432") }
    }

    @Test
    fun `an Environment that publishes nothing has no addresses`() {
        val environment = load("""{"kubernetes": {"kubeconfig": "/k", "context": "c", "namespace": "integration"}}""")
        assertThrows(IllegalArgumentException::class.java) { environment.address("app-nodeport", "http") }
    }

    @Test
    fun `the Kubernetes client uses the Environment's context, not the kubeconfig's current one`() {
        assertEquals(ENVIRONMENT_SERVER, environment(ENVIRONMENT_CONTEXT).kubernetesClient().basePath)
    }

    @Test
    fun `the Kubernetes client requires the Environment's context to be in the kubeconfig`() {
        assertThrows(IllegalStateException::class.java) { environment("missing-context").kubernetesClient() }
    }

    @Test
    fun `Kubernetes retries transport and temporary HTTP failures but not other client errors`() {
        for (code in listOf(0, 503, 429, 408)) assertTrue(isTransientKubernetesFailure(ApiException(code, "retry")))
        for (code in listOf(403, 404)) assertFalse(isTransientKubernetesFailure(ApiException(code, "fatal")))
    }
}

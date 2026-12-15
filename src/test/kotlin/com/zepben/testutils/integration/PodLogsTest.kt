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
import io.kubernetes.client.openapi.apis.CoreV1Api
import io.kubernetes.client.openapi.models.V1Container
import io.kubernetes.client.openapi.models.V1ObjectMeta
import io.kubernetes.client.openapi.models.V1Pod
import io.kubernetes.client.openapi.models.V1PodList
import io.kubernetes.client.openapi.models.V1PodSpec
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class PodLogsTest {

    companion object {
        @JvmField
        @RegisterExtension
        val systemOut: SystemLogExtension = SystemLogExtension.SYSTEM_OUT.captureLog().muteOnSuccess()
    }

    private val core = mockk<CoreV1Api>()
    private val namespace = "integration"
    private val logRequests = mutableMapOf<String, CoreV1Api.APIreadNamespacedPodLogRequest>()

    private fun pod(name: String, vararg containers: String) =
        V1Pod().metadata(V1ObjectMeta().name(name))
            .spec(V1PodSpec().containers(containers.map { V1Container().name(it) }))

    /** The log request for [container] of [pod], which answers [log]. */
    private fun logs(pod: String, container: String, log: () -> String) {
        logRequests["$pod/$container"] = mockk {
            every { sinceSeconds(any()) } returns this@mockk
            every { execute() } answers { log() }
        }
    }

    init {
        every { core.readNamespacedPodLog(any(), namespace) } answers {
            val pod = firstArg<String>()
            mockk { every { container(any()) } answers { logRequests.getValue("$pod/${firstArg<String>()}") } }
        }
    }

    @Test
    fun `reads every container, sorted, and keeps going past one that cannot be read`() {
        every { core.listNamespacedPod(namespace).execute() } returns
            V1PodList().items(listOf(pod("b", "main"), pod("a", "main", "sidecar")))
        logs("a", "main") { "a main log" }
        logs("a", "sidecar") { throw ApiException(404, "gone") }
        logs("b", "main") { "b main log" }

        val logs = podLogs(core, namespace)

        assertEquals(listOf("a/main", "a/sidecar", "b/main"), logs.keys.toList())
        assertEquals("a main log", logs.getValue("a/main").getOrThrow())
        assertEquals(404, (logs.getValue("a/sidecar").exceptionOrNull() as ApiException).code)
        assertEquals("b main log", logs.getValue("b/main").getOrThrow())
    }

    @Test
    fun `limits pods by selector and logs to those since a start time`() {
        // Like the real client, the request's builder methods change it and return it.
        val pods = mockk<CoreV1Api.APIlistNamespacedPodRequest> {
            every { labelSelector("app=job") } returns this@mockk
            every { execute() } returns V1PodList().items(listOf(pod("job", "main")))
        }
        every { core.listNamespacedPod(namespace) } returns pods
        logs("job", "main") { "job log" }
        val since = Instant.parse("2026-01-01T00:00:00Z")
        val clock = Clock.fixed(Instant.parse("2026-01-01T00:01:00Z"), ZoneOffset.UTC)

        val logs = podLogs(core, namespace, selector = "app=job", since = since, clock = clock)

        assertEquals(mapOf("job/main" to "job log"), logs.mapValues { it.value.getOrThrow() })
        verify { pods.labelSelector("app=job") }
        verify { logRequests.getValue("job/main").sinceSeconds(61) }
    }
}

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
import io.kubernetes.client.openapi.models.V1ContainerStatus
import io.kubernetes.client.openapi.models.V1ObjectMeta
import io.kubernetes.client.openapi.models.V1Pod
import io.kubernetes.client.openapi.models.V1PodList
import io.kubernetes.client.openapi.models.V1PodSpec
import io.kubernetes.client.openapi.models.V1PodStatus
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
    private val logAnswers = mutableMapOf<String, () -> String>()
    private val reads = mutableListOf<Read>()

    /** A log read: the key it answered and the lookback it asked for. */
    private data class Read(val key: String, val sinceSeconds: Int?)

    private fun pod(name: String, vararg containers: String) =
        V1Pod().metadata(V1ObjectMeta().name(name))
            .spec(V1PodSpec().containers(containers.map { V1Container().name(it) }))

    /** [key] (`<pod>/<container>`, with ` (previous)` for a previous run) answers [log]. */
    private fun logs(key: String, log: () -> String) {
        logAnswers[key] = log
    }

    init {
        // Like the real client, each read is a fresh request whose builder methods change it and return it.
        every { core.readNamespacedPodLog(any(), namespace) } answers {
            val pod = firstArg<String>()
            mockk {
                every { container(any()) } answers {
                    val container = firstArg<String>()
                    var previous = false
                    var sinceSeconds: Int? = null
                    mockk<CoreV1Api.APIreadNamespacedPodLogRequest> {
                        every { sinceSeconds(any()) } answers { sinceSeconds = firstArg(); this@mockk }
                        every { previous(true) } answers { previous = true; this@mockk }
                        every { execute() } answers {
                            val key = "$pod/$container" + if (previous) " (previous)" else ""
                            reads.add(Read(key, sinceSeconds))
                            logAnswers.getValue(key)()
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `reads every container, sorted, and keeps going past one that cannot be read`() {
        every { core.listNamespacedPod(namespace).execute() } returns
            V1PodList().items(listOf(pod("b", "main"), pod("a", "main", "sidecar")))
        logs("a/main") { "a main log" }
        logs("a/sidecar") { throw ApiException(404, "gone") }
        logs("b/main") { "b main log" }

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
        logs("job/main") { "job log" }
        val since = Instant.parse("2026-01-01T00:00:00Z")
        val clock = Clock.fixed(Instant.parse("2026-01-01T00:01:00Z"), ZoneOffset.UTC)

        val logs = podLogs(core, namespace, selector = "app=job", since = since, clock = clock)

        assertEquals(mapOf("job/main" to "job log"), logs.mapValues { it.value.getOrThrow() })
        verify { pods.labelSelector("app=job") }
        assertEquals(listOf(Read("job/main", 61)), reads)
    }

    @Test
    fun `reads init containers and the previous run of a restarted container`() {
        val crashing = pod("app", "main", "sidecar")
            .apply { spec!!.initContainers(listOf(V1Container().name("migrate"))) }
            .status(
                V1PodStatus()
                    .initContainerStatuses(listOf(V1ContainerStatus().name("migrate").restartCount(0)))
                    .containerStatuses(
                        listOf(
                            V1ContainerStatus().name("main").restartCount(3),
                            V1ContainerStatus().name("sidecar").restartCount(0),
                        )
                    )
            )
        every { core.listNamespacedPod(namespace).execute() } returns V1PodList().items(listOf(crashing))
        logs("app/migrate") { "migrated" }
        logs("app/main") { "" }
        logs("app/main (previous)") { "Exception in thread main" }
        logs("app/sidecar") { "sidecar log" }
        val since = Instant.parse("2026-01-01T00:00:00Z")
        val clock = Clock.fixed(Instant.parse("2026-01-01T00:01:00Z"), ZoneOffset.UTC)

        val logs = podLogs(core, namespace, since = since, clock = clock)

        assertEquals(
            mapOf(
                "app/main" to "",
                "app/main (previous)" to "Exception in thread main",
                "app/migrate" to "migrated",
                "app/sidecar" to "sidecar log",
            ),
            logs.mapValues { it.value.getOrThrow() },
        )
        assertEquals(listOf("app/main", "app/main (previous)", "app/migrate", "app/sidecar"), logs.keys.toList())
        // Only the restarted container's previous run is read, and it is read whole.
        assertEquals(
            setOf(Read("app/migrate", 61), Read("app/main", 61), Read("app/main (previous)", null), Read("app/sidecar", 61)),
            reads.toSet(),
        )
        assertEquals(4, reads.size)
    }
}

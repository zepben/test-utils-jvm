/*
 * Copyright 2026 Zeppelin Bend Pty Ltd
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.zepben.testutils.integration

import com.zepben.testutils.junit.SystemLogExtension
import io.kubernetes.client.openapi.apis.CoreV1Api
import io.kubernetes.client.openapi.models.V1Container
import io.kubernetes.client.openapi.models.V1ObjectMeta
import io.kubernetes.client.openapi.models.V1Pod
import io.kubernetes.client.openapi.models.V1PodList
import io.kubernetes.client.openapi.models.V1PodSpec
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import java.time.Instant
import java.util.AbstractMap.SimpleEntry

class DiagnosticsTest {

    companion object {
        @JvmField
        @RegisterExtension
        val systemOut: SystemLogExtension = SystemLogExtension.SYSTEM_OUT.captureLog().muteOnSuccess()
    }

    private val environment =
        EnvironmentDescription(EnvironmentDescription.Kubernetes("/k/config", "kind-integration", "integration"))
    private val since = Instant.parse("2026-01-01T00:00:00Z")

    @Test
    fun `a section that cannot be read leaves the others`() {
        val sections = listOf(
            Diagnostics.Section("First", "kubectl first") { "first content" },
            Diagnostics.Section("Broken", null) { error("boom") },
            Diagnostics.Section("Last", null) { "last content" },
        )

        assertEquals(
            """
            ######## heading
            ==== [1/3] First   kubectl first
            first content
            ==== [2/3] Broken
            (unavailable: java.lang.IllegalStateException: boom)
            ==== [3/3] Last
            last content
            ######## end integration diagnostics
            """.trimIndent(),
            Diagnostics.render("heading", sections, grouped = false),
        )
    }

    @Test
    fun `sections are collapsible groups in GitHub Actions`() {
        assertEquals(
            "######## heading\n::group::[1/1] Only\ncontent\n::endgroup::\n######## end integration diagnostics",
            Diagnostics.render("heading", listOf(Diagnostics.Section("Only", null) { "content" }), grouped = true),
        )
    }

    @Test
    fun `container logs are listed with their notes, and say when there are none`() {
        val entries = listOf<Map.Entry<String, Result<String>>>(
            SimpleEntry("job/main", Result.success("failed here\n")),
            SimpleEntry("job/sidecar", Result.success("")),
            SimpleEntry("gone/main", Result.failure(IllegalStateException("deleted"))),
        )

        assertEquals(
            """
            ---- job/main   exited 1
            failed here
            ---- job/sidecar
            (empty)
            ---- gone/main
            (unavailable: java.lang.IllegalStateException: deleted)
            """.trimIndent(),
            Diagnostics.containerLogs(entries, notes = mapOf("job/main" to "exited 1")),
        )
        assertEquals("(no pods)", Diagnostics.containerLogs(emptyList()))
    }

    @Test
    fun `setup diagnostics show how to reach the Environment and its pod logs since setup started`() {
        val core = mockk<CoreV1Api>()
        val logRequest = mockk<CoreV1Api.APIreadNamespacedPodLogRequest> {
            every { container("main") } returns this@mockk
            every { sinceSeconds(any()) } returns this@mockk
            every { execute() } returns "started"
        }
        val pod = V1Pod().metadata(V1ObjectMeta().name("app"))
            .spec(V1PodSpec().containers(listOf(V1Container().name("main"))))
        every { core.listNamespacedPod("integration").execute() } returns V1PodList().items(listOf(pod))
        every { core.readNamespacedPodLog("app", "integration") } returns logRequest

        // Grouped or not depends on where the test runs, so check the lines that say what to look at.
        val lines = Diagnostics(environment, lazyOf(core)).setup("App setup", since).lines()

        assertEquals("######## Integration diagnostics: App setup | since $since", lines.first())
        assertEquals("kubectl commands below need: --kubeconfig /k/config --context kind-integration", lines[1])
        val command = "kubectl logs -n integration <pod> -c <container> --since-time=$since"
        assertTrue(lines[2].endsWith("[1/1] Environment pod logs, since $since   $command"), lines[2])
        assertEquals(listOf("---- app/main", "started"), lines.subList(3, 5))
        verify { logRequest.sinceSeconds(any()) }
    }

    @Test
    fun `table rows are shown as column=value pairs, and say when there are none`() {
        val database = Database("127.0.0.1", 15432, "app", "owner", "secret")
        // Two rows, then none: returnsMany repeats its last value, so the second query finds no rows.
        val results = mockk<ResultSet>(relaxed = true) {
            every { metaData.columnCount } returns 2
            every { metaData.getColumnName(1) } returns "id"
            every { metaData.getColumnName(2) } returns "state"
            every { next() } returnsMany listOf(true, true, false)
            every { getString(1) } returnsMany listOf("1", "2")
            every { getString(2) } returnsMany listOf("done", null)
        }
        val connection = mockk<Connection>(relaxed = true) {
            every { prepareStatement(any()).executeQuery() } returns results
        }

        mockkStatic(DriverManager::class) {
            every { DriverManager.getConnection(any<String>(), any(), any()) } returns connection

            assertEquals(
                "id=1 | state=done\nid=2 | state=null",
                Diagnostics.rows(database, "SELECT * FROM tasks WHERE wp = ?", 7),
            )
            assertEquals("(no rows)", Diagnostics.rows(database, "SELECT * FROM tasks WHERE wp = ?", 8))
        }
    }

    @Test
    fun `a heading names its subject without reading the kubeconfig`() {
        assertEquals(
            "Integration diagnostics: Run | work package 1 | since $since\n" +
                "kubectl commands below need: --kubeconfig /k/config --context kind-integration",
            Diagnostics(environment).heading("Run", "work package 1", since),
        )
    }
}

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
import io.kubernetes.client.openapi.models.V1ContainerState
import io.kubernetes.client.openapi.models.V1ContainerStateWaiting
import io.kubernetes.client.openapi.models.V1ContainerStatus
import io.kubernetes.client.openapi.models.V1ObjectMeta
import io.kubernetes.client.openapi.models.V1Pod
import io.kubernetes.client.openapi.models.V1PodCondition
import io.kubernetes.client.openapi.models.V1PodList
import io.kubernetes.client.openapi.models.V1PodStatus
import io.kubernetes.client.openapi.models.V1Secret
import io.kubernetes.client.openapi.models.V1SecretList
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import org.opentest4j.AssertionFailedError
import java.time.OffsetDateTime

class HelmReleasesTest {

    companion object {
        @JvmField
        @RegisterExtension
        val systemOut: SystemLogExtension = SystemLogExtension.SYSTEM_OUT.captureLog().muteOnSuccess()
    }

    private val core = mockk<CoreV1Api>()
    private val namespace = "integration"

    private fun revisions(vararg statuses: Pair<Int, String>) {
        val secrets = statuses.map { (version, status) ->
            V1Secret().metadata(V1ObjectMeta().labels(mapOf("version" to "$version", "status" to status)))
        }
        every { core.listNamespacedSecret(namespace).labelSelector("owner=helm,name=app").execute() } returns
            V1SecretList().items(secrets)
    }

    private fun pods(vararg pods: V1Pod) {
        every { core.listNamespacedPod(namespace).labelSelector("app.kubernetes.io/instance=app").execute() } returns
            V1PodList().items(pods.toList())
    }

    private fun pod(
        name: String,
        ready: Boolean,
        phase: String = "Running",
        waiting: String? = null,
        terminating: Boolean = false,
    ): V1Pod {
        val waitingStatus = waiting?.let {
            V1ContainerStatus().state(V1ContainerState().waiting(V1ContainerStateWaiting().reason(it)))
        }
        return V1Pod()
            .metadata(V1ObjectMeta().name(name).deletionTimestamp(if (terminating) OffsetDateTime.now() else null))
            .status(
                V1PodStatus().phase(phase)
                    .conditions(listOf(V1PodCondition().type("Ready").status(if (ready) "True" else "False")))
                    .containerStatuses(waitingStatus?.let(::listOf))
            )
    }

    @Test
    fun `a deployed release whose pods are Ready passes, ignoring completed and terminating pods`() {
        revisions(1 to "superseded", 2 to "deployed")
        pods(
            pod("app-1", ready = true),
            pod("app-hook", ready = false, phase = "Succeeded"),
            pod("app-old", ready = false, terminating = true),
        )

        assertReleaseReady(core, namespace, "app")
    }

    @Test
    fun `only the latest revision counts`() {
        revisions(2 to "deployed", 10 to "failed")
        pods(pod("app-1", ready = true))

        assertThrows(AssertionFailedError::class.java) { assertReleaseReady(core, namespace, "app") }
    }

    @Test
    fun `a release with no revisions fails`() {
        revisions()
        assertThrows(AssertionFailedError::class.java) { assertReleaseReady(core, namespace, "app") }
    }

    @Test
    fun `a release without pods fails`() {
        revisions(1 to "deployed")
        pods()

        assertThrows(AssertionFailedError::class.java) { assertReleaseReady(core, namespace, "app") }
    }

    @Test
    fun `a pod that is not Ready fails, naming its phase and why it waits`() {
        revisions(1 to "deployed")
        pods(pod("app-1", ready = true), pod("app-2", ready = false, phase = "Pending", waiting = "ErrImagePull"))

        val failure = assertThrows(AssertionFailedError::class.java) { assertReleaseReady(core, namespace, "app") }
        assertTrue(failure.message!!.contains("app-2 (Pending, ErrImagePull)"), failure.message)
    }

    @Test
    fun `a pod with no status yet is not Ready`() {
        revisions(1 to "deployed")
        pods(V1Pod().metadata(V1ObjectMeta().name("app-new")))

        val failure = assertThrows(AssertionFailedError::class.java) { assertReleaseReady(core, namespace, "app") }
        assertTrue(failure.message!!.contains("app-new ()"), failure.message)
    }
}

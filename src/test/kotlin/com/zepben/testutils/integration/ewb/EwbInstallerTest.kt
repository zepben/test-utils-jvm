/*
 * Copyright 2026 Zeppelin Bend Pty Ltd
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.zepben.testutils.integration.ewb

import com.zepben.testutils.integration.ENVIRONMENT_CONTEXT
import com.zepben.testutils.integration.EnvironmentDescription
import com.zepben.testutils.integration.writeKubeconfig
import com.zepben.testutils.junit.SystemLogExtension
import io.kubernetes.client.openapi.apis.AppsV1Api
import io.kubernetes.client.openapi.apis.CoreV1Api
import io.kubernetes.client.openapi.models.V1ConfigMap
import io.kubernetes.client.openapi.models.V1Deployment
import io.kubernetes.client.openapi.models.V1DeploymentSpec
import io.kubernetes.client.openapi.models.V1DeploymentStatus
import io.kubernetes.client.openapi.models.V1LabelSelector
import io.kubernetes.client.openapi.models.V1LabelSelectorRequirement
import io.kubernetes.client.openapi.models.V1ObjectMeta
import io.kubernetes.client.openapi.models.V1PodList
import io.kubernetes.client.openapi.models.V1Scale
import io.kubernetes.client.openapi.models.V1ScaleSpec
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.time.LocalDate
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class EwbInstallerTest {

    companion object {

        @JvmField
        @RegisterExtension
        val systemOut: SystemLogExtension = SystemLogExtension.SYSTEM_OUT.captureLog().muteOnSuccess()
    }

    @TempDir
    lateinit var directory: Path

    private val apps = mockk<AppsV1Api>(relaxed = true)
    private val core = mockk<CoreV1Api>(relaxed = true)
    private val namespace = "ewb-integration"
    private val events = mutableListOf<String>()
    private var replicas = 1
    private lateinit var candidate: Path
    private val network: Path get() = directory.resolve("2025-02-03/network.sqlite")
    private val deployment = V1Deployment()
        .metadata(V1ObjectMeta().generation(3L))
        .spec(V1DeploymentSpec().replicas(1).selector(V1LabelSelector().matchLabels(mapOf("app" to "ewb"))))
        .status(V1DeploymentStatus().observedGeneration(3L).replicas(1).updatedReplicas(1).readyReplicas(1))

    init {
        every { core.readNamespacedConfigMap("ewb-network-switcher", namespace).execute() } returns
            V1ConfigMap().data(mapOf("EWB__ewbData_networkDate" to "2025-02-03"))
        every { apps.readNamespacedDeployment("ewb", namespace).execute() } answers {
            deployment.spec!!.replicas = replicas
            deployment
        }
        every { apps.readNamespacedDeploymentScale("ewb", namespace).execute() } answers {
            V1Scale().spec(V1ScaleSpec().replicas(replicas))
        }
        every { apps.replaceNamespacedDeploymentScale("ewb", namespace, any()) } answers {
            val requested = thirdArg<V1Scale>().spec!!.replicas!!
            mockk<AppsV1Api.APIreplaceNamespacedDeploymentScaleRequest> {
                every { execute() } answers {
                    events.add(if (requested == 0) "stop" else "start")
                    replicas = requested
                    V1Scale()
                }
            }
        }
        every { core.listNamespacedPod(namespace).labelSelector("app=ewb").execute() } answers {
            events.add("pods gone")
            V1PodList().items(emptyList())
        }
    }

    private fun writes(content: String) = EwbDataSet { path, date ->
        candidate = path
        events.add("write")
        assertEquals(LocalDate.of(2025, 2, 3), date)
        val generated = path.resolve(date.toString())
        Files.createDirectories(generated)
        Files.writeString(generated.resolve("network.sqlite"), content)
    }

    private suspend fun install(
        content: String = "fixture",
        timeout: Duration = 5.seconds,
        dataSet: EwbDataSet = writes(content),
    ) =
        EwbInstaller(apps, core, namespace, directory, timeout).install(dataSet)

    @Test
    fun `changed data is written once then installed after EWB stops`() = runBlocking {
        val inode = Files.readAttributes(directory, BasicFileAttributes::class.java).fileKey()
        Files.createDirectories(network.parent)
        Files.writeString(network, "fixture")
        Files.writeString(network.parent.resolve("obsolete.sqlite"), "old")
        Files.writeString(directory.resolve("results-cache.sqlite"), "old cache")

        install()

        assertEquals(listOf("write", "stop", "pods gone", "start"), events)
        assertEquals("fixture", Files.readString(network))
        assertEquals(inode, Files.readAttributes(directory, BasicFileAttributes::class.java).fileKey())
        assertFalse(Files.exists(network.parent.resolve("obsolete.sqlite")))
        assertFalse(Files.exists(directory.resolve("results-cache.sqlite")))
        assertFalse(Files.exists(candidate))

        events.clear()
        Files.writeString(directory.resolve("results-cache.sqlite"), "cached again")
        install(content = "changed")

        assertEquals(listOf("write", "stop", "pods gone", "start"), events)
        assertEquals("changed", Files.readString(network))
        assertFalse(Files.exists(directory.resolve("results-cache.sqlite")))
        assertFalse(Files.exists(candidate))
    }

    @Test
    fun `unchanged data preserves the cache and starts EWB only if stopped`() = runBlocking {
        Files.createDirectories(network.parent)
        Files.writeString(network, "fixture")
        Files.writeString(directory.resolve("results-cache.sqlite"), "keep")
        val inode = Files.readAttributes(network, BasicFileAttributes::class.java).fileKey()

        install()
        assertEquals(listOf("write"), events)

        replicas = 0
        events.clear()
        install()
        assertEquals(listOf("write", "start"), events)
        assertEquals("keep", Files.readString(directory.resolve("results-cache.sqlite")))
        assertEquals(inode, Files.readAttributes(network, BasicFileAttributes::class.java).fileKey())
        assertFalse(Files.exists(candidate))
    }

    @Test
    fun `failed write leaves installed data and EWB untouched and removes the candidate`() {
        Files.createDirectories(network.parent)
        Files.writeString(network, "keep")
        val failure = IllegalStateException("database writer failed")
        assertSame(failure, assertThrows(IllegalStateException::class.java) {
            runBlocking {
                install(dataSet = { path, _ ->
                    candidate = path
                    Files.writeString(path.resolve("partial"), "unfinished")
                    throw failure
                })
            }
        })
        assertEquals(1, replicas)
        assertEquals("keep", Files.readString(network))
        assertEquals(emptyList<String>(), events)
        assertFalse(Files.exists(candidate))
    }

    @Test
    fun `old readiness cannot satisfy startup after scaling`() {
        Files.createDirectories(network.parent)
        Files.writeString(network, "fixture")
        replicas = 0
        deployment.status!!.observedGeneration = 2L
        val failure = assertThrows(AssertionError::class.java) {
            runBlocking { install(timeout = 50.milliseconds) }
        }
        assertTrue(failure.message.orEmpty().contains(deployment.status.toString()))
        assertEquals(listOf("write", "start"), events)
        verify(exactly = 1) { apps.readNamespacedDeployment("ewb", namespace).execute() }
        assertFalse(Files.exists(candidate))
    }

    @Test
    fun `a selector that is not plain labels is refused before EWB is stopped`() {
        Files.createDirectories(network.parent)
        Files.writeString(network, "keep")
        val expression = V1LabelSelectorRequirement().key("app").operator("In").values(listOf("ewb"))
        deployment.spec!!.selector.matchExpressions(listOf(expression))

        assertThrows(IllegalStateException::class.java) { runBlocking { install(content = "changed") } }
        assertEquals(listOf("write"), events)
        assertEquals("keep", Files.readString(network))
    }

    @Test
    fun `the data directory defaults to ewb-data beside the description file`() {
        val state = Files.createDirectory(directory.resolve("state"))
        val description = Files.writeString(
            state.resolve("environment.json"),
            """
            {"kubernetes": {
                "kubeconfig": "${writeKubeconfig(state)}", "context": "$ENVIRONMENT_CONTEXT", "namespace": "$namespace"
            }}
            """.trimIndent(),
        )
        val installer = EwbInstaller.create(EnvironmentDescription.load(description.toString()))

        // The directory doesn't exist, so installing names where it looked.
        val missing = assertThrows(IllegalStateException::class.java) {
            runBlocking { installer.install(writes("fixture")) }
        }
        assertTrue(missing.message!!.contains(state.resolve("ewb-data").toString()), missing.message)
    }

    @Test
    fun `a description not loaded from its file needs the data directory passed in`() {
        val environment =
            EnvironmentDescription(EnvironmentDescription.Kubernetes("/unused", ENVIRONMENT_CONTEXT, namespace))
        assertThrows(IllegalArgumentException::class.java) { EwbInstaller.create(environment) }
    }
}

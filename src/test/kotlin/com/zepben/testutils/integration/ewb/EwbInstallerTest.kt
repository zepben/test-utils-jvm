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
import com.zepben.testutils.integration.captureStderr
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
import io.kubernetes.client.openapi.models.V1Pod
import io.kubernetes.client.openapi.models.V1PodList
import io.kubernetes.client.openapi.models.V1Scale
import io.kubernetes.client.openapi.models.V1ScaleSpec
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.PosixFilePermissions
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
    private var networkAtStart: String? = null
    private lateinit var candidate: Path
    private val network: Path get() = directory.resolve("2025-02-03/network.sqlite")
    private val deployment = V1Deployment()
        .metadata(V1ObjectMeta().generation(3L))
        .spec(V1DeploymentSpec().replicas(1).selector(V1LabelSelector().matchLabels(mapOf("app" to "ewb"))))
        .status(V1DeploymentStatus().observedGeneration(3L).replicas(1).updatedReplicas(1).readyReplicas(1))

    init {
        every { core.readNamespacedConfigMap("ewb-network-switcher", namespace).execute() } returns
            V1ConfigMap().data(mapOf("EWB__ewbData_networkDate" to "2025-02-03"))
        every { core.listNamespacedPod(namespace).labelSelector("app=ewb").execute() } answers {
            events.add("pods gone")
            V1PodList().items(emptyList())
        }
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
                    if (requested == 1) networkAtStart = Files.readString(network)
                    events.add(if (requested == 0) "stop" else "start")
                    replicas = requested
                    V1Scale()
                }
            }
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
    fun `an obsolete database requires replacement even when the remaining data matches`() = runBlocking {
        val obsolete = network.parent.resolve("obsolete.sqlite")
        Files.createDirectories(network.parent)
        Files.writeString(network, "fixture")
        Files.writeString(obsolete, "old")

        val stderr = captureStderr { install() }

        assertEquals(listOf("write", "stop", "pods gone", "start"), events)
        assertEquals("Replacing EWB data for 2025-02-03 in $namespace", stderr.trim())
        assertEquals("fixture", Files.readString(network))
        assertFalse(Files.exists(obsolete))
        assertFalse(Files.exists(candidate))
    }

    @Test
    fun `changed database contents are installed only after EWB stops`() = runBlocking {
        val inode = Files.readAttributes(directory, BasicFileAttributes::class.java).fileKey()
        val cache = directory.resolve("results-cache.sqlite")
        Files.createDirectories(network.parent)
        Files.writeString(network, "original")
        Files.writeString(cache, "old cache")

        var pods = listOf(V1Pod())
        every { core.listNamespacedPod(namespace).labelSelector("app=ewb").execute() } answers {
            assertEquals("original", Files.readString(network))
            assertTrue(Files.exists(cache))
            events.add(if (pods.isEmpty()) "pods gone" else "pod still running")
            V1PodList().items(pods).also { pods = emptyList() }
        }

        install(content = "changed")

        assertEquals(listOf("write", "stop", "pod still running", "pods gone", "start"), events)
        assertEquals("changed", networkAtStart)
        assertEquals("changed", Files.readString(network))
        assertEquals(inode, Files.readAttributes(directory, BasicFileAttributes::class.java).fileKey())
        assertFalse(Files.exists(cache))
        assertFalse(Files.exists(candidate))
    }

    private fun installedFixture(directoryMode: String = "rwxr-xr-x", fileMode: String = "rw-r--r--") {
        Files.createDirectories(network.parent)
        Files.writeString(network, "fixture")
        if (Files.getFileStore(directory).supportsFileAttributeView("posix")) {
            Files.setPosixFilePermissions(network.parent, PosixFilePermissions.fromString(directoryMode))
            Files.setPosixFilePermissions(network, PosixFilePermissions.fromString(fileMode))
        }
    }

    private fun assertReadableFixtureInstalled() {
        assertEquals(listOf("write", "stop", "pods gone", "start"), events)
        assertEquals("rwxr-xr-x", PosixFilePermissions.toString(Files.getPosixFilePermissions(network.parent)))
        assertEquals("rw-r--r--", PosixFilePermissions.toString(Files.getPosixFilePermissions(network)))
    }

    @Test
    fun `owner-only generated databases are readable by EWB when installed`() = runBlocking {
        assumeTrue(Files.getFileStore(directory).supportsFileAttributeView("posix"))
        install(dataSet = { path, date ->
            writes("fixture").write(path, date)
            val generated = path.resolve(date.toString())
            Files.setPosixFilePermissions(generated, PosixFilePermissions.fromString("rwx------"))
            Files.setPosixFilePermissions(generated.resolve("network.sqlite"), PosixFilePermissions.fromString("rw-------"))
        })

        assertReadableFixtureInstalled()
    }

    @Test
    fun `identical data is replaced if EWB cannot read the directory or database`() = runBlocking {
        assumeTrue(Files.getFileStore(directory).supportsFileAttributeView("posix"))
        for ((directoryMode, fileMode) in listOf("rwx------" to "rw-r--r--", "rwxr-xr-x" to "rw-------")) {
            installedFixture(directoryMode, fileMode)
            events.clear()
            install()

            assertReadableFixtureInstalled()
        }
    }

    @Test
    fun `unchanged data preserves the cache and starts EWB only if stopped`() = runBlocking {
        installedFixture()
        Files.writeString(directory.resolve("results-cache.sqlite"), "keep")
        val inode = Files.readAttributes(network, BasicFileAttributes::class.java).fileKey()

        val stderr = captureStderr { install() }
        assertEquals(listOf("write"), events)
        assertEquals("Reusing EWB data for 2025-02-03 in $namespace", stderr.trim())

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
        installedFixture()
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
        val kubernetes = EnvironmentDescription.Kubernetes(writeKubeconfig(state).toString(), ENVIRONMENT_CONTEXT, namespace)
        val description = Files.writeString(
            state.resolve("environment.json"),
            Json.encodeToString(EnvironmentDescription(kubernetes)),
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

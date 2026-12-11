/*
 * Copyright 2026 Zeppelin Bend Pty Ltd
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.zepben.testutils.integration.ewb

import com.zepben.testutils.integration.EnvironmentDescription
import com.zepben.testutils.integration.eventually
import com.zepben.testutils.integration.isTransientKubernetesFailure
import io.kubernetes.client.openapi.apis.AppsV1Api
import io.kubernetes.client.openapi.apis.CoreV1Api
import io.kubernetes.client.openapi.models.V1DeploymentStatus
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.time.LocalDate
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * Installs an [EwbDataSet] into the Environment's EWB, which reads its network once at startup from the mounted data
 * directory. Identical data is reused without stopping EWB; anything else stops EWB, replaces the directory's
 * contents, and starts it again. Either way EWB is Ready when [install] returns.
 *
 * Only the installer writes the data directory, and only while EWB is stopped.
 */
class EwbInstaller internal constructor(
    private val apps: AppsV1Api,
    private val core: CoreV1Api,
    private val namespace: String,
    private val dataDirectory: Path,
    private val timeout: Duration = 5.minutes,
) {

    companion object {

        private const val DATA_DIRECTORY = "ewb-data"

        private const val DEPLOYMENT = "ewb"

        /**
         * An installer for the EWB in [environment]. [dataDirectory] is the host directory the Template mounts at EWB's
         * data path: by default `ewb-data` beside the description file.
         */
        fun create(
            environment: EnvironmentDescription,
            dataDirectory: Path = defaultDataDirectory(environment),
        ): EwbInstaller {
            val client = environment.kubernetesClient()
            return EwbInstaller(AppsV1Api(client), CoreV1Api(client), environment.kubernetes.namespace, dataDirectory)
        }

        private fun defaultDataDirectory(environment: EnvironmentDescription): Path =
            requireNotNull(environment.descriptionDirectory) {
                "Load the environment description from its file to find $DATA_DIRECTORY, or pass the data directory"
            }.resolve(DATA_DIRECTORY)
    }

    suspend fun install(dataSet: EwbDataSet) {
        check(Files.isDirectory(dataDirectory, NOFOLLOW_LINKS)) {
            "Missing EWB data directory $dataDirectory; create the Environment first"
        }
        val switcher = core.readNamespacedConfigMap("ewb-network-switcher", namespace).execute()
        val date = LocalDate.parse(requireNotNull(switcher.data?.get("EWB__ewbData_networkDate")) {
            "EWB has no configured network date in $namespace/ewb-network-switcher"
        })
        val candidate = Files.createTempDirectory(dataDirectory.parent, "ewb-data-")
        AutoCloseable {
            clearContents(candidate)
            Files.delete(candidate)
        }.use {
            dataSet.write(candidate, date)
            if (matchesInstalled(candidate, date)) {
                println("Reusing EWB data for $date in $namespace")
            } else {
                println("Replacing EWB data for $date in $namespace")
                replace(candidate)
            }
        }

        scale(1)
        awaitReady()
    }

    private fun matchesInstalled(candidate: Path, date: LocalDate): Boolean {
        val generated = candidate.resolve(date.toString())
        val installed = dataDirectory.resolve(date.toString())
        val files = relativeFiles(generated)
        check(files.isNotEmpty()) { "The data set wrote no databases" }
        return Files.isDirectory(installed, NOFOLLOW_LINKS) && files == relativeFiles(installed) &&
            files.all { Files.mismatch(generated.resolve(it), installed.resolve(it)) == -1L }
    }

    private fun relativeFiles(directory: Path): Set<Path> = Files.walk(directory).use { paths ->
        paths.filter { Files.isRegularFile(it, NOFOLLOW_LINKS) }.map(directory::relativize).toList().toSet()
    }

    private suspend fun replace(candidate: Path) {
        val selector = requireNotNull(deployment().spec?.selector)
        check(selector.matchExpressions.isNullOrEmpty()) { "Unexpected EWB selector: $selector" }
        val labels = requireNotNull(selector.matchLabels).entries.joinToString(",") { "${it.key}=${it.value}" }
        check(labels.isNotEmpty()) { "EWB has no pod selector" }

        scale(0)
        eventually(timeout, retryOn = ::isTransientKubernetesFailure, progress = {
            "EWB pods have not terminated in $namespace"
        }) {
            Unit.takeIf { core.listNamespacedPod(namespace).labelSelector(labels).execute().items.isEmpty() }
        }

        clearContents(dataDirectory)
        Files.list(candidate).use { paths ->
            paths.forEach { Files.move(it, dataDirectory.resolve(it.fileName)) }
        }
    }

    private suspend fun awaitReady() {
        var lastStatus: V1DeploymentStatus? = null
        eventually(timeout, retryOn = ::isTransientKubernetesFailure, progress = {
            "EWB is not ready in $namespace: ${lastStatus ?: "no status observed"}"
        }) {
            val current = deployment()
            val status = current.status
            lastStatus = status
            // Scaling changes the generation. Old readyReplicas must not satisfy this wait.
            Unit.takeIf {
                current.spec?.replicas == 1 &&
                    (status?.observedGeneration ?: 0) >= requireNotNull(current.metadata?.generation) &&
                    status?.replicas == 1 && status.updatedReplicas == 1 && status.readyReplicas == 1
            }
        }
    }

    private fun deployment() = apps.readNamespacedDeployment(DEPLOYMENT, namespace).execute()

    private fun scale(replicas: Int) {
        val scale = apps.readNamespacedDeploymentScale(DEPLOYMENT, namespace).execute()
        val spec = requireNotNull(scale.spec)
        if (spec.replicas == replicas) return
        spec.replicas = replicas
        apps.replaceNamespacedDeploymentScale(DEPLOYMENT, namespace, scale).execute()
    }

    private fun clearContents(root: Path) {
        // Keep the root directory's inode. Walking without FOLLOW_LINKS deletes symlinks, not their targets.
        Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attributes: BasicFileAttributes): FileVisitResult {
                Files.delete(file)
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(directory: Path, failure: IOException?): FileVisitResult {
                if (failure != null) throw failure
                if (directory != root) Files.delete(directory)
                return FileVisitResult.CONTINUE
            }
        })
    }
}

/*
 * Copyright 2026 Zeppelin Bend Pty Ltd
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.zepben.testutils.integration

import io.kubernetes.client.openapi.ApiClient
import io.kubernetes.client.openapi.ApiException
import io.kubernetes.client.util.ClientBuilder
import io.kubernetes.client.util.KubeConfig
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Transient
import kotlinx.serialization.json.Json
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

/**
 * The parts of the JSON document printed by `zep-dev environment describe <name>` that integration tests read.
 *
 * Unused fields in the [Environment contract](https://github.com/zepben/ci-utils/blob/main/zep-dev/docs/development_environments/context.md#contracts-and-limits) are ignored.
 */
@Serializable
data class EnvironmentDescription(
    val kubernetes: Kubernetes,
    /**
     * Namespace -> Service -> Service port name (the port number if unnamed) -> `host:port` on this machine, one per
     * published NodePort.
     */
    val addresses: Map<String, Map<String, Map<String, String>>> = emptyMap(),
    /** The directory holding the description file; set by [load]. */
    @Transient internal val descriptionDirectory: Path? = null,
) {

    @Serializable
    data class Kubernetes(
        val kubeconfig: String,
        val context: String,
        /** The Environment's namespace, where its applications are installed. */
        val namespace: String,
    )

    /**
     * A client for the Environment's cluster, pinned to its context rather than the kubeconfig's current one. Sets a
     * 30-second read timeout: the client has none by default, and a coroutine timeout can't interrupt a blocking read.
     */
    fun kubernetesClient(): ApiClient {
        val config = Files.newBufferedReader(Path.of(kubernetes.kubeconfig)).use(KubeConfig::loadKubeConfig)
        check(config.setContext(kubernetes.context)) {
            "Context ${kubernetes.context} is not in ${kubernetes.kubeconfig}"
        }
        return ClientBuilder.kubeconfig(config).setReadTimeout(Duration.ofSeconds(30)).build()
    }

    /** The `host:port` on this machine that reaches [port] of Service [service] in [namespace]. */
    fun address(service: String, port: String, namespace: String = kubernetes.namespace): String =
        requireNotNull(addresses[namespace]?.get(service)?.get(port)) {
            "The Environment publishes no address for $namespace/$service:$port. It lists: $addresses"
        }

    companion object {

        private const val DESCRIPTION_PATH_VARIABLE = "INTEGRATION_ENVIRONMENT"

        private val json = Json { ignoreUnknownKeys = true }

        /** The description in the file at [path], which defaults to the value of [DESCRIPTION_PATH_VARIABLE]. */
        fun load(path: String? = System.getenv(DESCRIPTION_PATH_VARIABLE)): EnvironmentDescription {
            require(!path.isNullOrBlank()) {
                "$DESCRIPTION_PATH_VARIABLE must name an absolute environment description path"
            }
            val file = Path.of(path)
            require(file.isAbsolute) { "$DESCRIPTION_PATH_VARIABLE must be absolute: $file" }
            return try {
                json.decodeFromString<EnvironmentDescription>(Files.readString(file))
                    .copy(descriptionDirectory = file.parent)
            } catch (ex: IOException) {
                throw IllegalArgumentException("Cannot read environment description $file: ${ex.message}", ex)
            } catch (ex: SerializationException) {
                throw IllegalArgumentException("Invalid environment description $file: ${ex.message}", ex)
            }
        }
    }
}

/** Network errors, requests that got no HTTP response (`ApiException.code` 0) and retryable HTTP statuses. */
fun isTransientKubernetesFailure(ex: Exception): Boolean =
    ex is IOException || (ex is ApiException && (ex.code == 0 || ex.code.isRetryableHttpStatus()))

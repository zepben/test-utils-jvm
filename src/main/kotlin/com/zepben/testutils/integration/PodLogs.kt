/*
 * Copyright 2026 Zeppelin Bend Pty Ltd
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.zepben.testutils.integration

import io.kubernetes.client.openapi.apis.CoreV1Api
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * The logs of each container of the pods in [namespace] that match [selector] (all pods when null), keyed
 * `<pod>/<container>` and sorted by that key.
 *
 * Each container is read on its own, so one that can't be read, for example a pod deleted after it was listed, leaves
 * the others. Only `spec.containers` are read. Ephemeral containers come from `kubectl debug` and never exist in a test
 * Environment.
 * client-java exposes `sinceSeconds` but not `sinceTime`, so the lookback is recomputed from [since] for each read,
 * rounded up so nothing logged at [since] is missed.
 *
 * TODO: init containers are not read, so setup diagnostics miss failed init steps.
 */
fun podLogs(
    core: CoreV1Api,
    namespace: String,
    selector: String? = null,
    since: Instant? = null,
    clock: Clock = Clock.systemUTC(),
): Map<String, Result<String>> =
    core.listNamespacedPod(namespace).apply { selector?.let { labelSelector(it) } }.execute().items
        .flatMap { pod ->
            val name = pod.metadata!!.name!!
            pod.spec!!.containers.map { container ->
                "$name/${container.name}" to runCatching {
                    core.readNamespacedPodLog(name, namespace).container(container.name).apply {
                        since?.let { sinceSeconds(Duration.between(it, clock.instant()).seconds.toInt() + 1) }
                    }.execute().orEmpty()
                }
            }
        }
        .sortedBy { it.first }
        .toMap()

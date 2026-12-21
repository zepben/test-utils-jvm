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
 * `<pod>/<container>` and sorted by that key. Init containers are included. A container that has restarted also has
 * the log of its previous run, keyed `<pod>/<container> (previous)`, which is where a crash loop's error is.
 *
 * Each container is read on its own, so one that can't be read, for example a pod deleted after it was listed, leaves
 * the others. Ephemeral containers are not read: they come from `kubectl debug` and never exist in a test Environment.
 * client-java exposes `sinceSeconds` but not `sinceTime`, so the lookback is recomputed from [since] for each read,
 * rounded up so nothing logged at [since] is missed. A previous run's log is read whole: the crash that explains a
 * failure may predate [since].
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
            val status = pod.status
            val restarts = (status?.initContainerStatuses.orEmpty() + status?.containerStatuses.orEmpty())
                .associate { it.name to it.restartCount }
            (pod.spec!!.initContainers.orEmpty() + pod.spec!!.containers).flatMap { container ->
                fun read(previous: Boolean) = runCatching {
                    core.readNamespacedPodLog(name, namespace).container(container.name).apply {
                        if (previous) previous(true)
                        else since?.let { sinceSeconds(Duration.between(it, clock.instant()).seconds.toInt() + 1) }
                    }.execute().orEmpty()
                }

                val key = "$name/${container.name}"
                listOfNotNull(
                    key to read(previous = false),
                    if ((restarts[container.name] ?: 0) > 0) "$key (previous)" to read(previous = true) else null,
                )
            }
        }
        .sortedBy { it.first }
        .toMap()

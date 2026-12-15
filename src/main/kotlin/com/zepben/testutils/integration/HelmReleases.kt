/*
 * Copyright 2026 Zeppelin Bend Pty Ltd
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.zepben.testutils.integration

import io.kubernetes.client.openapi.apis.CoreV1Api
import io.kubernetes.client.openapi.models.V1Pod
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue

/**
 * The latest revision of Helm release [release] in the Environment's namespace is deployed, and every pod that should
 * be Ready is. Assumes Helm's default Secret storage driver and charts that set the standard
 * `app.kubernetes.io/instance` label.
 */
fun EnvironmentDescription.assertReleaseReady(release: String) {
    assertReleaseReady(CoreV1Api(kubernetesClient()), kubernetes.namespace, release)
}

/** [assertReleaseReady] through a given Kubernetes API, for tests. */
internal fun assertReleaseReady(core: CoreV1Api, namespace: String, release: String) {
    // Helm stores each revision as a Secret labelled owner, name, version and status.
    // See https://helm.sh/docs/topics/advanced/#storage-backends
    val latestRevision = core.listNamespacedSecret(namespace).labelSelector("owner=helm,name=$release").execute().items
        .maxByOrNull { it.metadata?.labels.orEmpty().getValue("version").toInt() }
    assertEquals("deployed", latestRevision?.metadata?.labels?.get("status")) {
        "Status of the latest revision of Helm release $release in $namespace"
    }

    // See https://helm.sh/docs/chart_best_practices/labels/#standard-labels
    val pods = core.listNamespacedPod(namespace).labelSelector("app.kubernetes.io/instance=$release").execute().items
        .filter(::shouldBeReady)
    assertTrue(pods.isNotEmpty()) { "Helm release $release has no pods in $namespace" }
    val notReady = pods.filterNot(::isReady)
    assertTrue(notReady.isEmpty()) { "Pods of Helm release $release not Ready: ${notReady.map(::describe)}" }
}

/** Terminating pods and completed (Job or hook) pods are not expected to be Ready. */
private fun shouldBeReady(pod: V1Pod): Boolean =
    pod.metadata?.deletionTimestamp == null && pod.status?.phase != "Succeeded"

private fun isReady(pod: V1Pod): Boolean =
    pod.status?.conditions.orEmpty().any { it.type == "Ready" && it.status == "True" }

/** The pod's name, phase and waiting reasons: "app-x (Running, ErrImagePull)". */
private fun describe(pod: V1Pod): String {
    val waitingReasons = pod.status?.containerStatuses.orEmpty().mapNotNull { it.state?.waiting?.reason }
    val state = listOfNotNull(pod.status?.phase) + waitingReasons
    return "${pod.metadata?.name} (${state.joinToString()})"
}

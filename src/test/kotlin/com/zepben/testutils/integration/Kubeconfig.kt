/*
 * Copyright 2026 Zeppelin Bend Pty Ltd
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.zepben.testutils.integration

import java.nio.file.Files
import java.nio.file.Path

/** The context an Environment's description names. It reaches [ENVIRONMENT_SERVER]. */
internal const val ENVIRONMENT_CONTEXT = "environment-context"
internal const val ENVIRONMENT_SERVER = "https://127.0.0.1:6443"

/**
 * Writes a kubeconfig into [directory] and returns its path. Its current context is not [ENVIRONMENT_CONTEXT] but one
 * for another cluster, so a client that used the current context would reach the wrong server.
 */
internal fun writeKubeconfig(directory: Path): Path =
    Files.writeString(
        directory.resolve("kubeconfig"),
        """
        apiVersion: v1
        kind: Config
        current-context: other-context
        clusters:
        - name: environment
          cluster: {server: "$ENVIRONMENT_SERVER"}
        - name: other
          cluster: {server: "https://127.0.0.2:6443"}
        contexts:
        - name: $ENVIRONMENT_CONTEXT
          context: {cluster: environment, user: user}
        - name: other-context
          context: {cluster: other, user: user}
        users:
        - name: user
          user: {token: unused}
        """.trimIndent(),
    )

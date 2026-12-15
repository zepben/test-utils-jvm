/*
 * Copyright 2026 Zeppelin Bend Pty Ltd
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.zepben.testutils.integration

import io.kubernetes.client.openapi.apis.CoreV1Api
import org.intellij.lang.annotations.Language
import java.time.Instant

/**
 * What a developer needs to see why an integration test failed, as text. In CI the cluster goes with the runner, so
 * print this when the failure happens.
 *
 * Sections are read one at a time. One that can't be read says why and the rest still print, so a diagnostics problem
 * never hides the test's own failure. In GitHub Actions each section is a collapsible `::group::`.
 *
 * Applications add their own sections (job logs, database tables) with [Section], [heading], [render], [containerLogs]
 * and [rows].
 */
class Diagnostics internal constructor(private val environment: EnvironmentDescription, coreApi: Lazy<CoreV1Api>) {

    /** Reads the kubeconfig only when a section needs the cluster, so building one in a `catch` cannot throw. */
    constructor(environment: EnvironmentDescription) :
        this(environment, lazy { CoreV1Api(environment.kubernetesClient()) })

    private val core by coreApi

    /** A section of the output. [command] is the `kubectl` command that shows the same thing, if there is one. */
    class Section(val title: String, val command: String?, val content: () -> String)

    /** The Environment's pod logs since [since], for a failure in setup. [ApplicationExtension] prints this. */
    fun setup(title: String, since: Instant): String =
        render(heading(title, null, since), listOf(environmentLogs(since)))

    /** A heading naming [title], [subject] if any, and [since], and how to point `kubectl` at the Environment. */
    fun heading(title: String, subject: String?, since: Instant): String {
        val kubernetes = environment.kubernetes
        return "Integration diagnostics: $title | ${subject?.let { "$it | " }.orEmpty()}since $since\n" +
            "kubectl commands below need: --kubeconfig ${kubernetes.kubeconfig} --context ${kubernetes.context}"
    }

    /** Logs collected by [podLogs] in the Environment's namespace since [since]. */
    fun environmentLogs(since: Instant): Section {
        val namespace = environment.kubernetes.namespace
        val command = "kubectl logs -n $namespace <pod> -c <container> --since-time=$since"
        return Section("Environment pod logs, since $since", command) {
            containerLogs(podLogs(core, namespace, since = since).entries)
        }
    }

    companion object {

        private val inGitHubActions = System.getenv("GITHUB_ACTIONS") == "true"

        /** [heading] and [sections]. A section whose [Section.content] throws shows the error in its place. */
        fun render(heading: String, sections: List<Section>, grouped: Boolean = inGitHubActions): String = buildString {
            appendLine("######## $heading")
            sections.forEachIndexed { i, section ->
                val title = "[${i + 1}/${sections.size}] ${section.title}" + (section.command?.let { "   $it" } ?: "")
                appendLine(if (grouped) "::group::$title" else "==== $title")
                appendLine(runCatching(section.content).getOrElse { "(unavailable: $it)" })
                if (grouped) appendLine("::endgroup::")
            }
            append("######## end integration diagnostics")
        }

        /** Optional [notes] appear on each container's heading. */
        fun containerLogs(
            entries: Collection<Map.Entry<String, Result<String>>>,
            notes: Map<String, String> = emptyMap(),
        ): String =
            entries.joinToString("\n") { (key, log) ->
                "---- $key" + (notes[key]?.let { "   $it" } ?: "") + "\n" +
                    log.fold({ it.trimEnd().ifEmpty { "(empty)" } }, { "(unavailable: $it)" })
            }.ifEmpty { "(no pods)" }

        /** The rows [sql] returns, one per line as `column=value | column=value`. */
        fun rows(database: Database, @Language("SQL") sql: String, vararg parameters: Any?): String =
            database.query(sql, *parameters) { row ->
                (1..row.metaData.columnCount).joinToString(" | ") {
                    "${row.metaData.getColumnName(it)}=${row.getString(it)}"
                }
            }.joinToString("\n").ifEmpty { "(no rows)" }
    }
}

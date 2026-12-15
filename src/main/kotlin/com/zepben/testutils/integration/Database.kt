/*
 * Copyright 2026 Zeppelin Bend Pty Ltd
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.zepben.testutils.integration

import io.kubernetes.client.openapi.apis.CoreV1Api
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.intellij.lang.annotations.Language
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import java.sql.SQLException
import java.sql.SQLTransientException

/** A Postgres database the tests read, in the shape of a runtime contract's `connection.json`. */
@Serializable
data class Database(val host: String, val port: Int, val name: String, val username: String, val password: String) {

    /** This database reached at [address] (`host:port`), for a connection described with its in-cluster address. */
    fun at(address: String): Database {
        val host = address.substringBeforeLast(':')
        val port = requireNotNull(address.substringAfterLast(':', "").toIntOrNull()) {
            "Not a host:port address: $address"
        }
        return copy(host = host, port = port)
    }

    /**
     * A new connection. Connecting and each read time out, because a coroutine timeout around a blocking JDBC call
     * can't interrupt it.
     */
    fun connect(): Connection =
        DriverManager.getConnection(
            "jdbc:postgresql://$host:$port/$name?connectTimeout=10&socketTimeout=60",
            username,
            password,
        )

    /** Runs [sql] with [parameters] bound to its `?` placeholders, and maps each row with [row]. */
    fun <T> query(@Language("SQL") sql: String, vararg parameters: Any?, row: (ResultSet) -> T): List<T> =
        connect().use { connection ->
            connection.prepareStatement(sql).use { statement ->
                parameters.forEachIndexed { i, parameter -> statement.setObject(i + 1, parameter) }
                statement.executeQuery().use { results -> buildList { while (results.next()) add(row(results)) } }
            }
        }

    /** Leaves out the password. */
    override fun toString() = "$username@$host:$port/$name"

    companion object {

        // Every field is required, so a renamed or removed one still fails; only unread extra fields are ignored.
        private val json = Json { ignoreUnknownKeys = true }

        /**
         * The connection in [key] of Secret [secret] in the Environment's namespace. Builds its own Kubernetes client;
         * use the other overload to share one.
         */
        fun fromSecret(environment: EnvironmentDescription, secret: String, key: String): Database =
            fromSecret(CoreV1Api(environment.kubernetesClient()), environment.kubernetes.namespace, secret, key)

        /**
         * The connection in [key] of Secret [secret], with its in-cluster address. Use [at] to reach it from the host.
         * Reading the Secret the application reads keeps names and credentials defined in one place, the Template.
         */
        fun fromSecret(core: CoreV1Api, namespace: String, secret: String, key: String): Database {
            val data = core.readNamespacedSecret(secret, namespace).execute().data
            val connection = requireNotNull(data?.get(key)) { "Secret $namespace/$secret has no $key" }
            return json.decodeFromString<Database>(connection.decodeToString())
        }
    }
}

/**
 * Connection failures (SQLSTATE class 08) and server shutdown or startup (57P01 admin_shutdown, 57P02 crash_shutdown,
 * 57P03 cannot_connect_now).
 * See [PostgreSQL error codes](https://www.postgresql.org/docs/current/errcodes-appendix.html).
 */
fun isTransientDatabaseFailure(ex: Exception): Boolean =
    ex is SQLTransientException || (ex is SQLException &&
        (ex.sqlState?.startsWith("08") == true || ex.sqlState in setOf("57P01", "57P02", "57P03")))

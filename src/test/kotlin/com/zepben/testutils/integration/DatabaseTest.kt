/*
 * Copyright 2026 Zeppelin Bend Pty Ltd
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.zepben.testutils.integration

import com.zepben.testutils.junit.SystemLogExtension
import io.kubernetes.client.openapi.apis.CoreV1Api
import io.kubernetes.client.openapi.models.V1Secret
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.verify
import io.mockk.verifyOrder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.SQLException
import java.sql.SQLTransientException

class DatabaseTest {

    companion object {
        @JvmField
        @RegisterExtension
        val systemOut: SystemLogExtension = SystemLogExtension.SYSTEM_OUT.captureLog().muteOnSuccess()
    }

    private val inCluster = Database("db-rw.ns.svc.cluster.local", 5432, "app", "owner", "secret")

    @Test
    fun `moves to a published address, keeping the database and credentials`() {
        assertEquals(Database("127.0.0.1", 15432, "app", "owner", "secret"), inCluster.at("127.0.0.1:15432"))
    }

    @Test
    fun `requires a host and numeric port`() {
        assertThrows(IllegalArgumentException::class.java) { inCluster.at("127.0.0.1") }
        assertThrows(IllegalArgumentException::class.java) { inCluster.at("15432") }
        assertThrows(IllegalArgumentException::class.java) { inCluster.at("127.0.0.1:port") }
    }

    @Test
    fun `does not print the password`() {
        assertEquals("owner@db-rw.ns.svc.cluster.local:5432/app", inCluster.toString())
    }

    @Test
    fun `queries bind parameters in order, map every row, and close what they open`() {
        val connection = mockk<Connection>(relaxed = true)
        val statement = mockk<PreparedStatement>(relaxed = true)
        val results = mockk<ResultSet>(relaxed = true)
        every { connection.prepareStatement("SELECT name FROM t WHERE a = ? AND b = ?") } returns statement
        every { statement.executeQuery() } returns results
        every { results.next() } returnsMany listOf(true, true, false)
        every { results.getString("name") } returnsMany listOf("first", "second")

        mockkStatic(DriverManager::class) {
            every {
                DriverManager.getConnection(
                    "jdbc:postgresql://127.0.0.1:15432/app?connectTimeout=10&socketTimeout=60",
                    "owner",
                    "secret",
                )
            } returns connection

            val names = inCluster.at("127.0.0.1:15432")
                .query("SELECT name FROM t WHERE a = ? AND b = ?", 1, "two") { it.getString("name") }

            assertEquals(listOf("first", "second"), names)
        }
        verifyOrder {
            statement.setObject(1, 1)
            statement.setObject(2, "two")
        }
        verify { results.close(); statement.close(); connection.close() }
    }

    @Test
    fun `reads the connection from the Secret the application reads, ignoring fields the tests do not read`() {
        val core = mockk<CoreV1Api>()
        val json = """{
            "host": "db-rw.ns.svc.cluster.local", "port": 5432, "name": "app",
            "username": "owner", "password": "secret", "sslmode": "require"
        }"""
        every { core.readNamespacedSecret("app-db-config", "integration").execute() } returns
            V1Secret().data(mapOf("connection.json" to json.toByteArray()))

        assertEquals(inCluster, Database.fromSecret(core, "integration", "app-db-config", "connection.json"))
        assertThrows(IllegalArgumentException::class.java) {
            Database.fromSecret(core, "integration", "app-db-config", "other.json")
        }
    }

    @Test
    fun `retries PostgreSQL connection failures and server startup but not SQL mistakes`() {
        assertTrue(isTransientDatabaseFailure(SQLTransientException()))
        assertTrue(isTransientDatabaseFailure(SQLException("lost", "08006")))
        assertTrue(isTransientDatabaseFailure(SQLException("starting", "57P03")))
        assertFalse(isTransientDatabaseFailure(SQLException("missing table", "42P01")))
        assertFalse(isTransientDatabaseFailure(SQLException("no state")))
    }
}

/*
 * Copyright 2026 Zeppelin Bend Pty Ltd
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.zepben.testutils.integration.ewb

import com.zepben.ewb.services.network.NetworkService
import com.zepben.testutils.junit.SystemLogExtension
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate

class EwbDataSetTest {

    companion object {
        @JvmField
        @RegisterExtension
        val systemOut: SystemLogExtension = SystemLogExtension.SYSTEM_OUT.captureLog().muteOnSuccess()
    }

    @TempDir
    lateinit var directory: Path

    @Test
    fun `writes the network, customer and diagram databases EWB reads for the date`() {
        EwbDataSet.of(NetworkService()).write(directory, LocalDate.of(2025, 2, 3))

        val written = Files.list(directory.resolve("2025-02-03")).use { files ->
            files.map { it.fileName.toString() }.sorted().toList()
        }
        assertEquals(
            listOf("2025-02-03-customers.sqlite", "2025-02-03-diagrams.sqlite", "2025-02-03-network-model.sqlite"),
            written,
        )
    }
}

/*
 * Copyright 2026 Zeppelin Bend Pty Ltd
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.zepben.testutils.integration.ewb

import com.zepben.ewb.database.paths.DatabaseType
import com.zepben.ewb.database.paths.DatabaseType.CUSTOMER
import com.zepben.ewb.database.paths.DatabaseType.DIAGRAM
import com.zepben.ewb.database.paths.DatabaseType.NETWORK_MODEL
import com.zepben.ewb.database.paths.LocalEwbDataFilePaths
import com.zepben.ewb.database.sql.cim.customer.CustomerDatabaseWriter
import com.zepben.ewb.database.sql.cim.diagram.DiagramDatabaseWriter
import com.zepben.ewb.database.sql.cim.network.NetworkDatabaseWriter
import com.zepben.ewb.services.customer.CustomerService
import com.zepben.ewb.services.diagram.DiagramService
import com.zepben.ewb.services.network.NetworkService
import java.nio.file.Path
import java.time.LocalDate

/** The databases EWB serves for one date, written into an EWB data directory. */
fun interface EwbDataSet {

    /** Writes the databases for [date] under [dataDir], as `<date>/<date>-<type>.sqlite`. */
    fun write(dataDir: Path, date: LocalDate)

    companion object {

        /** [network], [customers] and [diagrams], written with the SDK. EWB needs all three, but they may be empty. */
        fun of(
            network: NetworkService,
            customers: CustomerService = CustomerService(),
            diagrams: DiagramService = DiagramService(),
        ) = EwbDataSet { dataDir, date ->
            val paths = LocalEwbDataFilePaths(dataDir)
            paths.createDirectories(date)
            fun path(type: DatabaseType) = paths.resolve(type, date).toString()

            check(NetworkDatabaseWriter(path(NETWORK_MODEL)).write(network)) { "Failed to write network DB" }
            check(CustomerDatabaseWriter(path(CUSTOMER)).write(customers)) { "Failed to write customer DB" }
            check(DiagramDatabaseWriter(path(DIAGRAM)).write(diagrams)) { "Failed to write diagram DB" }
        }
    }
}

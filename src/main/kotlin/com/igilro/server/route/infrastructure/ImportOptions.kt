package com.igilro.server.route.infrastructure

import org.springframework.core.env.Environment

internal enum class DataImportMode { LOCAL_GRAPH, LOCAL_BUILDINGS, PINNED_GRAPH }

internal object ImportOptions {
    /** Each runner checks before parsing files or writing, independently of runner ordering. */
    fun validate(environment: Environment, current: DataImportMode) {
        val modes = buildSet {
            add(current)
            if (environment.containsProperty("igilro.graph-import.file")) add(DataImportMode.LOCAL_GRAPH)
            if (environment.containsProperty("igilro.building-import.file")) add(DataImportMode.LOCAL_BUILDINGS)
            if (environment.getProperty("igilro.route-data.import-graph", Boolean::class.java, false)) {
                add(DataImportMode.PINNED_GRAPH)
            }
        }
        require(modes.size == 1) { "Run graph, building and pinned route data imports separately" }
    }
}

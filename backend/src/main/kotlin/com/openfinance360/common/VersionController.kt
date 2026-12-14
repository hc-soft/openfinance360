package com.openfinance360.common

import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.info.BuildProperties
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Instant

data class VersionInfo(val version: String, val commit: String?, val buildTime: Instant?)

/** Version of the running backend, written into the jar at build time (see build.gradle.kts). */
@RestController
class VersionController(build: ObjectProvider<BuildProperties>) {
    private val info = build.ifAvailable.let {
        VersionInfo(it?.version ?: "dev", it?.get("commit")?.ifBlank { null }, it?.time)
    }

    @GetMapping("/api/v1/version")
    fun version(): VersionInfo = info
}

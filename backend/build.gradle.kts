import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.spring)
    alias(libs.plugins.spring.boot)
    alias(libs.plugins.spring.dependency.management)
}

group = "com.openfinance360"
version = "0.3.0"

java {
    toolchain { languageVersion = JavaLanguageVersion.of(25) }
}

kotlin {
    compilerOptions {
        freeCompilerArgs.addAll("-Xjsr305=strict", "-Xannotation-default-target=param-property")
    }
}

repositories { mavenCentral() }

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-oauth2-client")
    implementation("org.springframework.boot:spring-boot-starter-oauth2-resource-server")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-mail")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("tools.jackson.module:jackson-module-kotlin")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    implementation(libs.springdoc.openapi)
    implementation(libs.jackcess)
    implementation(libs.jackcess.encrypt)
    runtimeOnly("org.postgresql:postgresql")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.springframework.security:spring-security-test")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit5")
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.testcontainers.junit)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<Test> {
    useJUnitPlatform()
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}

// Version shown in the app. A release build (CI on a v* tag) passes RELEASE_VERSION and shows "0.3.0";
// any other build shows the base version plus its build time in UTC, e.g. "0.3.0+20261221-1130".
// The commit, from GIT_COMMIT (Docker builds) or git itself (local builds), stays in /api/v1/version.
val releaseVersion = providers.environmentVariable("RELEASE_VERSION").orNull?.trim()?.removePrefix("v")?.ifBlank { null }
val gitCommit = (providers.environmentVariable("GIT_COMMIT").orNull?.trim()?.ifBlank { null }
    ?: runCatching {
        providers.exec { commandLine("git", "rev-parse", "HEAD"); isIgnoreExitValue = true }.standardOutput.asText.get().trim()
    }.getOrNull())?.take(7)?.ifBlank { null }

val buildInstant: Instant = Instant.now().truncatedTo(ChronoUnit.MINUTES)
val buildStamp: String = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm").withZone(ZoneOffset.UTC).format(buildInstant)

springBoot {
    buildInfo {
        properties {
            version = releaseVersion ?: "${project.version}+$buildStamp"
            time = buildInstant.toString()
            additional = mapOf("commit" to (gitCommit ?: ""))
        }
    }
}

tasks.bootJar { archiveFileName = "openfinance360.jar" }
tasks.jar { enabled = false }

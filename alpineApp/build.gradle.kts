import org.gradle.api.tasks.bundling.AbstractArchiveTask
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    kotlin("jvm")
    application
    alias(libs.plugins.kotlin.serialization)
}

val releaseProps = Properties().apply {
    rootProject.file("version.properties").inputStream().use(::load)
}
val appVersionName = releaseProps.getProperty("versionName")?.trim() ?: "0.0.0"

version = appVersionName

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

application {
    mainClass.set("social.tbone.alpine.AlpineMainKt")
}

dependencies {
    implementation(project(":shared-core"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
}

// Reproducible, zero-glibc, pure-musl fat JAR for Alpine .apk & headless servers.
tasks.register<Jar>("fatJar") {
    group = "distribution"
    description = "Builds a self-contained pure-JVM JAR (zero glibc/Skiko) for Alpine Linux & headless servers."
    archiveBaseName.set("tpost-alpine")
    archiveClassifier.set("all")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    manifest {
        attributes(
            "Main-Class" to "social.tbone.alpine.AlpineMainKt",
            "Implementation-Title" to "T-Post Alpine",
            "Implementation-Version" to appVersionName,
        )
    }
    from(sourceSets.main.get().output)
    dependsOn(configurations.runtimeClasspath)
    from({
        configurations.runtimeClasspath.get()
            .filter { it.name.endsWith(".jar") }
            .map { zipTree(it) }
    })
    // Exclude signatures & multi-release OSGi manifests that conflict in uber-jars.
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "META-INF/versions/**")
}

tasks.withType<AbstractArchiveTask>().configureEach {
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}
